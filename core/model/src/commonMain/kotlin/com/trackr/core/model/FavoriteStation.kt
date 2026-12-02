package com.trackr.core.model

import kotlinx.serialization.Serializable

@Serializable
data class FavoriteStation(
    val id: String,
    val cityId: String,
    val cityName: String = "",
    val stopName: String,
    val stopId: String,
    val physicalStId: String = "",
    val namesakeStId: String = "",
    val platformLabel: String = "",
    val wgsLat: Double = 0.0,
    val wgsLng: Double = 0.0,
    val source: DataSourceType = DataSourceType.CUSTOM,
    val adcode: String = "",
    val addedAtMillis: Long = defaultNowMillis()
) {
    companion object {

        fun idOf(cityId: String, source: DataSourceType, stopName: String, namesakeStId: String): String =
            "${cityId}_${source.name}_${namesakeStId.ifBlank { stopName.trim() }}"
    }
}
