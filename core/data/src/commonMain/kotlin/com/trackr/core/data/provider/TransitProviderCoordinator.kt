package com.trackr.core.data.provider

import com.trackr.core.domain.math.RouteProjectionMath
import com.trackr.core.model.BusLineDetail
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusLineSummary
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.EngineMode
import com.trackr.core.model.LineTimetable
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.TransitCity
import com.trackr.core.model.TransitSearchResult
import com.trackr.core.model.isPureSubwayStation
import com.trackr.core.network.provider.ITransitProvider
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest

private val EngineMode.dataSource: DataSourceType get() = DataSourceType.CUSTOM

class TransitProviderCoordinator(
    private val providers: Map<DataSourceType, ITransitProvider>
) {
    fun providerFor(source: DataSourceType): ITransitProvider? =
        providers[source] ?: providers[DataSourceType.CUSTOM]?.takeIf { it.sourceType == source }

    // The provider owns configuration-aware caching; changing API or credentials must reread regions.
    @Suppress("UNUSED_PARAMETER")
    suspend fun getSupportedCities(forceRefresh: Boolean = false): List<TransitCity> =
        (providers[DataSourceType.CUSTOM] ?: providers.values.singleOrNull())
            ?.getSupportedCities().orEmpty().distinctBy { it.uniqueKey }

    suspend fun listAllLines(city: TransitCity, mode: EngineMode = EngineMode.CUSTOM): List<BusLineSummary> =
        providerFor(mode.dataSource)?.listAllLines(city).orEmpty()

    suspend fun getNearbyStops(
        city: TransitCity,
        wgsLat: Double,
        wgsLng: Double,
        limit: Int = 4,
        mode: EngineMode = EngineMode.CUSTOM
    ): List<NearbyStop> = providerFor(mode.dataSource)
        ?.takeIf { it.supportsNearbyStops() }
        ?.getNearbyStops(city, wgsLat, wgsLng, limit).orEmpty()

    suspend fun search(
        city: TransitCity,
        keyword: String,
        mode: EngineMode,
        userLat: Double? = null,
        userLng: Double? = null
    ): TransitSearchResult {
        val result = providerFor(mode.dataSource)?.search(city, keyword, userLat, userLng)
            ?: return TransitSearchResult(keyword)
        return result.copy(
            lines = result.lines.filterNot { it.isSubway || it.name.contains("地铁") }
                .sortedWith { a, b -> RouteProjectionMath.compareLineNames(a.name, b.name) },
            stops = result.stops.filterNot { it.isPureSubwayStation }
        )
    }

    suspend fun getStopDetail(
        city: TransitCity,
        request: StopDetailRequest,
        mode: EngineMode
    ): List<NearbyStop> = providerFor(mode.dataSource)?.getStopDetail(city, request).orEmpty()

    suspend fun getLineDetail(
        city: TransitCity,
        request: LineDetailRequest,
        mode: EngineMode = EngineMode.CUSTOM
    ): BusLineDetail {
        val provider = providerFor(request.source ?: mode.dataSource)
            ?: error("该线路的数据源未配置，请重新添加当前 API 的收藏")
        return provider.getLineDetail(city, request)
    }

    suspend fun getTimetable(
        city: TransitCity,
        line: BusLineDirection,
        atTimeHHMM: String? = null
    ): LineTimetable {
        val provider = providerFor(line.source)
            ?: error("该线路的数据源未配置，请重新添加当前 API 的收藏")
        return provider.getTimetable(city, line, atTimeHHMM)
    }
}
