package com.trackr.core.data.provider

import com.trackr.core.model.BusLineDetail
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusLineSummary
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.EngineMode
import com.trackr.core.model.LineTimetable
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.TransitCity
import com.trackr.core.model.TransitSearchResult
import com.trackr.core.network.provider.ITransitProvider
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransitProviderCoordinatorTest {
    private val city = TransitCity("region", "API 地区")

    @Test fun configuredApiRegionsAreReadAgainWithoutSavedCityCache() = runBlocking<Unit> {
        val api = FakeTestTransitProvider(DataSourceType.CUSTOM)
        val coordinator = TransitProviderCoordinator(mapOf(DataSourceType.CUSTOM to api))
        api.supportedCitiesResult = listOf(TransitCity("first", "API 地区甲"))
        assertEquals("first", coordinator.getSupportedCities().single().cityId)
        api.supportedCitiesResult = listOf(TransitCity("second", "API 地区乙"))
        assertEquals("second", coordinator.getSupportedCities().single().cityId)
        assertEquals(2, api.supportedCitiesCallCount)
    }

    @Test fun apiRegionFailureIsVisibleWithoutFallback() = runBlocking<Unit> {
        val api = object : ITransitProvider by FakeTestTransitProvider(DataSourceType.CUSTOM) {
            override suspend fun getSupportedCities(): List<TransitCity> = error("API unavailable")
        }
        val coordinator = TransitProviderCoordinator(mapOf(DataSourceType.CUSTOM to api))
        assertEquals("API unavailable", assertFailsWith<IllegalStateException> {
            coordinator.getSupportedCities()
        }.message)
    }

    @Test fun absentProviderHasNoRegionsOrSearchResults() = runBlocking<Unit> {
        val coordinator = TransitProviderCoordinator(emptyMap())
        assertTrue(coordinator.getSupportedCities().isEmpty())
        assertTrue(coordinator.listAllLines(city).isEmpty())
        assertTrue(coordinator.search(city, "1", EngineMode.CUSTOM).lines.isEmpty())
        assertFailsWith<IllegalStateException> { coordinator.getLineDetail(city, LineDetailRequest("1")) }
    }

    @Test fun searchSortsBusLinesAndFiltersSubways() = runBlocking<Unit> {
        val api = FakeTestTransitProvider(DataSourceType.CUSTOM)
        api.searchResult = TransitSearchResult("1", lines = listOf(
            summary("10路"), summary("地铁1号线"), summary("2路"), summary("1路")
        ))
        val coordinator = TransitProviderCoordinator(mapOf(DataSourceType.CUSTOM to api))
        assertEquals(listOf("1路", "2路", "10路"), coordinator.search(city, "1", EngineMode.CUSTOM).lines.map { it.name })
        assertEquals(1, api.searchCallCount)
    }

    @Test fun emptySearchDoesNotTryAnotherProvider() = runBlocking<Unit> {
        val api = FakeTestTransitProvider(DataSourceType.CUSTOM)
        val unused = FakeTestTransitProvider(DataSourceType.CITYBUS)
        val coordinator = TransitProviderCoordinator(mapOf(DataSourceType.CUSTOM to api, DataSourceType.CITYBUS to unused))
        assertTrue(coordinator.search(city, "missing", EngineMode.CUSTOM).lines.isEmpty())
        assertEquals(1, api.searchCallCount)
        assertEquals(0, unused.searchCallCount)
    }

    @Test fun searchErrorsAndCancellationArePropagated() = runBlocking<Unit> {
        val api = FakeTestTransitProvider(DataSourceType.CUSTOM)
        val coordinator = TransitProviderCoordinator(mapOf(DataSourceType.CUSTOM to api))
        api.searchFailure = IllegalStateException("offline")
        assertFailsWith<IllegalStateException> { coordinator.search(city, "1", EngineMode.CUSTOM) }
        api.searchFailure = CancellationException("cancelled")
        assertFailsWith<CancellationException> { coordinator.search(city, "1", EngineMode.CUSTOM) }
    }

    @Test fun configuredOfficialSourceReceivesDetailsAndTimetables() = runBlocking<Unit> {
        val api = FakeTestTransitProvider(DataSourceType.KMB)
        val coordinator = TransitProviderCoordinator(mapOf(DataSourceType.CUSTOM to api))
        coordinator.getLineDetail(city, LineDetailRequest("kmb|1", source = DataSourceType.KMB))
        coordinator.getTimetable(city, BusLineDirection(lineId = "kmb|1", name = "1", startStop = "A", endStop = "B", source = DataSourceType.KMB))
        assertEquals(1, api.lineDetailCallCount)
        assertEquals(1, api.timetableCallCount)
    }

    @Test fun staleSourceIsRejectedWithoutCallingConfiguredApi() = runBlocking<Unit> {
        val api = FakeTestTransitProvider(DataSourceType.KMB)
        val coordinator = TransitProviderCoordinator(mapOf(DataSourceType.CUSTOM to api))
        assertNull(coordinator.providerFor(DataSourceType.CITYBUS))
        assertFailsWith<IllegalStateException> {
            coordinator.getLineDetail(city, LineDetailRequest("previous", source = DataSourceType.CITYBUS))
        }
        assertFailsWith<IllegalStateException> {
            coordinator.getTimetable(city, BusLineDirection(lineId = "previous", name = "1", startStop = "A", endStop = "B", source = DataSourceType.CITYBUS))
        }
        assertEquals(0, api.lineDetailCallCount)
        assertEquals(0, api.timetableCallCount)
    }

    @Test fun lineCatalogFailureIsVisible() = runBlocking<Unit> {
        val api = object : ITransitProvider by FakeTestTransitProvider(DataSourceType.CUSTOM) {
            override suspend fun listAllLines(city: TransitCity): List<BusLineSummary> = error("catalog unavailable")
        }
        val coordinator = TransitProviderCoordinator(mapOf(DataSourceType.CUSTOM to api))
        assertFailsWith<IllegalStateException> { coordinator.listAllLines(city) }
    }

    private fun summary(name: String) = BusLineSummary(
        name = name, lineNo = name,
        directions = listOf(BusLineDirection(lineId = name, name = name, startStop = "A", endStop = "B", source = DataSourceType.CUSTOM)),
        source = DataSourceType.CUSTOM
    )
}

