package com.trackr.ui.screens.stopdetail

import com.trackr.core.domain.arrival.ArrivalDisplay
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.TransitCodeProvider

data class StopDetailUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isPullRefreshing: Boolean = false,
    val stopName: String = "",
    val stops: List<NearbyStop> = emptyList(),
    val selectedStopIndex: Int = 0,
    val platformLabels: List<String> = emptyList(),
    val subtitle: String = "",
    val rows: List<StopLineRowUi> = emptyList(),
    val transferText: String? = null,
    val errorMessage: String? = null,
    val favoriteIds: Set<String> = emptySet(),
    val selecting: Boolean = false,
    val selectedLineKeys: Set<String> = emptySet(),
    val watch: WatchTogetherUi? = null,
    val boardChoice: BoardChoiceUi? = null,
    val preferredTransitCodeProvider: TransitCodeProvider = TransitCodeProvider.ASK_ALWAYS,
    val isTransitCodeSheetOpen: Boolean = false,
    /** 乘车码圆钮显不显示（「我的」里的开关，和首页、线路页同一个） */
    val showTransitCodeButton: Boolean = true,

    val sortByArrival: Boolean = false,

    val isStationFavorite: Boolean = false,
    /**
     * 已收藏的站、用户切到了别的站台：问一次「默认方向改成 X？」，X 是当前站台名。
     * 同一次打开只问一次；null = 不问
     */
    val defaultPlatformPrompt: String? = null
) {
    /** 当前站台名（选线模式顶栏小字「科技园站 · 往北」用）；只有一个站台时为空串 */
    val selectedPlatformLabel: String
        get() = if (stops.size > 1) platformLabels.getOrNull(selectedStopIndex).orEmpty() else ""
}

data class StopLineRowUi(
    val key: String,
    val lineId: String,
    val lineName: String,
    val endStop: String,
    val hours: String,
    val arrival: ArrivalDisplay,
    val isFavorite: Boolean,
    val selectable: Boolean,
    val targetOrder: Int,
    val stopId: String,
    val source: DataSourceType
)

data class WatchTogetherUi(
    val lineCount: Int,
    val lines: List<WatchLineUi>,
    val isOnBoard: Boolean = false,
    val boardedTitle: String = "",
    val boardedDetail: String = ""
)

/**
 * 一起等里的一条线。
 * @param detail 主卡小字「还有 1 站 · 粤B·58921」
 */
data class WatchLineUi(
    val lineId: String,
    val lineName: String,
    val endStop: String,
    val arrival: ArrivalDisplay,
    val plate: String,
    val detail: String
)

/** 「上了哪辆？」弹层（§2.6 第 ④ 条） */
data class BoardChoiceUi(
    /** 哪次追踪会话的待选（打开弹层的导航 Key 用） */
    val sessionId: String = "",
    /** 弹层小字「两辆车都在 科技园站」 */
    val subtitle: String,
    val options: List<BoardOptionUi>
)

/** 「上了哪辆？」里的一辆车 */
data class BoardOptionUi(
    val busId: String,
    val lineName: String,
    val endStop: String,
    val plate: String
)

/** 页面发给 ViewModel / Route 的事件 */
sealed interface StopDetailEvent {
    /** 返回（选线模式里是退出选线；由 Route 处理导航） */
    data object Back : StopDetailEvent

    /** 点开线路页（由 Route 处理导航） */
    data class OpenLine(val row: StopLineRowUi) : StopDetailEvent

    data object PullRefresh : StopDetailEvent

    data class SetSortByArrival(val enabled: Boolean) : StopDetailEvent
    data object Retry : StopDetailEvent
    data class SelectPlatform(val index: Int) : StopDetailEvent
    data class ToggleFavorite(val rowKey: String) : StopDetailEvent

    data object ToggleStationFavorite : StopDetailEvent

    /** 「默认方向改成 X？」点了「改」 */
    data object AcceptDefaultPlatform : StopDetailEvent

    /** 「默认方向改成 X？」没点（提示消失或划掉），这次打开不再问 */
    data object DismissDefaultPlatformPrompt : StopDetailEvent

    /** 进选线模式（「选几条一起等」） */
    data object StartSelecting : StopDetailEvent

    /** 长按一条线：进选线模式，这条能选就顺手勾上 */
    data class StartSelectingWith(val rowKey: String) : StopDetailEvent

    /** 退出选线模式 */
    data object CancelSelecting : StopDetailEvent
    data class ToggleLine(val rowKey: String) : StopDetailEvent

    /** 选线模式「收藏」：把勾上的线存成只有 1 程的路线 */
    data object SaveSelectionAsRoute : StopDetailEvent

    /** 选线模式「一起等这 N 条」 */
    data object StartWatching : StopDetailEvent

    /** 进行中「再加一条」：带着正在等的线进选线模式 */
    data object AddLine : StopDetailEvent
    data object ConfirmBoarded : StopDetailEvent
    data object StopWatching : StopDetailEvent

    /** 「上了哪辆？」选了 [busId]；null =「还没上」 */
    data class ChooseBoardedBus(val busId: String?) : StopDetailEvent

    /** 关掉「上了哪辆？」弹层但不选（这次待选不再弹） */
    data object DismissBoardChoice : StopDetailEvent

    /** 乘车码：选了默认平台就直接打开，「每次询问」才弹选择 */
    data object OpenTransitCode : StopDetailEvent
    data object DismissTransitCodeSheet : StopDetailEvent
    data class PickTransitCode(val provider: TransitCodeProvider, val saveAsDefault: Boolean) : StopDetailEvent
}
