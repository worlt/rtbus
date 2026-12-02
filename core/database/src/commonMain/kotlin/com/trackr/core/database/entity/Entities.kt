package com.trackr.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "favorite_line")
data class FavoriteLineEntity(
    @PrimaryKey val id: String,
    val position: Int,
    val cityId: String,
    val cityName: String,
    val lineId: String,
    val lineName: String,
    val lineNo: String,
    val direction: Int,
    val startStop: String,
    val endStop: String,
    val targetStopId: String,
    val targetStopName: String,
    val targetOrder: Int,
    val totalStops: Int,
    val wgsLat: Double,
    val wgsLng: Double,
    val source: String,
    val adcode: String,
    val addedAtMillis: Long
)

@Entity(tableName = "favorite_station")
data class FavoriteStationEntity(
    @PrimaryKey val id: String,
    val position: Int,
    val cityId: String,
    val cityName: String,
    val stopName: String,
    val stopId: String,
    val physicalStId: String,
    val namesakeStId: String,
    val platformLabel: String,
    val wgsLat: Double,
    val wgsLng: Double,
    val source: String,
    val adcode: String,
    val addedAtMillis: Long
)

@Entity(
    tableName = "favorite_item",
    indices = [Index("groupId"), Index("sortOrder")]
)
data class FavoriteItemEntity(
    @PrimaryKey val id: String,
    val type: String,
    val refId: String,
    val groupId: String?,
    val sortOrder: Int
)

@Entity(tableName = "favorite_group")
data class FavoriteGroupEntity(
    @PrimaryKey val id: String,
    val position: Int,
    val name: String,
    val sortOrder: Int,
    val isDefault: Boolean,
    val color: String? = null
)

@Entity(tableName = "route")
data class RouteEntity(
    @PrimaryKey val id: String,
    val position: Int,
    val name: String,
    val category: String,
    val isTemporary: Boolean,
    val sortOrder: Int,
    val customGroupId: String?,
    val createdAt: Long,
    val updatedAt: Long
)

/** 路线的一程，对应 TransitLeg（不含候选线）。轨迹点数组存 JSON 文本，只整体读写 */
@Entity(
    tableName = "route_leg",
    primaryKeys = ["routeId", "position"],
    foreignKeys = [
        ForeignKey(
            entity = RouteEntity::class,
            parentColumns = ["id"],
            childColumns = ["routeId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class RouteLegEntity(
    val routeId: String,
    val position: Int,
    val legIndex: Int,
    val fromStopName: String,
    val fromStopId: String,
    val toStopName: String,
    val toStopId: String,
    val fromStopLat: Double,
    val fromStopLng: Double,
    val toStopLat: Double,
    val toStopLng: Double,
    val walkingDistanceMeters: Int,
    val ridePathJson: String,
    val walkPathBeforeJson: String
)

/** 一程里的候选线，对应 CandidateLine。position = 0 的是主线路 */
@Entity(
    tableName = "route_candidate_line",
    primaryKeys = ["routeId", "legPosition", "position"],
    foreignKeys = [
        ForeignKey(
            entity = RouteLegEntity::class,
            parentColumns = ["routeId", "position"],
            childColumns = ["routeId", "legPosition"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class CandidateLineEntity(
    val routeId: String,
    val legPosition: Int,
    val position: Int,
    val cityId: String,
    val cityName: String,
    val lineId: String,
    val lineName: String,
    val source: String,
    val direction: Int,
    val fromStopOrder: Int,
    val toStopOrder: Int,
    val startStopName: String,
    val endStopName: String,
    val adcode: String?
)

/**
 * 定时提醒，对应 ScheduledReminder。
 *
 * `daysOfWeek` 存成逗号分隔（"1,2,3,4,5"；空串 = 仅一次）。
 * `lastScheduledTriggerAt`：上次给系统闹钟排的触发时刻（提醒调度记录），
 * 和提醒同生同死；开机时判断「已错过的一次性提醒」要读它。
 */
@Entity(tableName = "reminder")
data class ReminderEntity(
    @PrimaryKey val id: String,
    val position: Int,
    val enabled: Boolean,
    val hour: Int,
    val minute: Int,
    val daysOfWeek: String,
    val cityId: String,
    val cityName: String,
    val lineId: String,
    val lineName: String,
    val direction: Int,
    val endStopName: String,
    val targetStopId: String,
    val targetStopName: String,
    val targetOrder: Int,
    val totalStops: Int,
    val dataSourceType: String,
    val adcode: String?,
    val autoStartLiveTracking: Boolean,
    val lastScheduledTriggerAt: Long?
)

/** 搜索历史，position = 0 是最近一次 */
@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey val query: String,
    val position: Int
)

/**
 * 线路站表缓存（只用来先显示，从不挡住网络请求，§2.4）。
 * `cacheKey` 由调用方拼（数据源 + 城市 + 线路 + 方向），`stopsJson` 是站表的 JSON。空站表不写。
 */
@Entity(tableName = "line_stops_cache", indices = [Index("fetchedAt")])
data class LineStopsCacheEntity(
    @PrimaryKey val cacheKey: String,
    val stopsJson: String,
    val fetchedAt: Long
)

@Entity(tableName = "store_meta")
data class StoreMetaEntity(
    @PrimaryKey val key: String,
    val value: String
)

/** `store_meta` 里用到的键 */
object StoreMetaKeys {
    /**
     * 收藏分组建过没有。有这一行（值为 "1"）时，`favorite_group` 表空表示用户把分组都删了，不再补两个默认分组；
     * 没有这一行才是从没建过（见 `DefaultFavoritesRepository.create`）。
     */
    const val FAVORITE_GROUPS_INITIALIZED = "favorite_groups_initialized"
}
