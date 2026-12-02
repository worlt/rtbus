package com.trackr.core.network.provider.hk

import com.trackr.core.model.BusLineDetail
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusStop
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.LineOperatingState
import com.trackr.core.model.LiveBus
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.NearbyStopLineStatus
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.TransitCity
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest
import io.ktor.client.HttpClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal abstract class RouteEtaProvider(
    httpClient: HttpClient,
    configProvider: () -> CustomSourceConfig,
    apiProvider: TransitApiProvider,
    private val prefix: String
) : HongKongApiProvider(httpClient, configProvider, apiProvider) {
    override fun ownsId(id: String) = id.startsWith(prefix)
    override fun supportsNearbyStops() = false
    // The arrivals in stop detail are complete for this query; a second line poll cannot add vehicle data.
    override fun stopDetailIncludesBuses() = true
    override suspend fun getNearbyStops(city: TransitCity, wgsLat: Double, wgsLng: Double, limit: Int) = emptyList<NearbyStop>()

    protected fun StopDetailRequest.sourceStopId(): String? =
        listOfNotNull(stopId, physicalStId, namesakeStId).firstOrNull(::ownsId)

    protected fun List<BusStop>.targetFor(request: LineDetailRequest): BusStop? {
        val byOrder = firstOrNull { it.order == request.targetOrder }
        return byOrder?.takeIf { request.stationId == null || it.stopId == request.stationId }
            ?: firstOrNull { it.stopId == request.stationId } ?: byOrder ?: firstOrNull()
    }

    protected fun predictions(line: BusLineDirection, order: Int, timestamps: List<String>): List<LiveBus> {
        val now = Clock.System.now()
        return timestamps.mapIndexedNotNull { index, timestamp ->
            val instant = try {
                Instant.parse(timestamp)
            } catch (_: IllegalArgumentException) {
                return@mapIndexedNotNull null
            }
            val seconds = (instant - now).inWholeSeconds
            // Providers may still list a due arrival at the current minute boundary.
            if (seconds < -30L) return@mapIndexedNotNull null
            LiveBus(
                busId = "eta:${line.lineId}:$order:$timestamp:$index",
                plateOrFleetNo = "",
                order = order,
                segmentProgress = 0f,
                capacityLevel = -1,
                etaSeconds = seconds.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt(),
                expectedArrivalTimeText = timestamp.substringAfter('T').take(5),
                isEtaPrediction = true
            )
        }.sortedBy { it.etaSeconds }
    }

    protected fun etaDetail(
        line: BusLineDirection,
        reverse: BusLineDirection?,
        stops: List<BusStop>,
        target: BusStop?,
        buses: List<LiveBus>
    ) = BusLineDetail(
        line = line, reverseDirection = reverse, stops = stops, buses = buses,
        operatingState = if (buses.isEmpty()) LineOperatingState.NO_PREDICTION else LineOperatingState.RUNNING,
        statusDescription = if (buses.isEmpty()) "暂无到站预测" else ETA_ONLY_DESCRIPTION,
        targetOrder = target?.order ?: 0
    )

    protected fun stopStatus(line: BusLineDirection, stop: BusStop, buses: List<LiveBus>, enabled: Boolean = true) =
        NearbyStopLineStatus(
            line = line, targetOrder = stop.order, targetStopId = stop.stopId, targetStopName = stop.name,
            statusText = when {
                !enabled -> "该站未提供到站预测"
                buses.isEmpty() -> "暂无到站预测"
                else -> "预计到站"
            },
            preArrivalTime = buses.firstOrNull()?.expectedArrivalTimeText,
            approachingBuses = buses
        )
}

/** Coalesces concurrent loads; snapshots are bounded, expire by age, and are scoped to the API root. */
internal class DirectoryCache<K, V>(private val maxEntries: Int = 128, private val ttl: Duration = 30.minutes) {
    private data class Entry<V>(val value: V, val savedAt: TimeMark)
    private val lock = Mutex()
    private val entries = mutableMapOf<Pair<String, K>, Entry<V>>()

    suspend fun get(config: CustomSourceConfig, key: K, load: suspend () -> V): V = lock.withLock {
        val cacheKey = config.normalizedBaseUrl to key
        entries[cacheKey]?.takeIf { it.savedAt.elapsedNow() < ttl }?.let { return@withLock it.value }
        val result = load()
        entries.remove(cacheKey)
        if (entries.size >= maxEntries) entries.remove(entries.keys.first())
        entries[cacheKey] = Entry(result, TimeSource.Monotonic.markNow())
        result
    }
}
