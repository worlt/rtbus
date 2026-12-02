package com.trackr.core.network.provider.hk

import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.LineOperatingState
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.TransitCity
import com.trackr.core.network.provider.custom.DataSourceNotConfiguredException
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.provider.model.StopDetailRequest
import com.trackr.core.network.provider.taipei.TaipeiTransitProvider
import com.trackr.core.network.testing.HitCounter
import com.trackr.core.network.testing.MockReply
import com.trackr.core.network.testing.mockHttpClient
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

class DomesticBusProvidersTest {
    @Test
    fun mtrUsesOfficialPostAndMatchesTheStopAndVariantReference() = runTest {
        val hits = HitCounter()
        mockHttpClient { req ->
            assertNull(req.header(HttpHeaders.Authorization))
            hits.hit(req.encodedPath)
            when (req.url) {
                "https://opendata.mtr.com.hk/data/mtr_bus_routes.csv" -> MockReply(mtrRoutes)
                "https://opendata.mtr.com.hk/data/mtr_bus_stops.csv" -> MockReply(mtrStops)
                "https://rt.data.gov.hk/v1/transport/mtr/bus/getSchedule" -> {
                    assertEquals(HttpMethod.Post, req.data.method)
                    assertEquals("application/json", req.contentType?.substringBefore(';'))
                    assertEquals(Json.parseToJsonElement("""{"language":"zh","routeName":"K52"}"""), Json.parseToJsonElement(req.body))
                    MockReply(mtrEta)
                }
                else -> error("Unexpected URL ${req.url}")
            }
        }.use { client ->
            val provider = ConfiguredTransitProvider(client) {
                CustomSourceConfig(token = "ignored", provider = TransitApiProvider.MTR_BUS)
            }
            val city = provider.getSupportedCities().single()
            assertEquals("香港", city.cityName)
            assertFalse(provider.supportsNearbyStops())
            val branches = provider.search(city, "k52").lines
            assertEquals(listOf(2, 1), branches.map { it.directions.size })
            val direction = branches.first().directions.first()
            assertEquals(DataSourceType.MTR_BUS, DataSourceType.forLineId(direction.lineId))
            val result = provider.getLineDetail(city, LineDetailRequest(direction.lineId, targetOrder = 2))
            assertEquals(branches[0].directions[1].lineId, result.reverseDirection?.lineId)
            assertEquals(listOf("起點", "海邊, \"廣場\""), result.stops.map { it.name })
            assertEquals(listOf(1, 2), result.stops.map { it.order })
            val eta = result.buses.single()
            assertTrue(eta.isEtaPrediction)
            assertFalse(eta.hasValidProgress)
            assertEquals("", eta.plateOrFleetNo)
            assertTrue(eta.etaSeconds in 118..120)
            val stop = provider.getStopDetail(city, StopDetailRequest(stopId = result.stops[1].stopId)).single()
            assertEquals(direction.lineId, stop.lines.single().line.lineId)
            val alternate = provider.getLineDetail(city, LineDetailRequest(branches[1].directions.single().lineId, targetOrder = 2))
            assertNotEquals(result.stops[1].stopId, alternate.stops[1].stopId)
            assertTrue(alternate.buses.single().etaSeconds in 38..40)
            val suspended = provider.getLineDetail(city, LineDetailRequest(branches[0].directions[1].lineId))
            assertEquals(LineOperatingState.SUSPENDED, suspended.operatingState)
            assertTrue(suspended.buses.isEmpty())
            val first = provider.getLineDetail(city, LineDetailRequest(direction.lineId))
            assertTrue(first.buses.isEmpty()) // Departure countdown is not an arrival.
            assertEquals(1, hits.count("/v1/transport/mtr/bus/getSchedule"))
            assertEquals(1, hits.count("/data/mtr_bus_routes.csv"))
            assertEquals(1, hits.count("/data/mtr_bus_stops.csv"))
        }
    }

