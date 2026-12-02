package com.trackr.core.network.provider.hk

import com.trackr.core.model.BusLineDetail
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusLineSummary
import com.trackr.core.model.BusStop
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.TransitCity
import com.trackr.core.model.TransitSearchResult
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest
import io.ktor.client.HttpClient
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

private const val GMB_PREFIX = "gmb|"
private val regionNames = mapOf("HKI" to "港岛", "KLN" to "九龙", "NT" to "新界")

/** Hong Kong TD Green Minibus API. Route IDs and stop sequences disambiguate circular services. */
internal class GmbTransitProvider(http: HttpClient, config: () -> CustomSourceConfig) :
    RouteEtaProvider(http, config, TransitApiProvider.GMB, GMB_PREFIX) {
    override val sourceType = DataSourceType.GMB
    private val directory = DirectoryCache<Unit, GmbDirectory>()
    private val routeCache = DirectoryCache<String, List<GmbRoute>>()
    private val stopCache = DirectoryCache<String, List<BusStop>>()
    private val stopRouteCache = DirectoryCache<Int, List<GmbStopRoute>>()

    override suspend fun search(city: TransitCity, keyword: String, userLat: Double?, userLng: Double?): TransitSearchResult {
        val number = keyword.trim().removeSuffix("路").trim().uppercase()
        if (!ROUTE_CODE.matches(number)) return TransitSearchResult(keyword)
        val config = currentConfig()
        val index = directory.get(config, Unit) { getJson(config, "route", GmbDirectory.serializer(), unwrapData = true) }
        val candidates = regionNames.keys.flatMap { region ->
            index.routes[region].orEmpty().distinct().filter { ROUTE_CODE.matches(it) && it.startsWith(number) }
                .map { region to it }
        }
        val exact = candidates.filter { it.second == number }
        // The directory lists route numbers only. Don't fan out to every route on broad searches.
        val matches = exact.ifEmpty { candidates.sortedBy { it.second.length }.take(MAX_PREFIX_MATCHES) }
        val lines = matches.mapNotNull { (region, code) ->
            val directions = routes(config, "$region/$code").flatMap { row -> row.directions.map { row.direction(it) } }
                .distinctBy { it.lineId }
            if (directions.isEmpty()) null else BusLineSummary(
                name = "$code · ${regionNames[region]}", lineNo = code, directions = directions, source = sourceType
            )
        }
        return TransitSearchResult(keyword, lines)
    }

    override suspend fun getLineDetail(city: TransitCity, request: LineDetailRequest): BusLineDetail {
        val config = currentConfig()
        val id = parseLineId(request.lineId) ?: throw IOException("专线小巴线路编号无效")
        val route = routes(config, id.route.toString()).firstOrNull { it.route_id == id.route }
            ?: throw IOException("专线小巴线路不存在")
        val direction = route.directions.firstOrNull { it.route_seq == id.direction } ?: throw IOException("专线小巴方向不存在")
        val line = route.direction(direction)
        val reverse = route.directions.firstOrNull { it.route_seq != id.direction }?.let { route.direction(it) }
        val path = "${id.route}/${id.direction}"
        val stops = stopCache.get(config, path) {
            getJson(config, "route-stop/$path", GmbRouteStops.serializer(), unwrapData = true).route_stops
                .map { it.toStop() }.sortedBy { it.order }
        }
        val target = stops.targetFor(request)
        val buses = target?.let {
            val stopId = requireNotNull(parseStopId(it.stopId))
            predicted(line, it.order, arrivals(config, stopId)[Visit(id, it.order)])
        }.orEmpty()
        return etaDetail(line, reverse, stops, target, buses)
    }

    override suspend fun getStopDetail(city: TransitCity, request: StopDetailRequest): List<NearbyStop> {
        val stopId = request.sourceStopId()?.let(::parseStopId) ?: return emptyList()
        val config = currentConfig()
        val serving = stopRouteCache.get(config, stopId) {
            getJson(config, "stop-route/$stopId", ListSerializer(GmbStopRoute.serializer()), unwrapData = true)
                .distinctBy { it.visit }
        }
        if (serving.isEmpty()) return emptyList()
        val byVisit = arrivals(config, stopId)
        val routeIndex = serving.map { it.route_id }.distinct().mapNotNull { id ->
            routes(config, id.toString()).firstOrNull { it.route_id == id }
        }.associateBy { it.route_id }
        val key = "$GMB_PREFIX$stopId"
        val lines = serving.mapNotNull { row ->
            val route = routeIndex[row.route_id] ?: return@mapNotNull null
            val direction = route.directions.firstOrNull { it.route_seq == row.route_seq } ?: return@mapNotNull null
            val line = route.direction(direction)
            val eta = byVisit[row.visit]
            stopStatus(line, BusStop(key, row.name, row.stop_seq), predicted(line, row.stop_seq, eta), eta?.enabled != false)
        }
        return listOf(NearbyStop(stopId = key, name = serving.first().name, lines = lines, source = sourceType))
    }

    private suspend fun routes(config: CustomSourceConfig, selector: String) = routeCache.get(config, selector) {
        getJson(config, "route/$selector", ListSerializer(GmbRoute.serializer()), unwrapData = true)
    }

    private suspend fun arrivals(config: CustomSourceConfig, stopId: Int): Map<Visit, GmbStopEta> =
        getJson(config, "eta/stop/$stopId", ListSerializer(GmbStopEta.serializer()), unwrapData = true).associateBy { it.visit }

    private fun predicted(line: BusLineDirection, order: Int, eta: GmbStopEta?) = predictions(
        line, order, eta?.takeIf { it.enabled }?.eta.orEmpty().mapNotNull { it.timestamp }
    )

    private fun GmbRoute.direction(row: GmbDirection) = BusLineDirection(
        lineId = "$GMB_PREFIX$route_id|${row.route_seq}", name = route_code, lineNo = route_code,
        direction = row.route_seq - 1,
        startStop = row.orig_sc.ifBlank { row.orig_tc }.ifBlank { row.orig_en },
        endStop = row.dest_sc.ifBlank { row.dest_tc }.ifBlank { row.dest_en },
        regionName = regionNames[region].orEmpty(), source = sourceType
    )

    private fun parseStopId(id: String) = id.takeIf(::ownsId)?.removePrefix(GMB_PREFIX)?.toIntOrNull()?.takeIf { it > 0 }

    private fun parseLineId(id: String): RouteDirection? {
        val parts = id.takeIf(::ownsId)?.removePrefix(GMB_PREFIX)?.split('|') ?: return null
        if (parts.size != 2) return null
        val route = parts[0].toIntOrNull()?.takeIf { it > 0 } ?: return null
        val direction = parts[1].toIntOrNull()?.takeIf { it in 1..2 } ?: return null
        return RouteDirection(route, direction)
    }

    companion object {
        private val ROUTE_CODE = Regex("[0-9A-Z]{1,8}")
        private const val MAX_PREFIX_MATCHES = 6
    }
}

