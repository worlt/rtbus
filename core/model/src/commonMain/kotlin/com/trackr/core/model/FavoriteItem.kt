package com.trackr.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class FavoriteItemType { STOP, ROUTE, STATION }

@Serializable
data class FavoriteItemRecord(
    val type: FavoriteItemType,
    val refId: String,
    val groupId: String? = null,
    val sortOrder: Int = 0
) {
    val key: String get() = FavoriteItem.keyOf(type, refId)
}

/**
 * 合一列表里的一条收藏。[key] 在两种类型之间也不重复，可以直接当 Lazy 列表的 key（§4.3）。
 */
sealed interface FavoriteItem {
    val key: String
    val groupId: String?
    val sortOrder: Int

    data class Stop(
        val stop: FavoriteStationLine,
        override val groupId: String?,
        override val sortOrder: Int
    ) : FavoriteItem {
        override val key: String get() = stopKey(stop.id)
    }

    data class Route(
        val route: TransitGroup,
        override val groupId: String?,
        override val sortOrder: Int
    ) : FavoriteItem {
        override val key: String get() = routeKey(route.id)
    }

    data class Station(
        val station: FavoriteStation,
        override val groupId: String?,
        override val sortOrder: Int
    ) : FavoriteItem {
        override val key: String get() = stationKey(station.id)
    }

    companion object {
        const val STOP_KEY_PREFIX = "stop_"
        const val ROUTE_KEY_PREFIX = "route_"
        const val STATION_KEY_PREFIX = "station_"

        fun stopKey(stopId: String): String = STOP_KEY_PREFIX + stopId
        fun routeKey(routeId: String): String = ROUTE_KEY_PREFIX + routeId
        fun stationKey(stationId: String): String = STATION_KEY_PREFIX + stationId

        fun keyOf(type: FavoriteItemType, refId: String): String = when (type) {
            FavoriteItemType.STOP -> stopKey(refId)
            FavoriteItemType.ROUTE -> routeKey(refId)
            FavoriteItemType.STATION -> stationKey(refId)
        }
    }
}
