package com.trackr.core.network.provider.hk

import com.trackr.core.domain.math.RouteProjectionMath
import com.trackr.core.model.BusLineDetail
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusLineSummary
import com.trackr.core.model.BusStop
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.LineOperatingState
import com.trackr.core.model.LineTimetable
import com.trackr.core.model.LiveBus
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.NearbyStopLineStatus
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.TransitCity
import com.trackr.core.model.TransitSearchResult
import com.trackr.core.network.provider.custom.DataSourceNotConfiguredException
import com.trackr.core.network.provider.ITransitProvider
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest
import com.trackr.core.network.remote.common.BaseTransitApiClient
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.url
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.io.IOException

private const val KMB_PREFIX = "kmb|"
private const val CITYBUS_PREFIX = "ctb|"
private const val HONG_KONG_CITY_ID = "HK"

/** Direct adapter for Transport Department's free KMB/LWB ETA API. */
class KmbTransitProvider(
    httpClient: HttpClient,
    private val configProvider: () -> CustomSourceConfig
) : HongKongApiProvider(httpClient, configProvider, TransitApiProvider.KMB_LWB) {
    override val sourceType = DataSourceType.KMB
    override fun supportsNearbyStops() = true
    override fun ownsId(id: String) = id.startsWith(KMB_PREFIX)

    private var routeCache: Pair<CustomSourceConfig, List<KmbRouteDto>>? = null
    private var stopCache: Pair<CustomSourceConfig, List<KmbStopDto>>? = null

    private suspend fun routes(): List<KmbRouteDto> {
        val config = currentConfig()
        routeCache?.takeIf { it.first == config }?.let { return it.second }
        return getData("route/", ListSerializer(KmbRouteDto.serializer())).distinctBy { it.route to it.bound to it.serviceType }
            .also { routeCache = config to it }
    }

    private suspend fun stops(): List<KmbStopDto> {
        val config = currentConfig()
        stopCache?.takeIf { it.first == config }?.let { return it.second }
        return getData("stop", ListSerializer(KmbStopDto.serializer())).also { stopCache = config to it }
    }

    override suspend fun search(
        city: TransitCity,
        keyword: String,
        userLat: Double?,
        userLng: Double?
    ): TransitSearchResult {
        val query = keyword.trim()
        if (query.isBlank()) return TransitSearchResult(keyword)
        val routeRows = routes()
        val lines = routeRows.asSequence()
            .filter { row -> listOf(row.route, row.originSc, row.destinationSc, row.originTc, row.destinationTc)
                .any { it.contains(query, ignoreCase = true) } }
            .groupBy { it.route }
            .map { (route, rows) -> rows.toKmbSummary(route) }
            .sortedWith(compareBy<BusLineSummary> { it.lineNo.lowercase() })
        val stops = stops().asSequence()
            .filter { it.nameSc.contains(query, ignoreCase = true) || it.nameTc.contains(query, ignoreCase = true) }
            .take(30)
            .map { it.toNearbyStop(userLat, userLng) }
            .toList()
        return TransitSearchResult(keyword, lines, stops)
    }

    override suspend fun listAllLines(city: TransitCity): List<BusLineSummary> = routes()
        .groupBy { it.route }
        .map { (route, rows) -> rows.toKmbSummary(route) }

    override suspend fun getNearbyStops(
        city: TransitCity,
        wgsLat: Double,
        wgsLng: Double,
        limit: Int
    ): List<NearbyStop> {
        val nearest = stops().mapNotNull { row ->
            val stop = row.toNearbyStop(wgsLat, wgsLng)
            stop.distanceMeters?.let { it to stop }
        }.sortedBy { it.first }.take(limit.coerceAtLeast(0))
        return nearest.map { (_, stop) -> stop.copy(lines = stopLines(stop, getData("stop-eta/${stop.stopId.removePrefix(KMB_PREFIX)}", ListSerializer(KmbEtaDto.serializer())))) }
    }

    override suspend fun getStopDetail(city: TransitCity, request: StopDetailRequest): List<NearbyStop> {
        val requestedId = request.stopId ?: request.physicalStId ?: request.namesakeStId
        val stopId = requestedId?.removePrefix(KMB_PREFIX)
            ?: stops().firstOrNull { it.nameSc == request.stopName || it.nameTc == request.stopName }?.stop
            ?: return emptyList()
        val stopDto = stops().firstOrNull { it.stop == stopId }
        val distance = distance(request.userLat, request.userLng, stopDto?.latValue ?: request.stationLat ?: 0.0,
            stopDto?.lngValue ?: request.stationLng ?: 0.0)
        val nearby = stopDto?.toNearbyStop(request.userLat, request.userLng)
            ?: NearbyStop(KMB_PREFIX + stopId, request.stopName.orEmpty(), distance,
                request.stationLat ?: 0.0, request.stationLng ?: 0.0, source = sourceType)
        return listOf(nearby.copy(distanceMeters = distance, lines = stopLines(nearby, getData("stop-eta/$stopId", ListSerializer(KmbEtaDto.serializer())))))
    }

    private suspend fun stopLines(stop: NearbyStop, rows: List<KmbEtaDto>): List<NearbyStopLineStatus> {
        val routeIndex = routes().associateBy { Triple(it.route, it.bound, it.serviceType) }
        return rows.groupBy { Triple(it.route, it.bound, it.serviceType) }
            .map { (key, arrivals) ->
                val meta = routeIndex[key]
                val line = meta?.toLineDirection() ?: BusLineDirection(
                    lineId = kmbLineId(key.first, key.second, key.third), name = key.first, lineNo = key.first,
                    direction = if (key.second.equals("I", true)) 1 else 0,
                    startStop = key.first, endStop = key.first, source = sourceType
                )
                val order = arrivals.firstNotNullOfOrNull { it.seqValue } ?: 1
                NearbyStopLineStatus(
                    line = line,
                    targetOrder = order,
                    targetStopId = stop.stopId,
                    targetStopName = stop.name,
                    statusText = if (arrivals.isEmpty()) "暂无实时到站数据" else "预计到站",
                    approachingBuses = arrivals.kmbArrivalsToBuses(order)
                )
            }.sortedBy { it.line.lineNo.lowercase() }
    }

    override suspend fun getLineDetail(city: TransitCity, request: LineDetailRequest): BusLineDetail {
        val ref = parseKmbLineId(request.lineId)
        val rows = routes().filter { it.route == (ref?.route ?: request.lineId) }
        val meta = rows.firstOrNull {
            (ref == null || (it.bound.equals(ref.bound, true) && it.serviceType == ref.serviceType)) &&
                (request.directionHint == 0 || it.bound.equals("I", true) || ref != null)
        } ?: rows.firstOrNull() ?: throw IOException("九巴线路不存在：${request.lineId}")
        val lineStops = getData(
            "route-stop/${meta.route}/${if (meta.bound.equals("I", true)) "inbound" else "outbound"}/${meta.serviceType}",
            ListSerializer(KmbRouteStopDto.serializer())
        ).sortedBy { it.seqValue ?: Int.MAX_VALUE }
        val stopIndex = stops().associateBy { it.stop }
        val stops = lineStops.mapIndexed { index, row ->
            stopIndex[row.stop]?.toBusStop(index + 1) ?: BusStop(KMB_PREFIX + row.stop, row.stop, index + 1)
        }
        val target = request.stationId?.removePrefix(KMB_PREFIX)?.let { id -> stops.firstOrNull { it.stopId == KMB_PREFIX + id } }
            ?: request.targetOrder?.takeIf { it > 0 }?.let { order -> stops.firstOrNull { it.order == order } }
            ?: stops.firstOrNull()
        val arrivalRows = target?.let { getData("stop-eta/${it.stopId.removePrefix(KMB_PREFIX)}", ListSerializer(KmbEtaDto.serializer())) }.orEmpty()
            .filter { it.route == meta.route && it.bound.equals(meta.bound, true) && it.serviceType == meta.serviceType }
        val reverse = rows.firstOrNull { it.bound != meta.bound }?.toLineDirection()
        return BusLineDetail(
            line = meta.toLineDirection(), reverseDirection = reverse, stops = stops,
            buses = arrivalRows.kmbArrivalsToBuses(target?.order ?: 1),
            operatingState = if (arrivalRows.isEmpty()) LineOperatingState.NO_REALTIME else LineOperatingState.RUNNING,
            statusDescription = ETA_ONLY_DESCRIPTION,
            targetOrder = target?.order ?: 0
        )
    }

    override suspend fun getTimetable(city: TransitCity, line: BusLineDirection, atTimeHHMM: String?): LineTimetable =
        LineTimetable(line.lineId, line.name, depDesc = "官方开放接口提供实时预计到站时间，不提供完整运营时刻表")

    private fun List<KmbRouteDto>.toKmbSummary(route: String) = BusLineSummary(
        name = route, lineNo = route,
        directions = distinctBy { it.bound to it.serviceType }.map { it.toLineDirection() },
        source = sourceType
    )

    private fun KmbRouteDto.toLineDirection() = BusLineDirection(
        lineId = kmbLineId(route, bound, serviceType), name = route, lineNo = route,
        direction = if (bound.equals("I", true)) 1 else 0,
        startStop = originSc.ifBlank { originTc }, endStop = destinationSc.ifBlank { destinationTc },
        source = sourceType
    )

    private fun KmbStopDto.toNearbyStop(userLat: Double?, userLng: Double?) = NearbyStop(
        stopId = KMB_PREFIX + stop,
        name = nameSc.ifBlank { nameTc },
        distanceMeters = distance(userLat, userLng, latValue, lngValue),
        wgsLat = latValue,
        wgsLng = lngValue,
        source = sourceType
    )

    private fun KmbStopDto.toBusStop(order: Int) = BusStop(
        stopId = KMB_PREFIX + stop, name = nameSc.ifBlank { nameTc }, order = order,
        wgsLat = latValue, wgsLng = lngValue
    )
}

