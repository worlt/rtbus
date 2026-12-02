package com.trackr.core.network.provider.catalog

import com.trackr.core.model.BusLineDetail
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusLineSummary
import com.trackr.core.model.BusStop
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.LineOperatingState
import com.trackr.core.model.LiveBus
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.TransitCity
import com.trackr.core.model.TransitSearchResult
import com.trackr.core.network.provider.hk.DirectoryCache
import com.trackr.core.network.provider.hk.RouteEtaProvider
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Providers with complete static directories and per-stop predictions, not tracked vehicles. */
internal abstract class CatalogEtaProvider<K>(
    http: HttpClient,
    config: () -> CustomSourceConfig,
    provider: TransitApiProvider,
    prefix: String,
    protected val clock: Clock = Clock.System
) : RouteEtaProvider(http, config, provider, prefix) {
    protected data class Route<K>(val group: String, val key: K, val line: BusLineDirection, val stops: List<BusStop>)
    protected data class Arrivals(val buses: List<LiveBus> = emptyList(), val suspended: Boolean = false)

    protected abstract suspend fun loadRoutes(config: CustomSourceConfig): List<Route<K>>
    protected abstract suspend fun arrivals(config: CustomSourceConfig, route: Route<K>, stop: BusStop): Arrivals

    private class Catalog<K>(routes: List<Route<K>>) {
        val byId = routes.associateBy { it.line.lineId }
        val groups = byId.values.groupBy { it.group }
        val byStop = buildMap {
            byId.values.forEach { route -> route.stops.forEach { stop -> put(stop.stopId, route to stop) } }
        }
    }

    private val catalogCache = DirectoryCache<Unit, Catalog<K>>(maxEntries = 2)
    private suspend fun catalog(config: CustomSourceConfig) = catalogCache.get(config, Unit) {
        withContext(Dispatchers.Default) {
            val routes = loadRoutes(config)
            if (routes.isEmpty()) throw IOException("公交 API 未返回有效线路及站点")
            Catalog(routes)
        }
    }

    override suspend fun listAllLines(city: TransitCity) = catalog(currentConfig()).groups.values.map(::summary)

    override suspend fun search(city: TransitCity, keyword: String, userLat: Double?, userLng: Double?): TransitSearchResult {
        val query = keyword.trim()
        if (query.isEmpty()) return TransitSearchResult(keyword)
        val matches = catalog(currentConfig()).groups.values.filter { routes ->
            routes.any { route ->
                with(route.line) { listOf(lineNo, name, startStop, endStop).any { it.contains(query, ignoreCase = true) } }
            }
        }
        return TransitSearchResult(keyword, matches.map(::summary))
    }

    private fun summary(routes: List<Route<K>>): BusLineSummary {
        val lines = routes.map { it.line }.sortedBy { it.direction }
        return BusLineSummary(lines.first().name, lines.first().lineNo, directions = lines, source = sourceType)
    }

    override suspend fun getLineDetail(city: TransitCity, request: LineDetailRequest): BusLineDetail {
        if (!ownsId(request.lineId)) throw IOException("该线路不属于当前配置的公交 API")
        val config = currentConfig()
        val catalog = catalog(config)
        val route = catalog.byId[request.lineId] ?: throw IOException("当前公交 API 中没有这条线路")
        val reverse = catalog.groups[route.group]?.firstOrNull { it.line.direction != route.line.direction }?.line
        val target = route.stops.targetFor(request)
        val result = target?.let { arrivals(config, route, it) } ?: Arrivals()
        val detail = etaDetail(route.line, reverse, route.stops, target, result.buses)
        return if (result.suspended) detail.copy(operatingState = LineOperatingState.SUSPENDED, statusDescription = SUSPENDED_STOP) else detail
    }

    override suspend fun getStopDetail(city: TransitCity, request: StopDetailRequest): List<NearbyStop> {
        val id = request.sourceStopId() ?: return emptyList()
        val config = currentConfig()
        val (route, stop) = catalog(config).byStop[id] ?: return emptyList()
        val result = arrivals(config, route, stop)
        val status = stopStatus(route.line, stop, result.buses).let {
            if (result.suspended) it.copy(statusText = SUSPENDED_STOP) else it
        }
        return listOf(NearbyStop(
            stopId = id, name = stop.name, wgsLat = stop.wgsLat, wgsLng = stop.wgsLng,
            lines = listOf(status), source = sourceType
        ))
    }

    protected fun countdowns(route: Route<K>, stop: BusStop, reference: Instant, seconds: List<Int>): Arrivals {
        val now = clock.now()
        val buses = seconds.mapIndexedNotNull { index, secondsFromReference ->
            val at = reference + secondsFromReference.seconds
            val remaining = (at - now).inWholeSeconds
            if (remaining < 0) return@mapIndexedNotNull null
            LiveBus(
                busId = "eta:${route.line.lineId}:${stop.order}:$at:$index",
                plateOrFleetNo = "", order = stop.order, segmentProgress = 0f, capacityLevel = -1,
                etaSeconds = remaining.coerceIn(1, Int.MAX_VALUE.toLong()).toInt(),
                expectedArrivalTimeText = (at + 8.hours).toString().substringAfter('T').take(5),
                isEtaPrediction = true
            )
        }.sortedBy { it.etaSeconds }
        return Arrivals(buses)
    }
}

private const val SUSPENDED_STOP = "该站暂停服务"
private val officialJson = Json { ignoreUnknownKeys = true }

internal fun <T> decodeOfficialJson(body: ByteArray, serializer: DeserializationStrategy<T>, description: String): T = try {
    officialJson.decodeFromString(serializer, body.decodeToString().removePrefix("\uFEFF"))
} catch (_: SerializationException) {
    throw IOException("$description 响应格式无法识别")
}
