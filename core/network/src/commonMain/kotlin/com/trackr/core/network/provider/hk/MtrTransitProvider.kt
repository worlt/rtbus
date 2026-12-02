package com.trackr.core.network.provider.hk

import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusStop
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.network.provider.catalog.CatalogEtaProvider
import com.trackr.core.network.provider.catalog.decodeOfficialJson
import io.ktor.client.HttpClient
import io.ktor.client.request.setBody
import io.ktor.client.request.url
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val PREFIX = "mtr|"
private const val MTR_STATIC = "https://opendata.mtr.com.hk/data"
private const val NO_ARRIVAL_SECONDS = 108_000

/** MTR's real-time response is by public route number, across all variants and directions. */
internal class MtrTransitProvider(http: HttpClient, config: () -> CustomSourceConfig) :
    CatalogEtaProvider<String>(http, config, TransitApiProvider.MTR_BUS, PREFIX) {
    override val sourceType = DataSourceType.MTR_BUS

    private data class Snapshot(val reference: Instant, val stops: Map<String, MtrStopEta>)
    private val etaCache = DirectoryCache<String, Snapshot>(maxEntries = 16, ttl = 1.minutes)

    override suspend fun loadRoutes(config: CustomSourceConfig): List<Route<String>> {
        suspend fun csv(name: String) = parseMtrCsv(downloadPublicFile(1_048_576) { url("$MTR_STATIC/mtr_bus_$name.csv") }.decodeToString())
        val routes = csv("routes")
        val stopsByRoute = csv("stops").groupBy { it.column("REFERENCE_ID") to it.column("DIRECTION") }
        return routes.flatMap { row ->
            val number = row.column("ROUTE_ID")
            val group = row.column("REFERENCE_ID")
            listOf("O" to row.column("LINE_UP"), "I" to row.column("LINE_DOWN")).mapIndexedNotNull { bound, (direction, ref) ->
                if (ref.isBlank()) return@mapIndexedNotNull null
                val lineId = "$PREFIX$group|$direction"
                val stops = stopsByRoute[group to direction].orEmpty().sortedBy {
                    it.column("STATION_SEQNO").toIntOrNull() ?: throw IOException("港铁巴士站序无效")
                }.mapIndexed { index, stop ->
                    BusStop(
                        stopId = "$lineId|${stop.column("STATION_ID")}",
                        name = stop.column("STATION_NAME_CHI").ifBlank { stop.column("STATION_NAME_ENG") },
                        order = index + 1,
                        wgsLat = stop.column("STATION_LATITUDE").toDoubleOrNull() ?: 0.0,
                        wgsLng = stop.column("STATION_LONGITUDE").toDoubleOrNull() ?: 0.0
                    )
                }
                if (stops.isEmpty()) return@mapIndexedNotNull null
                val line = BusLineDirection(
                    lineId = lineId, name = number, lineNo = number, direction = bound,
                    startStop = stops.first().name, endStop = stops.last().name, source = sourceType
                )
                Route(group, ref, line, stops)
            }
        }
    }

    override suspend fun arrivals(config: CustomSourceConfig, route: Route<String>, stop: BusStop): Arrivals {
        val number = route.line.lineNo
        val snapshot = etaCache.get(config, number) {
            val payload = downloadPublicFile(1_048_576) {
                url("${config.normalizedBaseUrl}/getSchedule")
                method = HttpMethod.Post
                contentType(ContentType.Application.Json)
                setBody(Json.encodeToString(MtrRequest("zh", number)))
            }
            val response = decodeOfficialJson(payload, MtrEta.serializer(), "港铁巴士")
            if (response.routeName != number) throw IOException("港铁巴士返回的线路与请求不符")
            // The top-level status may be an alert with valid predictions at other stops.
            Snapshot(clock.now(), response.busStop.associateBy { it.busStopId })
        }
        val stopId = stop.stopId.substringAfterLast('|')
        val row = snapshot.stops[stopId] ?: return Arrivals()
        if (row.isSuspended?.intOrNull == 1) return Arrivals(suspended = true)
        val seconds = row.bus.mapNotNull { bus ->
            bus.arrivalTimeInSecond?.intOrNull?.takeIf {
                bus.lineRef == route.key && !bus.arrivalTimeText.isNullOrBlank() && it in 0 until NO_ARRIVAL_SECONDS
            }
        }
        return countdowns(route, stop, snapshot.reference, seconds)
    }
}

@Serializable private data class MtrRequest(val language: String, val routeName: String)
@Serializable private data class MtrEta(val routeName: String, val busStop: List<MtrStopEta>)
@Serializable private data class MtrStopEta(val busStopId: String, val bus: List<MtrBus> = emptyList(), val isSuspended: JsonPrimitive? = null)
@Serializable private data class MtrBus(
    val lineRef: String,
    val arrivalTimeInSecond: JsonPrimitive? = null,
    val arrivalTimeText: String? = null
)

private fun Map<String, String>.column(name: String): String = this[name] ?: throw IOException("港铁巴士 CSV 缺少 $name 字段")

/** Official files use UTF-8 CSV, including quoted fields with commas and doubled quotes. */
private fun parseMtrCsv(text: String): List<Map<String, String>> {
    val rows = mutableListOf<List<String>>()
    val row = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false

    fun endField() {
        row.add(field.toString())
        field.clear()
    }
    fun endRow() {
        endField()
        if (row.any { it.isNotBlank() }) rows.add(row.toList())
        row.clear()
    }

    var index = if (text.startsWith('\uFEFF')) 1 else 0
    while (index < text.length) {
        val char = text[index++]
        when {
            char == '"' && quoted && text.getOrNull(index) == '"' -> {
                field.append(char)
                index++
            }
            char == '"' && (quoted || field.isEmpty()) -> quoted = !quoted
            !quoted && char == ',' -> endField()
            !quoted && (char == '\n' || char == '\r') -> {
                if (char == '\r' && text.getOrNull(index) == '\n') index++
                endRow()
            }
            else -> field.append(char)
        }
    }
    if (quoted) throw IOException("港铁巴士 CSV 中的引号不完整")
    endRow()
    val headers = rows.firstOrNull() ?: throw IOException("港铁巴士 CSV 缺少表头")
    return rows.drop(1).map {
        if (it.size != headers.size) throw IOException("港铁巴士 CSV 的字段数量不一致")
        headers.zip(it).toMap()
    }
}