/** Direct adapter for Citybus' free Transport Department API. */
class CitybusTransitProvider(
    httpClient: HttpClient,
    private val configProvider: () -> CustomSourceConfig
) : HongKongApiProvider(httpClient, configProvider, TransitApiProvider.CITYBUS) {
    override val sourceType = DataSourceType.CITYBUS
    override fun supportsNearbyStops() = false
    override fun ownsId(id: String) = id.startsWith(CITYBUS_PREFIX)

    private var routeCache: Pair<CustomSourceConfig, List<CitybusRouteDto>>? = null
    private val stopCache = mutableMapOf<Pair<CustomSourceConfig, String>, CitybusStopDto>()

    private suspend fun routes(): List<CitybusRouteDto> {
        val config = currentConfig()
        routeCache?.takeIf { it.first == config }?.let { return it.second }
        return getData("v2/transport/citybus/route/ctb", ListSerializer(CitybusRouteDto.serializer()))
            .distinctBy { it.route }.also { routeCache = config to it }
    }

    private suspend fun stop(stopId: String): CitybusStopDto {
        val config = currentConfig()
        stopCache[config to stopId]?.let { return it }
        return getData("v2/transport/citybus/stop/$stopId", CitybusStopDto.serializer())
            .also { stopCache[config to stopId] = it }
    }

    override suspend fun search(
        city: TransitCity,
        keyword: String,
        userLat: Double?,
        userLng: Double?
    ): TransitSearchResult {
        val query = keyword.trim()
        if (query.isBlank()) return TransitSearchResult(keyword)
        val lines = routes().filter { row ->
            listOf(row.route, row.originSc, row.destinationSc, row.originTc, row.destinationTc)
                .any { it.contains(query, ignoreCase = true) }
        }.map { row ->
            BusLineSummary(
                name = row.route, lineNo = row.route,
                directions = listOf(row.toLineDirection("O"), row.toLineDirection("I")),
                source = sourceType
            )
        }.sortedWith(compareBy<BusLineSummary> { it.lineNo.lowercase() })
        return TransitSearchResult(keyword, lines, emptyList())
    }

    override suspend fun listAllLines(city: TransitCity): List<BusLineSummary> = routes().map { row ->
        BusLineSummary(row.route, row.route, directions = listOf(row.toLineDirection("O"), row.toLineDirection("I")), source = sourceType)
    }

    /** The Citybus public API does not provide a bulk stop catalogue, so location radar is unavailable. */
    override suspend fun getNearbyStops(city: TransitCity, wgsLat: Double, wgsLng: Double, limit: Int) = emptyList<NearbyStop>()

    override suspend fun getStopDetail(city: TransitCity, request: StopDetailRequest): List<NearbyStop> {
        val givenId = request.stopId ?: request.physicalStId ?: request.namesakeStId
        val stopId = givenId?.removePrefix(CITYBUS_PREFIX) ?: return emptyList()
        val info = stop(stopId)
        val routeRows = getData("v1/transport/batch/stop-route/CTB/$stopId", ListSerializer(CitybusRouteStopDto.serializer()))
        val etaRows = getData("v1/transport/batch/stop-eta/CTB/$stopId", ListSerializer(CitybusEtaDto.serializer()))
        val routeIndex = routes().associateBy { it.route }
        val resultLines = routeRows.groupBy { Triple(it.route, it.dir, it.seq) }.map { (key, _) ->
            val meta = routeIndex[key.first]
            val line = meta?.toLineDirection(key.second) ?: fallbackDirection(key.first, key.second)
            val arrivals = etaRows.filter { it.route == key.first && it.dir.equals(key.second, true) && it.seq == key.third }
            NearbyStopLineStatus(
                line = line, targetOrder = key.third, targetStopId = CITYBUS_PREFIX + stopId,
                targetStopName = info.displayName, statusText = if (arrivals.isEmpty()) "暂无实时到站数据" else "预计到站",
                approachingBuses = arrivals.citybusArrivalsToBuses(key.third)
            )
        }.sortedBy { it.line.lineNo.lowercase() }
        val lat = info.latValue.takeIf { it != 0.0 } ?: request.stationLat ?: 0.0
        val lng = info.lngValue.takeIf { it != 0.0 } ?: request.stationLng ?: 0.0
        return listOf(NearbyStop(
            stopId = CITYBUS_PREFIX + stopId, name = info.displayName,
            distanceMeters = distance(request.userLat, request.userLng, lat, lng),
            wgsLat = lat, wgsLng = lng, lines = resultLines, source = sourceType
        ))
    }

    override suspend fun getLineDetail(city: TransitCity, request: LineDetailRequest): BusLineDetail {
        val ref = parseCitybusLineId(request.lineId)
        val routeId = ref?.route ?: request.lineId.removePrefix(CITYBUS_PREFIX)
        val direction = ref?.direction ?: if (request.directionHint == 1) "I" else "O"
        val meta = routes().firstOrNull { it.route == routeId }
            ?: throw IOException("城巴线路不存在：${request.lineId}")
        val routeStops = getData(
            "v2/transport/citybus/route-stop/CTB/$routeId/${if (direction == "I") "inbound" else "outbound"}",
            ListSerializer(CitybusRouteStopDto.serializer())
        ).sortedBy { it.seq }
        val stopModels = coroutineScope {
            routeStops.map { routeStop -> async {
                runCatching { stop(routeStop.stop).toBusStop(routeStop.seq) }
                    .getOrElse { BusStop(CITYBUS_PREFIX + routeStop.stop, routeStop.stop, routeStop.seq) }
            } }.awaitAll()
        }
        val target = request.stationId?.removePrefix(CITYBUS_PREFIX)?.let { id -> stopModels.firstOrNull { it.stopId == CITYBUS_PREFIX + id } }
            ?: request.targetOrder?.takeIf { it > 0 }?.let { order -> stopModels.firstOrNull { it.order == order } }
            ?: stopModels.firstOrNull()
        val arrivals = target?.let {
            getData(
                "v2/transport/citybus/eta/ctb/${it.stopId.removePrefix(CITYBUS_PREFIX)}/$routeId",
                ListSerializer(CitybusEtaDto.serializer())
            )
                .filter { row -> row.dir.equals(direction, true) && row.seq == it.order }
        }.orEmpty()
        val reverse = meta.toLineDirection(if (direction == "I") "O" else "I")
        return BusLineDetail(
            line = meta.toLineDirection(direction), reverseDirection = reverse, stops = stopModels,
            buses = arrivals.citybusArrivalsToBuses(target?.order ?: 1),
            operatingState = if (arrivals.isEmpty()) LineOperatingState.NO_REALTIME else LineOperatingState.RUNNING,
            statusDescription = ETA_ONLY_DESCRIPTION,
            targetOrder = target?.order ?: 0
        )
    }

    override suspend fun getTimetable(city: TransitCity, line: BusLineDirection, atTimeHHMM: String?): LineTimetable =
        LineTimetable(line.lineId, line.name, depDesc = "官方开放接口提供实时预计到站时间，不提供完整运营时刻表")

    private fun CitybusRouteDto.toLineDirection(direction: String): BusLineDirection {
        val inbound = direction.equals("I", true) || direction.equals("inbound", true)
        return BusLineDirection(
            lineId = citybusLineId(route, if (inbound) "I" else "O"), name = route, lineNo = route,
            direction = if (inbound) 1 else 0,
            startStop = if (inbound) destinationSc.ifBlank { destinationTc } else originSc.ifBlank { originTc },
            endStop = if (inbound) originSc.ifBlank { originTc } else destinationSc.ifBlank { destinationTc },
            source = sourceType
        )
    }

    private fun fallbackDirection(route: String, direction: String) = BusLineDirection(
        lineId = citybusLineId(route, direction), name = route, lineNo = route,
        direction = if (direction.equals("I", true)) 1 else 0,
        startStop = route, endStop = route, source = sourceType
    )

    private fun CitybusStopDto.toBusStop(order: Int) = BusStop(
        stopId = CITYBUS_PREFIX + stop, name = displayName, order = order, wgsLat = latValue, wgsLng = lngValue
    )
}

