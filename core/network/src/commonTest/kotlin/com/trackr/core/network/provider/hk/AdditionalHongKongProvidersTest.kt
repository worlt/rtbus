package com.trackr.core.network.provider.hk

import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.LineOperatingState
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.TransitCity
import com.trackr.core.network.provider.custom.DataSourceNotConfiguredException
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest
import com.trackr.core.network.testing.HitCounter
import com.trackr.core.network.testing.MockReply
import com.trackr.core.network.testing.mockHttpClient
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class AdditionalHongKongProvidersTest {
    private val city = TransitCity("HK", "香港")

    @Test
    fun nlbUsesRouteScopedStopsAndHongKongLocalTimestamps() = runTest {
        val hits = HitCounter()
        val client = mockHttpClient { req ->
            assertNull(req.header(HttpHeaders.Authorization))
            hits.hit(req.encodedPath)
            when (req.encodedPath to req.queryParameter("action")) {
                "/v2/transport/nlb/route.php" to "list" -> MockReply("""{"routes":[
                    {"routeId":"1","routeNo":"1","routeName_s":"梅窝 > 大澳"},
                    {"routeId":2,"routeNo":"1","routeName_s":"大澳 > 梅窝"}] }""")
                "/v2/transport/nlb/stop.php" to "list" -> {
                    assertEquals("1", req.queryParameter("routeId"))
                    MockReply("""{"stops":[{"stopId":11,"stopName_s":"梅窝"},
                        {"stopId":"22","stopName_s":"大澳","latitude":"22.25","longitude":113.85}]}""")
                }
                "/v2/transport/nlb/stop.php" to "estimatedArrivals" -> {
                    assertEquals("1", req.queryParameter("routeId"))
                    assertEquals("22", req.queryParameter("stopId"))
                    assertEquals("cn", req.queryParameter("language"))
                    MockReply("""{"estimatedArrivals":[
                        {"estimatedArrivalTime":"2040-12-02 00:01:00","departed":0},
                        {"estimatedArrivalTime":"bad","departed":1},
                        {"estimatedArrivalTime":"2000-12-02 01:00:00","departed":1}] }""")
                }
                else -> error("Unexpected URL ${req.url}")
            }
        }
        client.use {
            val provider = ConfiguredTransitProvider(client) {
                CustomSourceConfig(token = "must-not-be-sent", provider = TransitApiProvider.NLB)
            }
            val route = provider.search(city, "梅窝").lines.single()
            assertEquals(2, route.directions.size)
            val detail = provider.getLineDetail(city, LineDetailRequest(route.directions.first().lineId, targetOrder = 2))
            assertEquals(DataSourceType.NLB, detail.line.source)
            assertEquals(route.directions[1].lineId, detail.reverseDirection?.lineId)
            assertEquals(listOf(1, 2), detail.stops.map { it.order })
            assertEquals(22.25, detail.stops[1].wgsLat)
            assertEquals("00:01", detail.buses.single().expectedArrivalTimeText)
            val expectedSeconds = (Instant.parse("2040-12-01T16:01:00Z") - Clock.System.now()).inWholeSeconds
            assertTrue(detail.buses.single().etaSeconds.toLong() in expectedSeconds - 1..expectedSeconds + 2)
            assertTrue(detail.buses.single().isEtaPrediction)
            assertFalse(detail.buses.single().hasValidProgress)
            assertEquals("", detail.buses.single().plateOrFleetNo)
            val stop = provider.getStopDetail(city, StopDetailRequest(stopId = detail.stops[1].stopId)).single()
            assertEquals(2, stop.lines.single().targetOrder)
            assertEquals("00:01", stop.lines.single().preArrivalTime)
            assertEquals(1, hits.count("/v2/transport/nlb/route.php"))
            assertEquals(3, hits.count("/v2/transport/nlb/stop.php"))
        }
    }

    @Test
    fun gmbKeepsSameRouteNumberAcrossRegionsAndMatchesTheSelectedLoopOccurrence() = runTest {
        val hits = HitCounter()
        val client = mockHttpClient { req ->
            assertNull(req.header(HttpHeaders.Authorization))
            hits.hit(req.encodedPath)
            when (req.encodedPath) {
                "/route" -> MockReply("""{"data":{"routes":{"HKI":["69","69A"],"KLN":["69"],"NT":[]}}}""")
                "/route/HKI/69", "/route/410" -> MockReply("""{"data":[
                    {"route_id":410,"region":"HKI","route_code":"69","directions":[
                        {"route_seq":1,"orig_sc":"数码港","dest_sc":"循环线"}]}]}""")
                "/route/KLN/69" -> MockReply("""{"data":[
                    {"route_id":500,"region":"KLN","route_code":"69","directions":[
                        {"route_seq":1,"orig_sc":"九龙","dest_sc":"终点"}]}]}""")
                "/route-stop/410/1" -> MockReply("""{"data":{"route_stops":[
                    {"stop_seq":1,"stop_id":33,"name_sc":"数码港"},
                    {"stop_seq":2,"stop_id":34,"name_sc":"中途站"},
                    {"stop_seq":3,"stop_id":33,"name_sc":"数码港"}]}}""")
                "/stop-route/33" -> MockReply("""{"data":[
                    {"route_id":410,"route_seq":1,"stop_seq":1,"name_sc":"数码港"},
                    {"route_id":410,"route_seq":1,"stop_seq":3,"name_sc":"数码港"}]}""")
                "/eta/stop/33" -> MockReply("""{"data":[
                    {"route_id":410,"route_seq":1,"stop_seq":1,"enabled":true,"eta":[
                        {"timestamp":"2040-12-02T21:00:00+08:00"}]},
                    {"route_id":410,"route_seq":1,"stop_seq":3,"enabled":true,"eta":[
                        {"timestamp":"2040-12-02T21:12:00+08:00","remarks_sc":"未开出"}]}]}""")
                else -> error("Unexpected URL ${req.url}")
            }
        }
        client.use {
            val provider = ConfiguredTransitProvider(client) {
                CustomSourceConfig(provider = TransitApiProvider.GMB)
            }
            assertNull(provider.listAllLines(city))
            val lines = provider.search(city, "69").lines
            assertEquals(setOf("gmb|410|1", "gmb|500|1"), lines.flatMap { it.directions }.map { it.lineId }.toSet())
            val detail = provider.getLineDetail(city, LineDetailRequest("gmb|410|1", targetOrder = 3, stationId = "gmb|33"))
            assertEquals(3, detail.targetOrder)
            assertEquals("21:12", detail.buses.single().expectedArrivalTimeText)
            assertTrue(detail.buses.single().isEtaPrediction)
            val stop = provider.getStopDetail(city, StopDetailRequest(stopId = "gmb|33")).single()
            assertEquals(mapOf(1 to "21:00", 3 to "21:12"), stop.lines.associate { it.targetOrder to it.preArrivalTime })
            assertEquals(1, hits.count("/route/410"))
            assertEquals(2, hits.count("/eta/stop/33"))
        }
    }

    @Test
    fun nlbDistinguishesNoPredictionFromHttpErrorsAndNoneDoesNotRequest() = runTest {
        val hits = HitCounter()
        var config = CustomSourceConfig(provider = TransitApiProvider.NLB)
        val client = mockHttpClient { req ->
            hits.hit("all")
            when (req.queryParameter("action")) {
                "list" -> if (req.encodedPath.endsWith("route.php")) {
                    MockReply("""{"routes":[{"routeId":1,"routeNo":"1","routeName_s":"甲 > 乙"}]}""")
                } else MockReply("""{"stops":[{"stopId":1,"stopName_s":"甲"}]}""")
                "estimatedArrivals" -> if (hits.count("all") == 3) MockReply("""{"message":"未提供预测"}""")
                else MockReply("{}", 429)
                else -> error("Unexpected URL ${req.url}")
            }
        }
        client.use {
            val provider = ConfiguredTransitProvider(client) { config }
            val request = LineDetailRequest("nlb|1")
            val unavailable = provider.getLineDetail(city, request)
            assertTrue(unavailable.buses.isEmpty())
            assertEquals(LineOperatingState.NO_PREDICTION, unavailable.operatingState)
            assertTrue(assertFailsWith<IOException> { provider.getLineDetail(city, request) }.message.orEmpty().contains("429"))
            val before = hits.count("all")
            config = CustomSourceConfig(provider = TransitApiProvider.GMB)
            assertFailsWith<IOException> { provider.getLineDetail(city, request.copy(source = DataSourceType.NLB)) }
            config = CustomSourceConfig(setupCompleted = true)
            assertFailsWith<DataSourceNotConfiguredException> { provider.getLineDetail(city, request) }
            assertEquals(before, hits.count("all"))
        }
    }
}