class FakeTestTransitProvider(
    override val sourceType: DataSourceType,
    private val supportsRadar: Boolean = false,
    private val lineSupportPredicate: (String) -> Boolean = { true },
    private val stopSupportPredicate: (StopDetailRequest) -> Boolean = { true }
) : ITransitProvider {

    var searchCallCount = 0
    var stopDetailCallCount = 0
    var lineDetailCallCount = 0
    var timetableCallCount = 0
    var supportedCitiesCallCount = 0
    var nearbyStopsCallCount = 0

    var supportedCitiesResult: List<TransitCity> = emptyList()
    var searchResult: TransitSearchResult = TransitSearchResult("")
    var searchFailure: Throwable? = null
    var nearbyStopsResult: List<NearbyStop> = emptyList()
    var stopDetailResult: List<NearbyStop> = emptyList()
    var lineDetailResult: BusLineDetail = BusLineDetail(
        line = BusLineDirection(lineId = "dummy", name = "dummy", startStop = "A", endStop = "B"),
        stops = emptyList(),
        buses = emptyList()
    )
    var timetableResult: LineTimetable = LineTimetable(lineId = "dummy", lineName = "dummy")
    var listAllLinesResult: List<BusLineSummary>? = null
    var listAllLinesCallCount = 0

    override suspend fun listAllLines(city: TransitCity): List<BusLineSummary>? {
        listAllLinesCallCount++
        return listAllLinesResult
    }

    override fun supportsLine(lineId: String): Boolean = lineSupportPredicate(lineId)

    override fun supportsStop(request: StopDetailRequest): Boolean = stopSupportPredicate(request)

    override fun supportsNearbyStops(): Boolean = supportsRadar

    override suspend fun getSupportedCities(): List<TransitCity> {
        supportedCitiesCallCount++
        return supportedCitiesResult
    }

    override suspend fun search(
        city: TransitCity,
        keyword: String,
        userLat: Double?,
        userLng: Double?
    ): TransitSearchResult {
        searchCallCount++
        searchFailure?.let { throw it }
        return searchResult
    }

    override suspend fun getNearbyStops(
        city: TransitCity,
        wgsLat: Double,
        wgsLng: Double,
        limit: Int
    ): List<NearbyStop> {
        nearbyStopsCallCount++
        return nearbyStopsResult
    }

    override suspend fun getStopDetail(
        city: TransitCity,
        request: StopDetailRequest
    ): List<NearbyStop> {
        stopDetailCallCount++
        return stopDetailResult
    }

    override suspend fun getLineDetail(
        city: TransitCity,
        request: LineDetailRequest
    ): BusLineDetail {
        lineDetailCallCount++
        return lineDetailResult
    }

    override suspend fun getTimetable(
        city: TransitCity,
        line: BusLineDirection,
        atTimeHHMM: String?
    ): LineTimetable {
        timetableCallCount++
        return timetableResult
    }
}