    @Test
    fun mtrDistinguishesEmptyPredictionsFromMalformedAndHttpFailures() = runTest {
        var config = CustomSourceConfig(provider = TransitApiProvider.MTR_BUS)
        mockHttpClient { req ->
            when {
                req.encodedPath.endsWith("routes.csv") -> MockReply(mtrRoutes)
                req.encodedPath.endsWith("stops.csv") -> MockReply(mtrStops)
                req.url.startsWith("https://broken.example") -> MockReply("""{"status":"0"}""")
                req.url.startsWith("https://limited.example") -> MockReply("{}", 429)
                else -> MockReply("""{"routeName":"K52","busStop":[],"status":"1"}""")
            }
        }.use { client ->
            val provider = ConfiguredTransitProvider(client) { config }
            val city = provider.getSupportedCities().single()
            val line = provider.listAllLines(city)!!.first().directions.first()
            val request = LineDetailRequest(line.lineId, targetOrder = 2)
            assertEquals(LineOperatingState.NO_PREDICTION, provider.getLineDetail(city, request).operatingState)
            config = config.copy(baseUrl = "https://broken.example")
            assertFailsWith<IOException> { provider.getLineDetail(city, request) }
            config = config.copy(baseUrl = "https://limited.example")
            assertTrue(assertFailsWith<IOException> { provider.getLineDetail(city, request) }.message.orEmpty().contains("429"))
        }
    }

    @Test
    fun noDataSourceNeverFallsBackToEitherOfficialPreset() = runTest {
        val hits = HitCounter()
        mockHttpClient { hits.hit("http"); error("Unexpected URL ${it.url}") }.use { client ->
            val provider = ConfiguredTransitProvider(client) { CustomSourceConfig(setupCompleted = true) }
            assertEquals(emptyList(), provider.getSupportedCities())
            for (id in listOf("mtr|K52|O", "tpe|101|0")) {
                assertFailsWith<DataSourceNotConfiguredException> {
                    provider.getLineDetail(TransitCity("", ""), LineDetailRequest(id))
                }
            }
            assertEquals(0, hits.count("http"))
        }
    }

    @Test
    fun taipeiJoinsGzipByRouteStopAndBoundAndReusesTheWholeFeed() = runTest {
        var config = CustomSourceConfig(provider = TransitApiProvider.TAIPEI_BUS, token = "ignored")
        var now = Instant.parse("2026-12-02T10:00:15Z")
        val hits = HitCounter()
        mockHttpClient { req ->
            assertNull(req.header(HttpHeaders.Authorization))
            assertEquals(HttpMethod.Get, req.data.method)
            hits.hit(req.encodedPath)
            when (req.encodedPath) {
                "/blobbus/TstRoute.json" -> MockReply(taipeiRoutes)
                "/blobbus/TstStop.json" -> MockReply(taipeiStops)
                "/blobbus/GetEstimateTime.gz" -> MockReply(taipeiEta)
                "/stale/TstRoute.json" -> MockReply(taipeiRoutes)
                "/stale/TstStop.json" -> MockReply(taipeiStops)
                "/stale/GetEstimateTime.gz" -> MockReply(staleTaipeiEta)
                "/broken/TstRoute.json" -> MockReply(taipeiRoutes)
                "/broken/TstStop.json" -> MockReply(taipeiStops)
                "/broken/GetEstimateTime.gz" -> MockReply(taipeiEta.copyOf(taipeiEta.size / 2))
                else -> error("Unexpected URL ${req.url}")
            }
        }.use { client ->
            val router = ConfiguredTransitProvider(client) { config }
            assertEquals(DataSourceType.TAIPEI_BUS, router.sourceType)
            val provider = TaipeiTransitProvider(client, { config }, object : Clock { override fun now() = now })
            val city = router.getSupportedCities().single()
            assertEquals("台北市", city.cityName)
            val summary = provider.search(city, "反向站").lines.single()
            assertEquals(2, summary.directions.size)
            val outbound = summary.directions.first()
            assertEquals(DataSourceType.TAIPEI_BUS, DataSourceType.forLineId(outbound.lineId))
            val request = LineDetailRequest(outbound.lineId, targetOrder = 2)
            val detail = provider.getLineDetail(city, request)
            assertEquals(listOf("起點", "公園"), detail.stops.map { it.name })
            assertEquals(listOf(1, 2), detail.stops.map { it.order })
            assertEquals("18:02", detail.buses.single().expectedArrivalTimeText)
            assertEquals(105, detail.buses.single().etaSeconds)
            assertTrue(detail.buses.single().isEtaPrediction)
            now = Instant.parse("2026-12-02T10:00:30Z")
            val stop = provider.getStopDetail(city, StopDetailRequest(stopId = detail.stops[1].stopId)).single()
            assertEquals(90, stop.lines.single().approachingBuses.single().etaSeconds)
            val back = provider.getLineDetail(city, LineDetailRequest(detail.reverseDirection!!.lineId))
            assertEquals(LineOperatingState.NO_PREDICTION, back.operatingState)
            assertTrue(back.buses.isEmpty())
            assertEquals(1, hits.count("/blobbus/GetEstimateTime.gz"))
            assertEquals(1, hits.count("/blobbus/TstRoute.json"))
            assertEquals(1, hits.count("/blobbus/TstStop.json"))

            config = config.copy(baseUrl = "https://mirror.example/stale/")
            assertTrue(provider.getLineDetail(city, request).buses.isEmpty())
            assertEquals(1, hits.count("/stale/GetEstimateTime.gz"))
            config = config.copy(baseUrl = "https://mirror.example/broken")
            assertFailsWith<IOException> { provider.getLineDetail(city, request) }
        }
    }

