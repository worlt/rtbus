package com.trackr.feature.bus.home

import com.trackr.core.model.DataSourceType
import com.trackr.core.model.EngineMode
import com.trackr.core.model.FavoriteGroup
import com.trackr.core.model.FavoriteItem
import com.trackr.core.model.FavoriteStationLine
import com.trackr.core.model.GroupColor
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.TrackingSession
import com.trackr.core.model.TrackingSessionState
import com.trackr.core.model.TransitCity
import com.trackr.ui.components.arrival.ArrivalUi

data class BusHomeUiState(
    val currentCity: TransitCity = DEFAULT_CITY,
    val sourceConfigured: Boolean = false,
    val sourceName: String = "当前无数据源",
    val sourceError: String? = null,
    val nearbyStops: List<NearbyStop> = emptyList(),
    val isLoadingNearby: Boolean = false,
    /** 收藏的车（站 + 线），小组件 / 快捷方式也用这份 */
    val favorites: List<FavoriteStationLine> = emptyList(),
    /** 收藏的车的实时到站，key 是 [FavoriteStationLine.id] */
    val favoritesRealtime: Map<String, NearbyStop> = emptyMap(),

    val favoriteItems: List<FavoriteItem> = emptyList(),
    val favoriteGroups: List<FavoriteGroup> = emptyList(),
    /** 分组 chips 选中的分组；null =「全部」 */
    val selectedGroupId: String? = null,
    /** 当前这一程的追踪状态（主会话：单线路、路线、一起等排第一的那条） */
    val activeTracking: TrackingSessionState = TrackingSessionState(),
    /** 全部追踪会话（可以同时追多项）；没在追踪时为空 */
    val trackingSessions: List<TrackingSession> = emptyList(),
    val isRefreshing: Boolean = false,
    val engineMode: EngineMode = EngineMode.CUSTOM,
    /** 当前配置的数据源返回的线路目录；不支持列目录时为空 */
    val cityLines: List<CityLineUi> = emptyList(),
    val isLoadingCityLines: Boolean = false,
    /** 「每次询问」时点乘车码弹出的平台选择 */
    val isTransitCodeSheetOpen: Boolean = false,
    /** 右下角「乘车码」悬浮按钮显不显示（「我的」里可以关掉，用 NFC 的嫌它挡列表） */
    val showTransitCodeButton: Boolean = true,

    val sortNearbyByArrival: Boolean = false,

    val favoritesCurrentCityOnly: Boolean = false,

    val isFavoritesExpanded: Boolean = false,

    val userMessages: List<UserMessage> = emptyList(),

    // ---- 给页面画的 UI 模型 ----
    val trackingCards: List<TrackingCardUi> = emptyList(),
    val favoriteRows: List<FavoriteRowUi> = emptyList(),
    /** 收藏列表里是否存在非当前城市的条目（决定「收藏」标题右侧是否显示城市筛选入口） */
    val hasOtherCityFavorites: Boolean = false,
    val nearbyCards: List<NearbyStopUi> = emptyList()
) {
    val isBusy: Boolean get() = isRefreshing || isLoadingCityLines
    companion object {
        val DEFAULT_CITY = TransitCity(cityId = "", cityName = "")
    }
}

/** 一次性消息。[id] 用来回报「显示过了」 */
data class UserMessage(
    val id: Long,
    val text: String,
    /** 长辈版换一种说法（长辈首页没有下拉刷新）；null 时两版一样 */
    val elderText: String? = null
)

/** 打开线路页要的参数（和 `ScreenKey.LineDetail` 一一对应） */
data class LineTarget(
    val cityId: String,
    val lineId: String,
    val targetOrder: Int,
    val stopId: String,
    val source: DataSourceType,
    val lineName: String,
    val trackingSessionId: String? = null
)

/**
 * 首页「数据源线路」里的一行。
 * 一条线路只占一行；正反两个方向都有的，起点终点之间用「⇄」表示，进详情可以换向。
 */
