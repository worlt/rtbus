package com.trackr.core.network.provider.hk

import com.trackr.core.model.BusLineDetail
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusLineSummary
import com.trackr.core.model.BusStop
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.LiveBus
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.TransitCity
import com.trackr.core.model.TransitSearchResult
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest
import io.ktor.client.HttpClient
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

private const val NLB_PREFIX = "nlb|"

/** New Lantao Bus v2: a route ID identifies one direction/variant, not the displayed number. */
internal class NlbTransitProvider(http: HttpClient, config: () -> CustomSourceConfig) :
    RouteEtaProvider(http, config, TransitApiProvider.NLB, NLB_PREFIX) {
    override val sourceType = DataSourceType.NLB
    private val routeCache = DirectoryCache<Unit, List<NlbRoute>>()
    private val stopCache = DirectoryCache<Int, List<BusStop>>()

    private suspend fun routes(config: CustomSourceConfig) = routeCache.get(config, Unit) {
        getJson(config, "route.php?action=list", NlbRoutes.serializer()).routes.distinctBy { it.routeId.intOrNull }
    }

    private suspend fun stops(config: CustomSourceConfig, routeId: Int) = stopCache.get(config, routeId) {
        getJson(config, "stop.php?action=list&routeId=$routeId", NlbStops.serializer()).stops.mapIndexed { index, dto ->
            val stopId = dto.stopId.intOrNull?.takeIf { it > 0 } ?: throw IOException("屿巴站点编号无效")
            // This API cannot query by stop alone. Include the stable route ID, not the mutable stop order.
            BusStop(
                stopId = "$NLB_PREFIX$routeId|$stopId",
                name = dto.stopName_s.ifBlank { dto.stopName_c }.ifBlank { dto.stopName_e },
                order = index + 1,
                wgsLat = dto.latitude?.doubleOrNull ?: 0.0,
                wgsLng = dto.longitude?.doubleOrNull ?: 0.0
            )
        }
    }

    override suspend fun listAllLines(city: TransitCity): List<BusLineSummary> = summaries(routes(currentConfig()))

    override suspend fun search(city: TransitCity, keyword: String, userLat: Double?, userLng: Double?): TransitSearchResult {
        val query = keyword.trim()
        if (query.isBlank()) return TransitSearchResult(keyword)
        val all = routes(currentConfig())
        val numbers = all.filter { row ->
            listOf(row.routeNo, row.routeName_s, row.routeName_c, row.routeName_e).any { it.contains(query, ignoreCase = true) }
        }.map { it.routeNo }.toSet()
        return TransitSearchResult(keyword, summaries(all.filter { it.routeNo in numbers }))
    }

    override suspend fun getLineDetail(city: TransitCity, request: LineDetailRequest): BusLineDetail {
        val config = currentConfig()
        val routeId = request.lineId.takeIf(::ownsId)?.removePrefix(NLB_PREFIX)?.toIntOrNull()
            ?: throw IOException("屿巴线路编号无效")
        val lines = summaries(routes(config)).flatMap { it.directions }
        val line = lines.firstOrNull { it.lineId == "$NLB_PREFIX$routeId" } ?: throw IOException("屿巴线路不存在")
        val reverse = lines.firstOrNull {
            it.lineId != line.lineId && it.lineNo == line.lineNo && it.startStop == line.endStop && it.endStop == line.startStop
        }
        val stops = stops(config, routeId)
        val target = stops.targetFor(request)
        val buses = target?.let { eta(config, routeId, line, it) }.orEmpty()
        return etaDetail(line, reverse, stops, target, buses)
    }

    override suspend fun getStopDetail(city: TransitCity, request: StopDetailRequest): List<NearbyStop> {
        val id = request.sourceStopId() ?: return emptyList()
        val (routeId, _) = stopParts(id) ?: return emptyList()
        val config = currentConfig()
        val line = summaries(routes(config)).asSequence().flatMap { it.directions }.firstOrNull {
            it.lineId == "$NLB_PREFIX$routeId"
        } ?: return emptyList()
        val stop = stops(config, routeId).firstOrNull { it.stopId == id } ?: return emptyList()
        val buses = eta(config, routeId, line, stop)
        return listOf(NearbyStop(
            stopId = id, name = stop.name, wgsLat = stop.wgsLat, wgsLng = stop.wgsLng,
            lines = listOf(stopStatus(line, stop, buses)), source = sourceType
        ))
    }

    private suspend fun eta(config: CustomSourceConfig, routeId: Int, line: BusLineDirection, stop: BusStop): List<LiveBus> {
        val (_, stopId) = requireNotNull(stopParts(stop.stopId))
        val body = getJson(
            config, "stop.php?action=estimatedArrivals&routeId=$routeId&stopId=$stopId&language=cn", NlbArrivals.serializer()
        )
        // The returned wall-clock time is Hong Kong local, regardless of the user's device timezone.
        return predictions(line, stop.order, body.estimatedArrivals.orEmpty().map {
            it.estimatedArrivalTime.replace(' ', 'T') + "+08:00"
        })
    }

    private fun stopParts(id: String): Pair<Int, Int>? {
        val parts = id.removePrefix(NLB_PREFIX).split('|')
        if (parts.size != 2) return null
        val (route, stop) = parts.map { it.toIntOrNull()?.takeIf { value -> value > 0 } ?: return null }
        return route to stop
    }

    private fun summaries(routes: List<NlbRoute>): List<BusLineSummary> = routes.groupBy { it.routeNo }.mapNotNull { (number, group) ->
        val directions = group.mapNotNull directionOf@{ row ->
            val id = row.routeId.intOrNull?.takeIf { it > 0 } ?: return@directionOf null
            val name = row.routeName_s.ifBlank { row.routeName_c }.ifBlank { row.routeName_e }
            val origin = name.substringBefore('>').trim()
            val destination = name.substringAfter('>', "").trim()
            BusLineDirection(
                lineId = "$NLB_PREFIX$id", name = number, lineNo = number,
                startStop = origin, endStop = destination, source = sourceType
            )
        }
        val first = directions.firstOrNull() ?: return@mapNotNull null
        BusLineSummary(number, number, directions = directions.map {
            it.copy(direction = if (it.startStop == first.endStop && it.endStop == first.startStop && it.lineId != first.lineId) 1 else 0)
        }, source = sourceType)
    }
}

@Serializable
private data class NlbRoutes(val routes: List<NlbRoute>)

@Serializable
private data class NlbRoute(
    val routeId: JsonPrimitive, val routeNo: String,
    val routeName_s: String = "", val routeName_c: String = "", val routeName_e: String = ""
)

@Serializable
private data class NlbStops(val stops: List<NlbStop>)

@Serializable
private data class NlbStop(
    val stopId: JsonPrimitive, val stopName_s: String = "", val stopName_c: String = "", val stopName_e: String = "",
    val latitude: JsonPrimitive? = null, val longitude: JsonPrimitive? = null
)

@Serializable
private data class NlbArrivals(val estimatedArrivals: List<NlbEta>? = null)

@Serializable
private data class NlbEta(val estimatedArrivalTime: String)
