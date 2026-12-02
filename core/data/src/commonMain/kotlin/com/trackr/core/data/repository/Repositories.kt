package com.trackr.core.data.repository

import com.trackr.core.model.CustomSourceConfig

import com.trackr.core.model.ThemeColors
import com.trackr.core.model.BusLineDetail
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusLineSummary
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.EngineMode
import com.trackr.core.model.FavoriteGroup
import com.trackr.core.model.GroupColor
import com.trackr.core.model.FavoriteItem
import com.trackr.core.model.FavoriteStation
import com.trackr.core.model.FavoriteStationLine
import com.trackr.core.model.LineTimetable
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.RailMode
import com.trackr.core.model.ThemeMode
import com.trackr.core.model.TransitCity
import com.trackr.core.model.TransitCodeProvider
import com.trackr.core.model.TransitGroup
import com.trackr.core.model.TransitSearchResult
import com.trackr.core.model.UiMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/**
 * API 配置、乘车码、显示偏好与通知设置。
 */
interface SettingsRepository {
    val selectedCity: StateFlow<TransitCity>

    /** 兼容旧设置的接口；运行时固定为 CUSTOM。 */
    val engineMode: StateFlow<EngineMode>
    val customSource: StateFlow<CustomSourceConfig>
    val preferredTransitCodeProvider: StateFlow<TransitCodeProvider>

    /**
     * 「乘车码」按钮显不显示，默认显示：首页右下角悬浮按钮、线路详情底栏圆钮、站点详情底栏圆钮都听它，
     * 长辈版线路页 / 换站页 / 站点页底部的「出示乘车码」也一样。
     * 用 NFC 刷卡的人用不到它，开着反而挡住列表最后几条，所以可以在「我的」里关掉。
     */
    val showTransitCodeButton: StateFlow<Boolean>

    val voiceAlerts: StateFlow<Boolean>
    /** 到站/进站等追踪提醒是否震动，默认开 */
    val vibrationAlerts: StateFlow<Boolean>

    val sortLinesByArrival: StateFlow<Boolean>

    val favoritesCurrentCityOnly: StateFlow<Boolean>

    /** 检查更新时也收测试版（beta 通道），默认关；只有 Android 有应用内更新 */
    val betaUpdates: StateFlow<Boolean>
    val isLiveNotificationEnabled: StateFlow<Boolean>

    /** 追踪通知在锁屏显示全部内容（D3），默认开；关了锁屏只显示「实时公交 · 追踪中」 */
    val showOnLockScreen: StateFlow<Boolean>

    val alertThresholdStops: StateFlow<Int>

    val uiMode: StateFlow<UiMode>

    /** 线路详情走向条样式；没存过或认不出按 [RailMode.Horizontal] */
    val railMode: StateFlow<RailMode>

    val themeMode: StateFlow<ThemeMode>
    val themeColors: StateFlow<ThemeColors>

    /** 系统字体放大时的「试试长辈版」提示已经点过（打开或先不用），之后不再提示 */
    val fontScalePromptDismissed: StateFlow<Boolean>

    fun setEngineMode(mode: EngineMode)
    fun setCustomSource(config: CustomSourceConfig)
    fun setLiveNotificationEnabled(enabled: Boolean)
    fun setShowOnLockScreen(enabled: Boolean)

    /** 超出 1–3 时夹到范围内 */
    fun setAlertThresholdStops(stops: Int)
    fun setUiMode(mode: UiMode)
    fun setRailMode(mode: RailMode)
    fun setThemeMode(mode: ThemeMode)
    fun setThemeColors(colors: ThemeColors)
    fun dismissFontScalePrompt()
    suspend fun selectCity(city: TransitCity)
    suspend fun setPreferredTransitCodeProvider(provider: TransitCodeProvider)
    fun setShowTransitCodeButton(enabled: Boolean)
    fun setVoiceAlerts(enabled: Boolean)
    fun setVibrationAlerts(enabled: Boolean)
    fun setSortLinesByArrival(enabled: Boolean)
    fun setFavoritesCurrentCityOnly(enabled: Boolean)
    fun setBetaUpdates(enabled: Boolean)
}

interface FavoritesRepository {
    /** 收藏的车，按合一顺序 */
    val favorites: StateFlow<List<FavoriteStationLine>>

    /** 合一列表：车 + 路线 + 站，按 sortOrder */
    val favoriteItems: StateFlow<List<FavoriteItem>>

    /** 路线，按合一顺序；每条的 `customGroupId` 和它在 [favoriteItems] 里的分组一致（`sortOrder` 是路线之间的旧排序字段） */
    val routes: StateFlow<List<TransitGroup>>

    /** 收藏分组，按 sortOrder */
    val favoriteGroups: StateFlow<List<FavoriteGroup>>

    /** 有就删、没有就加到最前；返回 true 表示这次是加 */
    suspend fun toggleFavorite(item: FavoriteStationLine): Boolean
    suspend fun removeFavorite(id: String)