data class CityLineUi(
    val key: String,
    val lineName: String,
    val startStop: String,
    val endStop: String,
    /** 有对开方向（upDown 0/1 都有） */
    val isBidirectional: Boolean,
    val open: LineTarget
)

/** 打开站点页要的参数（和 `ScreenKey.StopDetail` 一一对应） */
data class StopTarget(
    val cityId: String,
    val stopId: String,
    val stopName: String,
    val physicalStId: String,
    val namesakeStId: String,
    val lat: Double,
    val lng: Double
)

/**
 * 首页顶上的一张追踪卡。同时追多项时每项一张（一起等的几条线也各一张），各自点进自己的线路页。
 *
 * @param key LazyColumn 的 key（一起等按线拆开，所以是「会话 + 线」）
 * @param sessionId 这张卡属于哪一份追踪会话（点「结束」用）
 * @param title 第一行（「追踪 325 · 科技园站」「路线 家 → 公司 · 第 1 程，共 2 程」）
 * @param arrival 大字（这项最先到的那辆）
 * @param detail 大字下面一行（「还有 2 站 · 约 4 分钟」「到站了，快去上车」）
 * @param open 点卡片去哪个线路页
 * @param spoken「读给我听」读的整句（长辈版）；空串 = 不给读（已经在车上）
 * @param watchLineId 一起等里的一条线：点「结束」只去掉这一条；null = 结束整份会话
 */
data class TrackingCardUi(
    val key: String,
    val sessionId: String,
    val title: String,
    val arrival: ArrivalUi,
    val detail: String,
    val open: LineTarget,
    val spoken: String = "",
    val watchLineId: String? = null,
    val vehiclePosition: String? = null,
    val vehiclePlate: String? = null
)

/** 收藏合一列表里的一行 */
sealed interface FavoriteRowUi {
    /** 合一列表的 key（`stop_x` / `route_x` / `station_x`，类型之间不重复） */
    val key: String

    val groupColor: GroupColor?

    /**
     * 收藏的车：「325 · 科技园站上车 · → 科技园」+ 到站。
     * @param arrival 还没拿到实时数据时是「正在查车」
     * @param spoken「读给我听」读的整句（长辈版），如「325路，开往科技园，还有 2 站，大约 4 分钟到科技园站」
     */
    data class Stop(
        override val key: String,
        val lineName: String,
        val boardText: String,
        val direction: String,
        val arrival: ArrivalUi,
        val open: LineTarget,
        val spoken: String = "",
        override val groupColor: GroupColor? = null
    ) : FavoriteRowUi

    data class Station(
        override val key: String,
        val title: String,
        val lines: List<StationLineUi>,
        val lineCount: Int,
        val status: StationStatus,
        val arrival: ArrivalUi?,
        val open: StopTarget,
        val spoken: String = "",
        override val groupColor: GroupColor? = null
    ) : FavoriteRowUi

    /** 收藏的路线：「家 → 公司」+「325 › 19 · 换乘 1 次」 */
    data class Route(
        override val key: String,
        val routeId: String,
        val title: String,
        val linesText: String,
        override val groupColor: GroupColor? = null
    ) : FavoriteRowUi
}

/** 收藏的站有没有拿到数据 */
enum class StationStatus { Loading, Ready, NotFound }

/** 收藏的站里的一条线：「19」「2 分」（[short] 是到站的短写） */
data class StationLineUi(
    val lineName: String,
    val direction: String,
    val short: String,
    val arrival: ArrivalUi
)

/** 附近的一个站 */
data class NearbyStopUi(
    val key: String,
    val name: String,
    /** 「120 米 · 8 条线 · 地铁 1 号线」 */
    val meta: String,
    val lines: List<NearbyLineUi>,
    val open: StopTarget
)

/** 附近站里的一条线：「325 → 科技园 · 4 分钟」 */
data class NearbyLineUi(
    val key: String,
    val lineName: String,
    val direction: String,
    val arrival: ArrivalUi,
    val open: LineTarget
)