    private val taipeiRoutes = """{"BusInfo":[
        {"Id":101,"nameZh":"307"}, {"Id":101,"nameZh":"307","providerId":10}]}"""
    private val taipeiStops = """{"BusInfo":[
        {"Id":20,"routeId":101,"nameZh":"公園","seqNo":1,"goBack":"0","longitude":"121.5","latitude":"25.1"},
        {"Id":10,"routeId":101,"nameZh":"起點","seqNo":0,"goBack":"0"},
        {"Id":21,"routeId":101,"nameZh":"反向站","seqNo":0,"goBack":"1"}]}"""
    private val taipeiEta = Base64.decode("H4sIAAAAAAAC/6tWci0uTs0ryUzM8cxLy1eyqlYKLUhJLEkNycxNVbJSMjIwMtM3NNI3MFIwtLAyMAAipVodJafSYojy6GqloPzSklRPFyUrQwNDHaXgkvwCEMfIQEfJPd8pMTkbaIqBkg7QnpLMXITBhkYgg1B0G5GgG0MzLqsNMTWb4tNriF+vrjEezYYEXK1rqFQbWwsAoxfHNXMBAAA=")
    private val staleTaipeiEta = Base64.decode("H4sIAAAAAAAC/5XOvQrCQBAE4FeRqS9kdyUKVwZF0vpTiUXQE4JJLnCXKty7m2AhEjyxXJhvZgdsnTOtr8q6aO8WesCpu5XeHKvGQENIVilLSrLgtc5IEyEo5L17xc8D9rb3pthAM7HCwdtuOoQUdjYvr4+xhaDGHV8172KWqehDyx96hr9N8xxnMctxmywjmH98nTDCJTwBi3hZoHMBAAA=")

    private val mtrRoutes = "\uFEFF" + """
        ROUTE_ID,ROUTE_NAME_CHI,ROUTE_NAME_ENG,IS_CIRCULAR,LINE_UP,LINE_DOWN,REFERENCE_ID
        K52,主線,"Regular, route",0,K52_UP,K52_DOWN,K52
        K52,特別班次,Alternate,0,K52_ALT,,K52-1
    """.trimIndent()
    private val mtrStops = """
        ROUTE_ID,DIRECTION,STATION_SEQNO,STATION_ID,STATION_LATITUDE,STATION_LONGITUDE,STATION_NAME_CHI,STATION_NAME_ENG,REFERENCE_ID
        K52,O,20,S2,22.41,114.01,"海邊, ""廣場""${'"'},Square,K52
        K52,O,10,S1,22.40,114.00,起點,Origin,K52
        K52,I,1,S4,22.41,114.01,海邊,Square,K52
        K52,I,2,S5,22.40,114.00,起點,Origin,K52
        K52,O,1,S3,22.39,114.02,特別起點,Alternate origin,K52-1
        K52,O,2,S2,22.41,114.01,海邊,Square,K52-1
    """.trimIndent().replace("\n", "\r\n")
    private val mtrEta = """{
        "routeName":"K52", "status":"0", "busStop":[
            {"busStopId":"S1","isSuspended":"0","bus":[
                {"lineRef":"K52_UP","arrivalTimeInSecond":"108000","arrivalTimeText":"","departureTimeInSecond":"20"}]},
            {"busStopId":"S4","isSuspended":"1","bus":[
                {"lineRef":"K52_DOWN","arrivalTimeInSecond":"10","arrivalTimeText":"即將到站"}]},
            {"busStopId":"S2","isSuspended":"0","bus":[
                {"lineRef":"K52_UP","arrivalTimeInSecond":"120","arrivalTimeText":"2 分鐘","isScheduled":"1","busId":"123","busLocation":{"latitude":22.4,"longitude":114.01}},
                {"lineRef":"K52_ALT","arrivalTimeInSecond":40,"arrivalTimeText":"即將到站"},
                {"lineRef":"K52_DOWN","arrivalTimeInSecond":"3","arrivalTimeText":"即將到站"},
                {"lineRef":"K52_UP","arrivalTimeInSecond":"108000","arrivalTimeText":""}]}
        ]}"""
}
