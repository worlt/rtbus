package com.trackr.core.network.provider.hk

import com.trackr.core.model.BusLineDetail
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusLineSummary
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.LineTimetable
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.TransitCity
import com.trackr.core.model.TransitSearchResult
import com.trackr.core.network.provider.ITransitProvider
import com.trackr.core.network.provider.custom.CustomTransitProvider
import com.trackr.core.network.provider.custom.DataSourceNotConfiguredException
import com.trackr.core.network.provider.taipei.TaipeiTransitProvider
import kotlinx.io.IOException
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest
import io.ktor.client.HttpClient

/** Routes requests to a built-in public API adapter or a user-hosted RTBus-compatible service. */
class ConfiguredTransitProvider(
    httpClient: HttpClient,
    private val configProvider: () -> CustomSourceConfig
) : ITransitProvider {
    private val kmb = KmbTransitProvider(httpClient, configProvider)
    private val citybus = CitybusTransitProvider(httpClient, configProvider)
    private val nlb = NlbTransitProvider(httpClient, configProvider)
    private val gmb = GmbTransitProvider(httpClient, configProvider)
    private val mtr = MtrTransitProvider(httpClient, configProvider)
    private val taipei = TaipeiTransitProvider(httpClient, configProvider)
    private val compatible = CustomTransitProvider(httpClient, configProvider)

    private val active: ITransitProvider
        get() = providerFor(configProvider().provider)

    override val sourceType: DataSourceType
        get() = active.sourceType

    override fun supportsLine(lineId: String): Boolean = active.supportsLine(lineId)
    override fun supportsStop(request: StopDetailRequest): Boolean = active.supportsStop(request)
    override fun supportsNearbyStops(): Boolean = active.supportsNearbyStops()
    override fun stopDetailIncludesBuses(): Boolean = active.stopDetailIncludesBuses()

    override suspend fun listAllLines(city: TransitCity): List<BusLineSummary>? = active.listAllLines(city)
    override suspend fun getSupportedCities(): List<TransitCity> = active.getSupportedCities()
    override suspend fun search(
        city: TransitCity,
        keyword: String,
        userLat: Double?,
        userLng: Double?
    ): TransitSearchResult = active.search(city, keyword, userLat, userLng)

    override suspend fun getNearbyStops(city: TransitCity, wgsLat: Double, wgsLng: Double, limit: Int): List<NearbyStop> =
        active.takeIf { it.supportsNearbyStops() }?.getNearbyStops(city, wgsLat, wgsLng, limit).orEmpty()

    override suspend fun getStopDetail(city: TransitCity, request: StopDetailRequest): List<NearbyStop> =
        active.getStopDetail(city, request)

    override suspend fun getLineDetail(city: TransitCity, request: LineDetailRequest): BusLineDetail =
        currentProvider(request.source).getLineDetail(city, request)

    override suspend fun getTimetable(city: TransitCity, line: BusLineDirection, atTimeHHMM: String?): LineTimetable =
        currentProvider(line.source).getTimetable(city, line, atTimeHHMM)

    private fun currentProvider(source: DataSourceType?): ITransitProvider {
        val config = configProvider()
        if (!config.isConfigured) throw DataSourceNotConfiguredException()
        val provider = providerFor(config.provider)
        if (source != null && source != provider.sourceType) {
            throw IOException("该线路不属于当前 API，请重新添加当前数据源的收藏")
        }
        return provider
    }

    private fun providerFor(provider: TransitApiProvider): ITransitProvider = when (provider) {
        TransitApiProvider.NONE -> compatible
        TransitApiProvider.KMB_LWB -> kmb
        TransitApiProvider.CITYBUS -> citybus
        TransitApiProvider.NLB -> nlb
        TransitApiProvider.GMB -> gmb
        TransitApiProvider.MTR_BUS -> mtr
        TransitApiProvider.TAIPEI_BUS -> taipei
        TransitApiProvider.RTBUS_COMPAT -> compatible
    }

}