/** Shared HTTP and ETA conversion for the built-in Hong Kong public APIs. */
abstract class HongKongApiProvider(
    httpClient: HttpClient,
    private val configProvider: () -> CustomSourceConfig,
    private val apiProvider: TransitApiProvider
) : BaseTransitApiClient(httpClient), ITransitProvider {
    protected abstract fun ownsId(id: String): Boolean
    override fun supportsLine(lineId: String): Boolean = ownsId(lineId)
    override fun supportsStop(request: StopDetailRequest): Boolean =
        listOfNotNull(request.stopId, request.physicalStId, request.namesakeStId).any(::ownsId)
    override fun stopDetailIncludesBuses() = true

    override suspend fun getSupportedCities(): List<TransitCity> = listOf(
        TransitCity(
            cityId = HONG_KONG_CITY_ID, cityName = "香港", pinyin = "xianggang", province = "香港", isHot = true
        )
    )

    override suspend fun getTimetable(
        city: TransitCity,
        line: BusLineDirection,
        atTimeHHMM: String?
    ): LineTimetable = LineTimetable(line.lineId, line.name, depDesc = "官方开放接口未提供完整运营时刻表")

    protected fun currentConfig(): CustomSourceConfig {
        val config = configProvider()
        if (config.provider == TransitApiProvider.NONE) throw DataSourceNotConfiguredException()
        if (config.provider != apiProvider) throw IOException("该线路不属于当前配置的公交 API")
        if (!config.isConfigured) {
            throw IOException("当前 API 地址尚未配置，请检查「我的 → 实时数据 API」")
        }
        return config
    }

    protected suspend fun <T> getData(path: String, serializer: KSerializer<T>): T =
        getJson(currentConfig(), path, serializer, unwrapData = true)

    protected suspend fun <T> getJson(
        config: CustomSourceConfig,
        path: String,
        serializer: KSerializer<T>,
        unwrapData: Boolean = false
    ): T {
        val response = executeHttpCall {
            url("${config.normalizedBaseUrl}/$path")
            method = HttpMethod.Get
            header(HttpHeaders.Accept, "application/json")
            if (apiProvider.acceptsBearerToken && config.token.isNotBlank()) {
                header(HttpHeaders.Authorization, "Bearer ${config.token.trim()}")
            }
        }
        if (!response.isSuccessful) throw IOException("公交 API 返回 HTTP ${response.code}（${response.safeUrl}）")
        val body = response.body.ifBlank { throw IOException("公交 API 返回空响应（${response.safeUrl}）") }
        return try {
            val root = json.parseToJsonElement(body)
            val data = if (unwrapData) {
                root.jsonObject["data"] ?: throw IllegalArgumentException("响应缺少 data 字段")
            } else root
            json.decodeFromJsonElement(serializer, data)
        } catch (e: Exception) {
            throw IOException("公交 API 响应格式无法识别（${response.safeUrl}）：${e.message}", e)
        }
    }

    protected fun distance(userLat: Double?, userLng: Double?, stopLat: Double, stopLng: Double): Int? {
        if (userLat == null || userLng == null || userLat == 0.0 || userLng == 0.0 || stopLat == 0.0 || stopLng == 0.0) return null
        return RouteProjectionMath.calculateDistanceMeters(userLat, userLng, stopLat, stopLng)
    }

    internal fun List<KmbEtaDto>.kmbArrivalsToBuses(order: Int): List<LiveBus> = mapNotNull { row ->
        row.eta?.let { eta -> etaLiveBus("kmb:${row.route}:${row.bound}:${row.etaSeq ?: 0}", row.etaSeq ?: 0, order, eta, row.destinationSc.orEmpty()) }
    }.sortedBy { it.etaSeconds }

    internal fun List<CitybusEtaDto>.citybusArrivalsToBuses(order: Int): List<LiveBus> = mapNotNull { row ->
        row.eta?.let { eta -> etaLiveBus("ctb:${row.route}:${row.dir}:${row.etaSeq ?: 0}", row.etaSeq ?: 0, order, eta, row.destinationSc ?: row.dest.orEmpty()) }
    }.sortedBy { it.etaSeconds }

    private fun etaLiveBus(id: String, etaSequence: Int, order: Int, eta: String, destination: String): LiveBus {
        val seconds = runCatching {
            ((Instant.parse(eta).toEpochMilliseconds() - Clock.System.now().toEpochMilliseconds()) / 1_000L)
                .coerceAtLeast(1L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }.getOrDefault(-1)
        return LiveBus(
            busId = id, plateOrFleetNo = "预计班次${etaSequence.coerceAtLeast(1)}", order = order,
            segmentProgress = 0f, isArrived = false, etaSeconds = seconds,
            expectedArrivalTimeText = eta.substringAfter('T').take(5), nextStopName = destination
        )
    }

    companion object {
        const val ETA_ONLY_DESCRIPTION = "此官方接口提供预计到站时间，不包含车辆实时坐标"
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; coerceInputValues = true }
    }
}