private data class RouteDirection(val route: Int, val direction: Int)
private data class Visit(val direction: RouteDirection, val stopOrder: Int)

@Serializable
private data class GmbDirectory(val routes: Map<String, List<String>>)

@Serializable
private data class GmbRoute(val route_id: Int, val region: String, val route_code: String, val directions: List<GmbDirection>)

@Serializable
private data class GmbDirection(
    val route_seq: Int,
    val orig_sc: String = "", val orig_tc: String = "", val orig_en: String = "",
    val dest_sc: String = "", val dest_tc: String = "", val dest_en: String = ""
)

@Serializable
private data class GmbRouteStops(val route_stops: List<GmbRouteStop>)

@Serializable
private data class GmbRouteStop(
    val stop_id: Int, val stop_seq: Int, val name_sc: String = "", val name_tc: String = "", val name_en: String = ""
) {
    fun toStop() = BusStop("$GMB_PREFIX$stop_id", name_sc.ifBlank { name_tc }.ifBlank { name_en }, stop_seq)
}

@Serializable
private data class GmbStopRoute(
    val route_id: Int, val route_seq: Int, val stop_seq: Int,
    val name_sc: String = "", val name_tc: String = "", val name_en: String = ""
) {
    val visit get() = Visit(RouteDirection(route_id, route_seq), stop_seq)
    val name get() = name_sc.ifBlank { name_tc }.ifBlank { name_en }
}

@Serializable
private data class GmbStopEta(
    val route_id: Int, val route_seq: Int, val stop_seq: Int, val enabled: Boolean, val eta: List<GmbEta>? = null
) {
    val visit get() = Visit(RouteDirection(route_id, route_seq), stop_seq)
}

@Serializable
private data class GmbEta(val timestamp: String? = null)
