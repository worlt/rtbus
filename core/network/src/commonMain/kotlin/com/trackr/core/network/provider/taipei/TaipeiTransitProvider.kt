package com.trackr.core.network.provider.taipei

import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusStop
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.TransitCity
import com.trackr.core.network.provider.catalog.CatalogEtaProvider
import com.trackr.core.network.provider.catalog.decodeOfficialJson
import com.trackr.core.network.provider.hk.DirectoryCache
import com.trackr.core.network.remote.common.decodeGzip
import io.ktor.client.HttpClient
import io.ktor.client.request.url
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val PREFIX = "tpe|"
private val TaipeiCity = TransitCity(cityId = "TPE", cityName = "台北市", pinyin = "taibei", province = "台湾")

internal class TaipeiTransitProvider(http: HttpClient, config: () -> CustomSourceConfig, clock: Clock = Clock.System) :
    CatalogEtaProvider<Pair<Int, Int>>(http, config, TransitApiProvider.TAIPEI_BUS, PREFIX, clock) {
    override val sourceType = DataSourceType.TAIPEI_BUS
    override suspend fun getSupportedCities() = listOf(TaipeiCity)

    private data class EtaKey(val routeId: Int, val bound: Int, val stopId: Int)
    private data class Snapshot(val updatedAt: Instant, val seconds: Map<EtaKey, Int>)
    private val etaCache = DirectoryCache<Unit, Snapshot>(maxEntries = 2, ttl = 20.seconds)

    override suspend fun loadRoutes(config: CustomSourceConfig): List<Route<Pair<Int, Int>>> {
        val root = config.normalizedBaseUrl
        val routes = decodeOfficialJson(
            downloadPublicFile(4_194_304) { url("$root/TstRoute.json") }, TaipeiFeed.serializer(TaipeiRoute.serializer()), "台北市线路目录"
        ).rows.distinctBy { it.id }
        val stopsByDirection = decodeOfficialJson(
            downloadPublicFile(16_777_216, timeoutMillis = 60_000L) { url("$root/TstStop.json") },
            TaipeiFeed.serializer(TaipeiStop.serializer()), "台北市站牌目录"
        ).rows.groupBy { it.routeId to it.bound.intOrNull }
        return routes.flatMap { row ->
            (0..1).mapNotNull { bound ->
                val key = row.id to bound
                val stops = stopsByDirection[key].orEmpty().sortedBy { it.seqNo }.mapIndexed { index, stop ->
                    BusStop(
                        stopId = "$PREFIX${stop.id}", name = stop.nameZh.ifBlank { stop.nameEn }, order = index + 1,
                        wgsLat = stop.latitude?.doubleOrNull ?: 0.0, wgsLng = stop.longitude?.doubleOrNull ?: 0.0
                    )
                }
                if (stops.isEmpty()) return@mapNotNull null
                val name = row.nameZh.ifBlank { row.nameEn }
                val line = BusLineDirection(
                    lineId = "$PREFIX${row.id}|$bound", name = name, lineNo = name, direction = bound,
                    startStop = stops.first().name, endStop = stops.last().name, source = sourceType, regionName = TaipeiCity.cityName
                )
                Route(row.id.toString(), key, line, stops)
            }
        }
    }

    override suspend fun arrivals(config: CustomSourceConfig, route: Route<Pair<Int, Int>>, stop: BusStop): Arrivals {
        val feed = etaCache.get(config, Unit) {
            val payload = downloadPublicFile(1_048_576) { url("${config.normalizedBaseUrl}/GetEstimateTime.gz") }
            withContext(Dispatchers.Default) {
                val response = decodeOfficialJson(decodeGzip(payload, 8_388_608), TaipeiFeed.serializer(TaipeiEta.serializer()), "台北市到站预测")
                val updatedAt = parseUpdateTime(response.info?.updateTime)
                val seconds = buildMap {
                    response.rows.forEach { row ->
                        val estimate = row.estimate.intOrNull
                        val bound = row.bound.intOrNull
                        // Negative estimates are service states, not seconds; only joins with the station direction are valid.
                        if (estimate != null && estimate >= 0 && bound != null && bound in 0..1) {
                            put(EtaKey(row.routeId, bound, row.stopId), estimate)
                        }
                    }
                }
                Snapshot(updatedAt, seconds)
            }
        }
        val age = clock.now() - feed.updatedAt
        if (age > 5.minutes || age < -1.minutes) return Arrivals()
        val stopId = stop.stopId.removePrefix(PREFIX).toIntOrNull() ?: return Arrivals()
        val (routeId, bound) = route.key
        val seconds = feed.seconds[EtaKey(routeId, bound, stopId)] ?: return Arrivals()
        return countdowns(route, stop, feed.updatedAt, listOf(seconds))
    }
}

private val taipeiUpdateTime = Regex("""\d{4}/\d{2}/\d{2} \d{2}:\d{2}:\d{2}""")

private fun parseUpdateTime(time: String?): Instant {
    if (time == null || !taipeiUpdateTime.matches(time)) throw IOException("台北市到站预测缺少有效更新时间")
    return try {
        Instant.parse(time.replace('/', '-').replace(' ', 'T') + "+08:00")
    } catch (_: IllegalArgumentException) {
        throw IOException("台北市到站预测更新时间无效")
    }
}

@Serializable private data class TaipeiFeed<T>(
    @SerialName("BusInfo") val rows: List<T>,
    @SerialName("EssentialInfo") val info: TaipeiFeedInfo? = null
)
@Serializable private data class TaipeiFeedInfo(@SerialName("UpdateTime") val updateTime: String? = null)
@Serializable private data class TaipeiRoute(
    @SerialName("Id") val id: Int, val nameZh: String = "", val nameEn: String = ""
)
@Serializable private data class TaipeiStop(
    @SerialName("Id") val id: Int, val routeId: Int, val nameZh: String = "", val nameEn: String = "",
    val seqNo: Int, @SerialName("goBack") val bound: JsonPrimitive,
    val longitude: JsonPrimitive? = null, val latitude: JsonPrimitive? = null
)
@Serializable private data class TaipeiEta(
    @SerialName("RouteID") val routeId: Int, @SerialName("StopID") val stopId: Int,
    @SerialName("GoBack") val bound: JsonPrimitive, @SerialName("EstimateTime") val estimate: JsonPrimitive
)