private fun List<KmbRouteDto>.toKmbSummary(route: String) = BusLineSummary(
    name = route, lineNo = route,
    directions = distinctBy { it.bound to it.serviceType }.map { row ->
        BusLineDirection(
            lineId = kmbLineId(row.route, row.bound, row.serviceType), name = row.route, lineNo = row.route,
            direction = if (row.bound.equals("I", true)) 1 else 0,
            startStop = row.originSc.ifBlank { row.originTc }, endStop = row.destinationSc.ifBlank { row.destinationTc },
            source = DataSourceType.KMB
        )
    },
    source = DataSourceType.KMB
)

private fun KmbRouteDto.toLineDirection() = BusLineDirection(
    lineId = kmbLineId(route, bound, serviceType), name = route, lineNo = route,
    direction = if (bound.equals("I", true)) 1 else 0,
    startStop = originSc.ifBlank { originTc }, endStop = destinationSc.ifBlank { destinationTc },
    source = DataSourceType.KMB
)

private fun KmbStopDto.toNearbyStop(userLat: Double?, userLng: Double?) = NearbyStop(
    stopId = KMB_PREFIX + stop, name = nameSc.ifBlank { nameTc },
    distanceMeters = if (userLat == null || userLng == null || latValue == 0.0 || lngValue == 0.0) null
        else RouteProjectionMath.calculateDistanceMeters(userLat, userLng, latValue, lngValue),
    wgsLat = latValue, wgsLng = lngValue, source = DataSourceType.KMB
)

