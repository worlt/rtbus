package com.trackr.core.navigation

import androidx.navigation3.runtime.NavKey
import com.trackr.core.model.DataSourceType
import kotlinx.serialization.Serializable

@Serializable
sealed interface ScreenKey : NavKey {
    @Serializable
    data object Home : ScreenKey

    @Serializable
    data object RoutePlan : ScreenKey

    @Serializable
    data object FavoritesGroup : ScreenKey

    @Serializable
    data object Search : ScreenKey

    @Serializable
    data class LineDetail(
        val cityId: String,
        val lineId: String,
        val targetOrder: Int = 0,
        val stopId: String = "",
        val source: DataSourceType = DataSourceType.CUSTOM,
        val lineName: String = "",
        /**
         * 上车站名（路线规划 / 路线详情点线路进来才有）。高德方案没对齐到实时源时 [lineId] / [targetOrder]
         * 都靠不住（站序是占位的 1），线路页按站名找候车站，这个方向没有就换反向找。
         */
        val boardStopName: String = "",
        /** 下车站名：和 [boardStopName] 一起判方向（上车站要在下车站前面） */
        val alightStopName: String = "",
        /** 从首页追踪卡进入时精确定位任务；普通线路入口留空。 */
        val trackingSessionId: String? = null
    ) : ScreenKey

    @Serializable
    data class StopDetail(
        val cityId: String,
        val stopId: String,
        val stopName: String = "",
        val physicalStId: String = "",
        val namesakeStId: String = "",
        val lat: Double = 0.0,
        val lng: Double = 0.0
    ) : ScreenKey

    @Serializable
    data object More : ScreenKey

    @Serializable
    data object About : ScreenKey

    @Serializable
    data object ThemeSettings : ScreenKey

    @Serializable
    data class ReminderEdit(val reminderId: String) : ScreenKey

    @Serializable
    data class RouteDetail(val groupId: String) : ScreenKey

    @Serializable
    data object FavoritesEdit : ScreenKey

    /**
     * 「上了哪辆？」弹层（§2.6 第 ④ 条、§3.7）：叠在当前栈顶，用 `BottomSheetSceneStrategy` 显示。
     * 通知点开（`trackr://tracking/board?session=`）或站点页遇到待选时打开；会话换了、待选没了就自己关掉。
     */
    @Serializable
    data class ChooseBoardedBus(val sessionId: String) : ScreenKey, OverlayKey
}

/** 叠在页面上的弹层 Key：在栈里，但不算「离开了页签根页」（底栏照常显示）。 */
interface OverlayKey