    val favoriteStations: StateFlow<List<FavoriteStation>>

    /** 收藏的站：有（同 id）就删、没有就加到最前；返回 true 表示这次是加 */
    suspend fun toggleStation(station: FavoriteStation): Boolean

    /** 改已收藏的站（换默认站台）：内容换成传进来的，位置和分组不变；没收藏时什么都不做 */
    suspend fun updateStation(station: FavoriteStation)
    suspend fun removeStation(id: String)

    /**
     * 拖动排序：[keys]（[FavoriteItem.key]）按给的先后排，占用的还是这些收藏原来的位置，没列出的收藏不动。
     * 所以只给某个分组里的几条也行。认不出的 key 忽略。
     */
    suspend fun move(keys: List<String>)

    /** 改分组；[groupId] 为 null = 不分组。分组不存在或 key 认不出时什么都不做，返回 false */
    suspend fun setGroup(key: String, groupId: String?): Boolean

    /** 新路线加到最后；同 id 的路线已存在就替换内容（位置和分组按传进来的 sortOrder / customGroupId） */
    suspend fun saveRoute(route: TransitGroup)
    suspend fun removeRoute(routeId: String)

    /** 新建分组，排在最后；[color] 为 null 时不设颜色 */
    suspend fun createGroup(name: String, color: GroupColor? = null): FavoriteGroup
    suspend fun renameGroup(groupId: String, newName: String)

    suspend fun setGroupColor(groupId: String, color: GroupColor?)

    /** 删分组：组里的收藏（车和路线）都变不分组，不删 */
    suspend fun deleteGroup(groupId: String)
    suspend fun reorderGroups(groupIds: List<String>)
}

/** 搜索历史：最近的在前，最多 20 条，不分大小写去重 */
interface SearchHistoryRepository {
    val searchHistory: StateFlow<List<String>>

    suspend fun addSearchHistory(query: String)
    suspend fun removeSearchHistory(query: String)
    suspend fun clearSearchHistory()
}

/**
 * 实时查询：城市列表、定位城市、附近、站点、线路、时刻表、搜索；按当前数据源选 Provider。
 * 线路详情按 key 合并并发请求、缓存 6 秒；`getStopDetail` / `getLineDetail` 被取消时照常抛出取消，不包成失败结果。
 */
interface RealtimeRepository {
    suspend fun getSupportedCities(forceRefresh: Boolean = false): Result<List<TransitCity>>

    suspend fun getNearbyStops(
        city: TransitCity,
        wgsLat: Double,
        wgsLng: Double,
        limit: Int = 4
    ): Result<List<NearbyStop>>

    suspend fun getStopDetail(
        city: TransitCity,
        stopId: String? = null,
        stopName: String? = null,
        physicalStId: String? = null,
        namesakeStId: String? = null,
        stationLat: Double? = null,
        stationLng: Double? = null,
        userLat: Double? = null,
        userLng: Double? = null
    ): Result<List<NearbyStop>>

    /** 有结果时把关键字记进搜索历史 */
    suspend fun search(
        city: TransitCity,
        keyword: String,
        userLat: Double? = null,
        userLng: Double? = null
    ): Result<TransitSearchResult>

    suspend fun getLineDetail(
        city: TransitCity,
        lineId: String,
        targetOrder: Int? = null,
        stationId: String? = null,
        wgsLat: Double? = null,
        wgsLng: Double? = null,
        source: DataSourceType = when {
            lineId.startsWith("kmb|") -> DataSourceType.KMB
            lineId.startsWith("ctb|") -> DataSourceType.CITYBUS
            else -> DataSourceType.CUSTOM
        },
        lineNameHint: String = "",
        directionHint: Int = 0
    ): Result<BusLineDetail>

    suspend fun getTimetable(
        city: TransitCity,
        line: BusLineDirection,
        atTimeHHMM: String? = null
    ): Result<LineTimetable>

    fun stopDetailIncludesBuses(source: DataSourceType): Boolean = true

    suspend fun refreshFavoritesRealtime(): Result<Map<String, NearbyStop>>

    suspend fun listAllLines(city: TransitCity): Result<List<BusLineSummary>> = Result.success(emptyList())

    /**
     * 每一份真正从上游拿到的线路详情（命中缓存的不算）。追踪服务等下一轮时订阅它：
     * 页面刚查过同一条线、同一个候车站，就直接拿这份刷新追踪和通知。默认没有（Fake 不用改）。
     */
    val lineDetailUpdates: Flow<LineDetailUpdate> get() = emptyFlow()
}

/** [RealtimeRepository.lineDetailUpdates] 的一项：哪个数据源、哪条线、按哪个候车站查的 */
data class LineDetailUpdate(
    val source: DataSourceType,
    val lineId: String,
    val targetOrder: Int?,
    val detail: BusLineDetail
)