private fun KmbStopDto.toBusStop(order: Int) = BusStop(
    stopId = KMB_PREFIX + stop, name = nameSc.ifBlank { nameTc }, order = order, wgsLat = latValue, wgsLng = lngValue
)

private fun CitybusRouteDto.toLineDirection(direction: String): BusLineDirection {
    val inbound = direction.equals("I", true) || direction.equals("inbound", true)
    return BusLineDirection(
        lineId = citybusLineId(route, if (inbound) "I" else "O"), name = route, lineNo = route,
        direction = if (inbound) 1 else 0,
        startStop = if (inbound) destinationSc.ifBlank { destinationTc } else originSc.ifBlank { originTc },
        endStop = if (inbound) originSc.ifBlank { originTc } else destinationSc.ifBlank { destinationTc },
        source = DataSourceType.CITYBUS
    )
}

private fun CitybusStopDto.displayName(): String = nameSc.ifBlank { nameTc }.ifBlank { nameEn }
private val CitybusStopDto.displayName: String get() = displayName()
internal val CitybusStopDto.latValue: Double get() = lat.toDoubleOrNull() ?: 0.0
internal val CitybusStopDto.lngValue: Double get() = longitude.toDoubleOrNull() ?: 0.0
internal val KmbStopDto.latValue: Double get() = lat.toDoubleOrNull() ?: 0.0
internal val KmbStopDto.lngValue: Double get() = longitude.toDoubleOrNull() ?: 0.0
internal val KmbRouteStopDto.seqValue: Int? get() = sequence.toIntOrNull()

