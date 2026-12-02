package com.trackr.core.network.provider

import com.trackr.core.model.BusLineDetail
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusLineSummary
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.LineTimetable
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.TransitCity
import com.trackr.core.model.TransitSearchResult
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest

/**
 * 实时公交统一数据源 Provider 标准契约
 */
interface ITransitProvider {
    val sourceType: DataSourceType

    fun supportsLine(lineId: String): Boolean
    fun supportsStop(request: StopDetailRequest): Boolean
    fun supportsNearbyStops(): Boolean

    /**
     * 站点接口是否已带回候车判断所需的到站数据和站序。
     *
     * 若还需另查线路才能获得到站数据，返回 false。
     */
    fun stopDetailIncludesBuses(): Boolean = true

    /**
     * 这个城市的全部线路（首页直接列出来用）。
     * 返回 null 表示该数据源不支持「列全部」，调用方应退回搜索。
     */
    suspend fun listAllLines(city: TransitCity): List<BusLineSummary>? = null

    suspend fun getSupportedCities(): List<TransitCity>
    suspend fun search(
        city: TransitCity,
        keyword: String,
        userLat: Double? = null,
        userLng: Double? = null
    ): TransitSearchResult
    suspend fun getNearbyStops(
        city: TransitCity,
        wgsLat: Double,
        wgsLng: Double,
        limit: Int = 4
    ): List<NearbyStop>
    suspend fun getStopDetail(
        city: TransitCity,
        request: StopDetailRequest
    ): List<NearbyStop>
    suspend fun getLineDetail(
        city: TransitCity,
        request: LineDetailRequest
    ): BusLineDetail
    suspend fun getTimetable(
        city: TransitCity,
        line: BusLineDirection,
        atTimeHHMM: String? = null
    ): LineTimetable
}
