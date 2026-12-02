package com.trackr.core.network.provider.hk

import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.TransitCity
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest
import com.trackr.core.network.testing.MockReply
import com.trackr.core.network.testing.MockRequest
import com.trackr.core.network.testing.mockHttpClient
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import com.trackr.core.network.provider.custom.DataSourceNotConfiguredException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HongKongTransitProvidersTest {
    private val city = TransitCity(cityId = "HK", cityName = "香港", province = "香港")

    @Test
    fun noneBlocksEvenSavedOfficialLineIdsWithoutSendingRequests() = runTest {
        val requests = mutableListOf<MockRequest>()
        val provider = ConfiguredTransitProvider(mockHttpClient { request ->
            requests += request
            error("A saved favorite must not bypass first-launch configuration")
        }) { CustomSourceConfig() }
        for ((id, source) in listOf("kmb|1|I|1" to DataSourceType.KMB, "ctb|1|O" to DataSourceType.CITYBUS)) {
            assertFailsWith<DataSourceNotConfiguredException> {
                provider.getLineDetail(city, LineDetailRequest(lineId = id, source = source))
            }
        }
        assertTrue(requests.isEmpty())
    }

    @Test
    fun changingApiDoesNotQuerySavedLinesThroughAnotherAdapter() = runTest {
        val requests = mutableListOf<MockRequest>()
        var config = CustomSourceConfig(provider = TransitApiProvider.KMB_LWB)
        val provider = ConfiguredTransitProvider(mockHttpClient { request ->
            requests += request
            error("A stale favorite must not select an unconfigured API")
        }) { config }
        config = CustomSourceConfig(provider = TransitApiProvider.CITYBUS)
        assertFailsWith<kotlinx.io.IOException> {
            provider.getLineDetail(city, LineDetailRequest("kmb|1|O|1", source = DataSourceType.KMB))
        }
        config = CustomSourceConfig(baseUrl = "https://custom.example.test", provider = TransitApiProvider.RTBUS_COMPAT)
        assertFailsWith<kotlinx.io.IOException> {
            provider.getLineDetail(city, LineDetailRequest("ctb|1|O", source = DataSourceType.CITYBUS))
        }
        assertTrue(requests.isEmpty())
    }

    @Test
    fun officialAdapterCannotInventDefaultAddressForAnotherConfiguredSource() = runTest {
        val requests = mutableListOf<MockRequest>()
        val provider = KmbTransitProvider(mockHttpClient { request ->
            requests += request
            error("Only the configured source may be queried")
        }) { CustomSourceConfig(provider = TransitApiProvider.CITYBUS) }
        assertFailsWith<kotlinx.io.IOException> { provider.listAllLines(city) }
        assertTrue(requests.isEmpty())
    }

    @Test
    fun changingOnlyTokenInvalidatesOfficialRouteCache() = runTest {
        var config = CustomSourceConfig(provider = TransitApiProvider.KMB_LWB)
        val requests = mutableListOf<MockRequest>()
        val provider = KmbTransitProvider(mockHttpClient { request ->
            requests += request
            val route = if (request.header("Authorization") == null) "1" else "2"
            MockReply("""{"data":[{"route":"$route","bound":"O","service_type":"1"}]}""")
        }) { config }
        assertEquals("1", provider.listAllLines(city).single().lineNo)
        assertEquals("1", provider.listAllLines(city).single().lineNo)
        config = config.copy(token = "test-key")
        assertEquals("2", provider.listAllLines(city).single().lineNo)
        assertEquals(2, requests.size)
        assertEquals("Bearer test-key", requests.last().header("Authorization"))
    }

    @Test
    fun kmbRoutesStopsAndLiveEtaUsePublicApiWithoutKey() = runTest {
        val requests = mutableListOf<MockRequest>()
        val provider = KmbTransitProvider(mockHttpClient { request ->
            requests += request
            when {
                request.encodedPath.endsWith("/route/") -> MockReply(
                    """{"data":[{"route":"1","bound":"O","service_type":"1","orig_sc":"竹园邨","dest_sc":"尖沙咀码头"},{"route":"1","bound":"I","service_type":"1","orig_sc":"尖沙咀码头","dest_sc":"竹园邨"}]}"""
                )
                request.encodedPath.endsWith("/stop") -> MockReply(
                    """{"data":[{"stop":"S1","name_sc":"竹园邨总站","name_tc":"竹園邨總站","lat":"22.345415","long":"114.192640"}]}"""
                )
                request.encodedPath.endsWith("/route-stop/1/outbound/1") -> MockReply(
                    """{"data":[{"route":"1","bound":"O","service_type":"1","seq":"1","stop":"S1"}]}"""
                )
                request.encodedPath.endsWith("/stop-eta/S1") -> MockReply(
                    """{"data":[{"co":"KMB","route":"1","dir":"O","service_type":1,"seq":1,"eta_seq":1,"eta":"2026-12-02T15:00:00+08:00","dest_sc":"尖沙咀码头"}]}"""
                )
                else -> MockReply("{}", 404)
            }
        }) { CustomSourceConfig(provider = TransitApiProvider.KMB_LWB) }

        val found = provider.search(city, "1")
        assertEquals(DataSourceType.KMB, found.lines.single().source)
        assertEquals(2, found.lines.single().directions.size)
        assertEquals("kmb|1|O|1", found.lines.single().directions.first().lineId)
        val foundStop = provider.search(city, "总站").stops.single()
        assertTrue(foundStop.stopId.startsWith("kmb|"))

        val stop = provider.getStopDetail(city, StopDetailRequest(stopId = "kmb|S1")).single()
        assertEquals("竹园邨总站", stop.name)
        assertEquals(1, stop.lines.size)
        assertEquals("1", stop.lines.single().line.lineNo)
        assertTrue(stop.lines.single().approachingBuses.single().etaSeconds > 0)
        assertEquals(0.0, stop.lines.single().approachingBuses.single().wgsLat)

        val line = provider.getLineDetail(city, LineDetailRequest(lineId = "kmb|1|O|1", source = DataSourceType.KMB))
        assertEquals(listOf("竹园邨总站"), line.stops.map { it.name })
        assertTrue(requests.any { it.encodedPath.endsWith("/route-stop/1/outbound/1") })
        assertTrue(requests.all { it.header("Authorization") == null })
    }

    @Test
    fun kmbInboundEtaUsesDirInsteadOfDefaultingToOutbound() = runTest {
        val requests = mutableListOf<MockRequest>()
        val provider = KmbTransitProvider(mockHttpClient { request ->
            requests += request
            when {
                request.encodedPath.endsWith("/route/") -> MockReply(
                    """{"data":[{"route":"1","bound":"I","service_type":"1","orig_sc":"总站甲","dest_sc":"总站乙"}]}"""
                )
                request.encodedPath.endsWith("/stop") -> MockReply(
                    """{"data":[{"stop":"S2","name_sc":"总站甲","lat":"22.3","long":"114.1"}]}"""
                )
                request.encodedPath.endsWith("/route-stop/1/inbound/1") -> MockReply(
                    """{"data":[{"route":"1","bound":"I","service_type":"1","seq":"1","stop":"S2"}]}"""
                )
                request.encodedPath.endsWith("/stop-eta/S2") -> MockReply(
                    """{"data":[{"route":"1","dir":"I","service_type":1,"seq":1,"eta_seq":1,"eta":"2026-12-02T23:59:00+08:00"}]}"""
                )
                else -> MockReply("{}", 404)
            }
        }) { CustomSourceConfig(provider = TransitApiProvider.KMB_LWB) }
        val status = provider.getStopDetail(city, StopDetailRequest(stopId = "kmb|S2")).single().lines.single()
        assertEquals("kmb|1|I|1", status.line.lineId)
        assertEquals(1, status.line.direction)
        assertEquals(1, status.approachingBuses.size)
        val detail = provider.getLineDetail(city, LineDetailRequest(lineId = status.line.lineId, source = DataSourceType.KMB))
        assertEquals(1, detail.buses.size)
        assertEquals(1, detail.line.direction)
        assertTrue(requests.any { it.encodedPath.endsWith("/route-stop/1/inbound/1") })
    }

    @Test
    fun citybusLineDetailReadsRouteStopsAndEstimatedArrivalsWithoutKey() = runTest {
        val requests = mutableListOf<MockRequest>()
        val provider = CitybusTransitProvider(mockHttpClient { request ->
            requests += request
            when {
                request.encodedPath.endsWith("/route/ctb") -> MockReply(
                    """{"data":[{"co":"CTB","route":"1","orig_sc":"中环（港澳码头）","dest_sc":"跑马地（上）"}]}"""
                )
                request.encodedPath.endsWith("/route-stop/CTB/1/outbound") -> MockReply(
                    """{"data":[{"co":"CTB","route":"1","dir":"O","seq":1,"stop":"P1"},{"co":"CTB","route":"1","dir":"O","seq":2,"stop":"P2"}]}"""
                )
                request.encodedPath.endsWith("/stop/P1") -> MockReply(
                    """{"data":{"stop":"P1","name_sc":"中环站","lat":"22.28","long":"114.15"}}"""
                )
                request.encodedPath.endsWith("/stop/P2") -> MockReply(
                    """{"data":{"stop":"P2","name_sc":"跑马地站","lat":"22.27","long":"114.18"}}"""
                )
                request.encodedPath.endsWith("/eta/ctb/P1/1") -> MockReply(
                    """{"data":[{"co":"CTB","route":"1","dir":"O","seq":1,"stop":"P1","eta":"2026-12-02T15:02:00+08:00","eta_seq":1,"dest_sc":"跑马地（上）"}]}"""
                )
                else -> MockReply("{}", 404)
            }
        }) { CustomSourceConfig(provider = TransitApiProvider.CITYBUS) }

        val found = provider.search(city, "1")
        val outbound = found.lines.single().directions.first()
        assertEquals(DataSourceType.CITYBUS, outbound.source)
        assertEquals("ctb|1|O", outbound.lineId)

        val detail = provider.getLineDetail(city, LineDetailRequest(lineId = outbound.lineId, source = DataSourceType.CITYBUS))
        assertEquals(listOf("中环站", "跑马地站"), detail.stops.map { it.name })
        assertEquals(1, detail.targetOrder)
        assertEquals(1, detail.buses.size)
        assertTrue(detail.buses.single().etaSeconds > 0)
        assertEquals("此官方接口提供预计到站时间，不包含车辆实时坐标", detail.statusDescription)
        assertFalse(provider.supportsNearbyStops())
        assertTrue(requests.all { it.header("Authorization") == null })
    }

    @Test
    fun citybusStopDetailUsesOfficialBatchRouteAndEtaEndpoints() = runTest {
        val requests = mutableListOf<MockRequest>()
        val provider = CitybusTransitProvider(mockHttpClient { request ->
            requests += request
            when {
                request.encodedPath.endsWith("/stop/P1") -> MockReply(
                    """{"data":{"stop":"P1","name_sc":"中环站","lat":"22.28","long":"114.15"}}"""
                )
                request.encodedPath.endsWith("/stop-route/CTB/P1") -> MockReply(
                    """{"data":[{"co":"CTB","route":"1","dir":"O","seq":1,"stop":"P1"}]}"""
                )
                request.encodedPath.endsWith("/stop-eta/CTB/P1") -> MockReply(
                    """{"data":[{"co":"CTB","route":"1","dir":"O","seq":1,"stop":"P1","eta":"2026-12-02T15:02:00+08:00","eta_seq":1,"dest":"Happy Valley"}]}"""
                )
                request.encodedPath.endsWith("/route/ctb") -> MockReply(
                    """{"data":[{"co":"CTB","route":"1","orig_sc":"中环","dest_sc":"跑马地"}]}"""
                )
                else -> MockReply("{}", 404)
            }
        }) { CustomSourceConfig(provider = TransitApiProvider.CITYBUS) }

        val stop = provider.getStopDetail(city, StopDetailRequest(stopId = "ctb|P1")).single()
        assertEquals("中环站", stop.name)
        assertEquals("1", stop.lines.single().line.lineNo)
        assertEquals(1, stop.lines.single().approachingBuses.size)
        assertTrue(requests.any { it.encodedPath.endsWith("/stop-route/CTB/P1") })
        assertTrue(requests.any { it.encodedPath.endsWith("/stop-eta/CTB/P1") })
    }
}