private fun kmbLineId(route: String, bound: String, serviceType: String) = "$KMB_PREFIX$route|$bound|$serviceType"
private fun citybusLineId(route: String, direction: String) = "$CITYBUS_PREFIX$route|${direction.uppercase()}"

private data class KmbLineRef(val route: String, val bound: String, val serviceType: String)
private fun parseKmbLineId(id: String): KmbLineRef? {
    if (!id.startsWith(KMB_PREFIX)) return null
    val pieces = id.removePrefix(KMB_PREFIX).split('|')
    return pieces.takeIf { it.size == 3 }?.let { KmbLineRef(it[0], it[1], it[2]) }
}

private data class CitybusLineRef(val route: String, val direction: String)
private fun parseCitybusLineId(id: String): CitybusLineRef? {
    if (!id.startsWith(CITYBUS_PREFIX)) return null
    val pieces = id.removePrefix(CITYBUS_PREFIX).split('|')
    return pieces.takeIf { it.size == 2 }?.let { CitybusLineRef(it[0], it[1]) }
}

@Serializable
internal data class KmbRouteDto(
    val route: String,
    val bound: String,
    @SerialName("service_type") val serviceType: String,
    @SerialName("orig_sc") val originSc: String = "",
    @SerialName("dest_sc") val destinationSc: String = "",
    @SerialName("orig_tc") val originTc: String = "",
    @SerialName("dest_tc") val destinationTc: String = ""
)

