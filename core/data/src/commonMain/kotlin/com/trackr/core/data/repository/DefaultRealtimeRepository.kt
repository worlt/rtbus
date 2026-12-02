package com.trackr.core.data.repository

import com.trackr.core.data.provider.TransitProviderCoordinator
import com.trackr.core.domain.arrival.StopOrderResolver
import com.trackr.core.domain.platform.MonotonicClock
import com.trackr.core.domain.platform.ProcessMonotonicClock
import com.trackr.core.model.BusLineDetail
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusLineSummary
import com.trackr.core.model.BusStop
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.FavoriteItem
import com.trackr.core.model.FavoriteStation
import com.trackr.core.model.LineTimetable
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.NearbyStopLineStatus
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.TransitCity
import com.trackr.core.model.TransitSearchResult
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest
import com.trackr.core.network.remote.common.SingleFlightCache
import com.trackr.core.network.remote.common.suspendRunCatching
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class DefaultRealtimeRepository(
    private val coordinator: TransitProviderCoordinator,
    private val settings: SettingsRepository,
    private val favoritesRepository: FavoritesRepository,
    private val searchHistory: SearchHistoryRepository,
    clock: MonotonicClock = ProcessMonotonicClock,
    fetchScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) : RealtimeRepository {

    /** 内存中的静态站表缓存（lineId -> List<BusStop>），受 [stopsLock] 保护 */
    private val stopsLock = SynchronizedObject()
    private val stopsCache = HashMap<StaticStopsKey, List<BusStop>>()
    private data class StaticStopsKey(val config: CustomSourceConfig, val cityId: String, val source: DataSourceType?, val lineId: String)

    /**
     * 线路详情 key：同一数据源 / 城市 / 线路 / 候车站的请求视为同一份数据
     */
    private data class LineDetailKey(
        val config: CustomSourceConfig,
        val source: DataSourceType,
        val cityId: String,
        val adcode: String,
        val lineId: String,
        val targetOrder: Int?,
        val stationId: String?
    )

    /**
     * 线路详情 in-flight 去重 + 短 TTL 缓存：
     * 首页收藏、详情页、追踪服务、小组件等同时请求同一线路时只发一次上游请求。
     */
    private val lineDetailFlights = SingleFlightCache<LineDetailKey, BusLineDetail>(
        ttlMillis = LINE_DETAIL_CACHE_TTL_MS,
        maxEntries = LINE_DETAIL_CACHE_MAX_ENTRIES,
        scope = fetchScope,
        clock = clock
    )

    private val _lineDetailUpdates = MutableSharedFlow<LineDetailUpdate>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    override val lineDetailUpdates: Flow<LineDetailUpdate> = _lineDetailUpdates.asSharedFlow()

    /** 收藏卡「没车时下一班」的时刻表短缓存：同一条线 30 秒内只查一次 */
    private val favoriteTimetableFlights = SingleFlightCache<Pair<CustomSourceConfig, String>, LineTimetable>(
        ttlMillis = FAVORITE_TIMETABLE_TTL_MS,
        maxEntries = 64,
        scope = fetchScope,
        clock = clock
    )

    override suspend fun getSupportedCities(forceRefresh: Boolean): Result<List<TransitCity>> = suspendRunCatching {
        coordinator.getSupportedCities(forceRefresh)
    }

    override suspend fun listAllLines(city: TransitCity): Result<List<BusLineSummary>> = runCatching {
        coordinator.listAllLines(city, settings.engineMode.value)
    }

    override suspend fun getNearbyStops(
        city: TransitCity,
        wgsLat: Double,
        wgsLng: Double,
        limit: Int
    ): Result<List<NearbyStop>> = runCatching {
        coordinator.getNearbyStops(city, wgsLat, wgsLng, limit, settings.engineMode.value)
    }

    override suspend fun getStopDetail(
        city: TransitCity,
        stopId: String?,
        stopName: String?,
        physicalStId: String?,
        namesakeStId: String?,
        stationLat: Double?,
        stationLng: Double?,
        userLat: Double?,
        userLng: Double?
    ): Result<List<NearbyStop>> = suspendRunCatching {
        val request = StopDetailRequest(
            stopId = stopId,
            stopName = stopName,
            physicalStId = physicalStId,
            namesakeStId = namesakeStId,
            stationLat = stationLat,
            stationLng = stationLng,
            userLat = userLat,
            userLng = userLng
        )
        coordinator.getStopDetail(city, request, settings.engineMode.value)
    }

    override suspend fun search(
        city: TransitCity,
        keyword: String,
        userLat: Double?,
        userLng: Double?
    ): Result<TransitSearchResult> = runCatching {
        val result = coordinator.search(
            city = city,
            keyword = keyword,
            mode = settings.engineMode.value,
            userLat = userLat,
            userLng = userLng
        )
        if (result.lines.isNotEmpty() || result.stops.isNotEmpty()) {
            searchHistory.addSearchHistory(keyword)
        }
        result
    }

    override suspend fun getLineDetail(
        city: TransitCity,
        lineId: String,
        targetOrder: Int?,
        stationId: String?,
        wgsLat: Double?,
        wgsLng: Double?,
        source: DataSourceType,
        lineNameHint: String,
        directionHint: Int
    ): Result<BusLineDetail> {
        val request = LineDetailRequest(
            lineId = lineId,
            targetOrder = targetOrder,
            stationId = stationId,
            wgsLat = wgsLat,
            wgsLng = wgsLng,
            source = source,
            lineNameHint = lineNameHint,
            directionHint = directionHint
        )
        val config = settings.customSource.value
        val key = LineDetailKey(
            config = config,
            source = source,
            cityId = city.cityId,
            adcode = city.adcode.orEmpty(),
            lineId = lineId,
            targetOrder = targetOrder,
            stationId = stationId
        )
        return suspendRunCatching {
            lineDetailFlights.get(key) {
                fetchLineDetail(city, request, config).also { detail ->
                    // 每份真正从上游拿到的数据都广播出去：追踪服务等车时直接用页面刚拿到的这份刷新通知，

                    if (settings.customSource.value == config) {
                        _lineDetailUpdates.tryEmit(LineDetailUpdate(source, lineId, targetOrder, detail))
                    }
                }
            }
        }
    }

    private suspend fun fetchLineDetail(city: TransitCity, request: LineDetailRequest, config: CustomSourceConfig): BusLineDetail {
        val key = StaticStopsKey(config, city.cityId, request.source, request.lineId)
        val detail = coordinator.getLineDetail(city, request, settings.engineMode.value)

        // 静态站表内存缓存维护
        val effectiveStops = synchronized(stopsLock) {
            if (detail.stops.isNotEmpty()) {
                stopsCache[key] = detail.stops
                detail.stops
            } else {
                stopsCache[key] ?: detail.stops
            }
        }

        return if (effectiveStops !== detail.stops) {
            detail.copy(stops = effectiveStops)
        } else {
            detail
        }
    }

    override suspend fun getTimetable(
        city: TransitCity,
        line: BusLineDirection,
        atTimeHHMM: String?
    ): Result<LineTimetable> = runCatching {
        coordinator.getTimetable(city, line, atTimeHHMM)
    }

    override fun stopDetailIncludesBuses(source: DataSourceType): Boolean =
        coordinator.providerFor(source)?.stopDetailIncludesBuses() ?: true

    /** 收藏线路没车、线路详情又没给下一班时，用时刻表兜一次（30 秒内同一条线复用） */
    private suspend fun nextDepartureFromTimetable(city: TransitCity, line: BusLineDirection): String? {
        val key = settings.customSource.value to "${line.source.name}|${line.lineId}|${line.direction}|${city.cityId}|${city.adcode.orEmpty()}"
        val timetable = runCatching {
            favoriteTimetableFlights.get(key) {
                coordinator.getTimetable(city, line)
            }
        }.getOrNull() ?: return null
        return timetable.nextDeparture
    }

    override suspend fun refreshFavoritesRealtime(): Result<Map<String, NearbyStop>> = runCatching {
        val favs = favoritesRepository.favorites.value
        val stations = favoritesRepository.favoriteStations.value
        if (favs.isEmpty() && stations.isEmpty()) return@runCatching emptyMap()

        coroutineScope {

            val stationTasks = stations.map { station -> async { station.id to fetchFavoriteStation(station) } }
            val tasks = favs.map { fav ->
                async {
                    val city = TransitCity(
                        cityId = fav.cityId,
                        cityName = fav.cityName,
                        adcode = fav.adcode.takeIf { it.isNotBlank() }
                    )
                    suspend fun fetch(order: Int) = runCatching {
                        getLineDetail(
                            city = city,
                            lineId = fav.lineId,
                            targetOrder = order,
                            stationId = fav.targetStopId,
                            source = fav.source
                        ).getOrNull()
                    }.getOrNull()

                    var targetOrder = fav.targetOrder
                    var lineRes = fetch(targetOrder)

                    val corrected = lineRes?.let {
                        StopOrderResolver.correctedOrder(
                            stops = it.stops,
                            order = targetOrder,
                            stopName = fav.targetStopName,
                            lat = fav.wgsLat,
                            lng = fav.wgsLng,
                            nameMismatchIsSuspect = fav.source == DataSourceType.KMB
                        )
                    }
                    if (corrected != null) {
                        targetOrder = corrected
                        lineRes = fetch(corrected) ?: lineRes
                    }

                    if (lineRes != null) {
                        val approaching = lineRes.buses.filter { it.order <= targetOrder }

                        // 没车又没给时回落时刻表，收藏卡才不会只剩「暂无在途车辆」。
                        val nextDeparture = lineRes.nextDepartureFromStart
                            ?: if (approaching.isEmpty()) {
                                nextDepartureFromTimetable(city, lineRes.line)
                            } else {
                                null
                            }
                        val lineStatus = NearbyStopLineStatus(
                            line = lineRes.line,
                            targetOrder = targetOrder,
                            targetStopId = fav.targetStopId,
                            targetStopName = fav.targetStopName,
                            statusText = lineRes.statusDescription,
                            preArrivalTime = nextDeparture,
                            approachingBuses = approaching
                        )
                        val stop = NearbyStop(
                            stopId = fav.targetStopId,
                            name = fav.targetStopName,
                            wgsLat = fav.wgsLat,
                            wgsLng = fav.wgsLng,
                            lines = listOf(lineStatus)
                        )
                        fav.id to stop
                    } else null
                }
            }
            val stationResults = stationTasks.awaitAll().mapNotNull { (id, stop) ->
                stop?.let { FavoriteItem.stationKey(id) to it }
            }
            tasks.awaitAll().filterNotNull().toMap() + stationResults
        }
    }

    /**
     * 查一个收藏的站的默认站台。请求失败返回 null（首页沿用「正在查车」）；请求成功但找不到站台时返回一个
     * 没有线路的站（首页显示「暂时查不到」）。
     */
    private suspend fun fetchFavoriteStation(station: FavoriteStation): NearbyStop? {
        val city = TransitCity(
            cityId = station.cityId,
            cityName = station.cityName,
            adcode = station.adcode.takeIf { it.isNotBlank() }
        )
        val platforms = getStopDetail(
            city = city,
            stopId = station.stopId.takeIf { it.isNotBlank() },
            stopName = station.stopName.takeIf { it.isNotBlank() },
            physicalStId = station.physicalStId.takeIf { it.isNotBlank() },
            namesakeStId = station.namesakeStId.takeIf { it.isNotBlank() },
            stationLat = station.wgsLat.takeIf { it > 0.0 },
            stationLng = station.wgsLng.takeIf { it > 0.0 }
        ).getOrNull() ?: return null
        return StationPlatformMatcher.pick(platforms, station)
            ?: NearbyStop(stopId = station.stopId, name = station.stopName, source = station.source)
    }

    companion object {
        /**
         * 线路详情短缓存时长：小于 3 秒的轮询周期，保证每轮轮询都拿到新数据；
         * 只用来合并同一时刻的重复请求（追踪服务、线路页、首页同时请求同一条线）
         */
        const val LINE_DETAIL_CACHE_TTL_MS = 2_000L
        const val LINE_DETAIL_CACHE_MAX_ENTRIES = 64

        /** 收藏卡时刻表回落缓存时长 */
        const val FAVORITE_TIMETABLE_TTL_MS = 30_000L
    }
}