@Serializable
internal data class KmbStopDto(
    val stop: String,
    @SerialName("name_sc") val nameSc: String = "",
    @SerialName("name_tc") val nameTc: String = "",
    val lat: String = "0",
    @SerialName("long") val longitude: String = "0"
)

@Serializable
internal data class KmbRouteStopDto(
    val stop: String,
    val seq: String = "0"
) {
    val sequence: String get() = seq
}

@Serializable
internal data class KmbEtaDto(
    val route: String,
    @SerialName("dir") val bound: String,
    @SerialName("service_type") val serviceTypeValue: JsonPrimitive? = null,
    val seq: JsonPrimitive? = null,
    val eta: String? = null,
    @SerialName("eta_seq") val etaSeq: Int? = null,
    @SerialName("dest_sc") val destinationSc: String? = null
) {
    val serviceType: String get() = serviceTypeValue?.contentOrNull.orEmpty()
    val seqValue: Int? get() = seq?.contentOrNull?.toIntOrNull()
}

@Serializable
internal data class CitybusRouteDto(
    val route: String,
    @SerialName("orig_sc") val originSc: String = "",
    @SerialName("dest_sc") val destinationSc: String = "",
    @SerialName("orig_tc") val originTc: String = "",
    @SerialName("dest_tc") val destinationTc: String = ""
)

@Serializable
internal data class CitybusStopDto(
    val stop: String,
    @SerialName("name_sc") val nameSc: String = "",
    @SerialName("name_tc") val nameTc: String = "",
    @SerialName("name_en") val nameEn: String = "",
    val lat: String = "0",
    @SerialName("long") val longitude: String = "0"
)

@Serializable
internal data class CitybusRouteStopDto(
    val route: String,
    val dir: String,
    val seq: Int,
    val stop: String
)

@Serializable
internal data class CitybusEtaDto(
    val route: String,
    val dir: String = "O",
    val seq: Int = 1,
    val stop: String = "",
    val eta: String? = null,
    @SerialName("eta_seq") val etaSeq: Int? = null,
    @SerialName("dest_sc") val destinationSc: String? = null,
    val dest: String? = null
)
