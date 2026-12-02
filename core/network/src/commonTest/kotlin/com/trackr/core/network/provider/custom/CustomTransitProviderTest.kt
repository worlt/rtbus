package com.trackr.core.network.provider.custom

import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.LineOperatingState
import com.trackr.core.model.TransitCity
import com.trackr.core.network.provider.model.LineDetailRequest
import com.trackr.core.network.testing.MockReply
import com.trackr.core.network.testing.MockRequest
import com.trackr.core.network.testing.mockHttpClient
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CustomTransitProviderTest {
    private val city = TransitCity(cityId = "gz", cityName = "广州", adcode = "440100")

    private fun provider(
        config: CustomSourceConfig = CustomSourceConfig("https://api.example.test/rtbus", "secret", TransitApiProvider.RTBUS_COMPAT),
        requests: MutableList<MockRequest> = mutableListOf(),
        route: (MockRequest) -> MockReply
    ) = CustomTransitProvider(mockHttpClient { request -> requests += request; route(request) }) { config }

    @Test
    fun changingOnlyTokenInvalidatesManifestCapabilities() = runTest {
        var config = CustomSourceConfig("https://api.example.test", provider = TransitApiProvider.RTBUS_COMPAT)
        var manifestRequests = 0
        val p = CustomTransitProvider(mockHttpClient { request ->
            if (request.encodedPath.endsWith("/manifest")) {
                manifestRequests++
                MockReply("""{"capabilities":{"nearby":${config.token.isBlank()}}}""")
            } else MockReply("[]")
        }) { config }
        p.getSupportedCities()
        assertTrue(p.supportsNearbyStops())
        config = config.copy(token = "test-key")
        p.getSupportedCities()
        assertFalse(p.supportsNearbyStops())
        assertEquals(2, manifestRequests)
    }

    @Test
    fun configRequiresSafeHttpsRoot() {
        assertFalse(CustomSourceConfig().isConfigured)
        assertTrue(CustomSourceConfig(
            " https://api.example.test/rtbus/ ", provider = TransitApiProvider.RTBUS_COMPAT
        ).isConfigured)
        for (url in listOf(
            "http://api.example.test", "https://", "https:///rtbus", "https://api example.test",
            "https://user:pass@api.example.test", "HTTPS://user:pass@api.example.test",
            "https://api.example.test?key=secret", "https://api.example.test/#fragment",
            "https://api..example.test", "https://api.example.test:70000", "https://api.example.test:0"
        )) {
            assertFalse(CustomSourceConfig(url, provider = TransitApiProvider.RTBUS_COMPAT).isConfigured, url)
        }
        assertTrue(CustomSourceConfig("HTTPS://api.example.test:8443/rtbus", provider = TransitApiProvider.RTBUS_COMPAT).isConfigured)
    }

    @Test
    fun unconfiguredDoesNotSendRequestsAndGivesActionableError() = runTest {
        val requests = mutableListOf<MockRequest>()
        val p = provider(CustomSourceConfig(), requests) { MockReply("[]") }
        assertTrue(p.getSupportedCities().isEmpty())
        assertNull(p.listAllLines(city))
        val failure = assertFailsWith<DataSourceNotConfiguredException> { p.search(city, "B1") }
        assertTrue(failure.message.orEmpty().contains("数据源"))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun searchPostsJsonAndUsesOptionalBearerToken() = runTest {
        val requests = mutableListOf<MockRequest>()
        val p = provider(requests = requests) { request ->
            if (request.encodedPath.endsWith("/search")) {
                MockReply("""{"keyword":"B1","lines":[{"name":"B1路","lineNo":"B1","directions":[{"lineId":"gz-b1-out","name":"B1路","startStop":"A","endStop":"B"}]}]}""")
            } else MockReply("", 404)
        }
        val result = p.search(city, "B1")
        val req = requests.single()
        assertEquals("POST", req.data.method.value)
        assertEquals("Bearer secret", req.header("Authorization"))
        assertTrue(req.contentType.orEmpty().startsWith("application/json"))
        assertTrue(req.body.contains("\"cityName\":\"广州\""))
        assertEquals(DataSourceType.CUSTOM, result.lines.single().source)
        assertEquals(DataSourceType.CUSTOM, result.lines.single().directions.single().source)
    }

    @Test
    fun blankTokenOmitsAuthorizationHeader() = runTest {
        val requests = mutableListOf<MockRequest>()
        val p = provider(CustomSourceConfig("https://api.example.test/rtbus", provider = TransitApiProvider.RTBUS_COMPAT), requests) { MockReply("{\"keyword\":\"x\"}") }
        p.search(city, "x")
        assertNull(requests.single().header("Authorization"))
    }

    @Test
    fun cityListParsesProtocolObjects() = runTest {
        val p = provider { request ->
            when {
                request.encodedPath.endsWith("/manifest") -> MockReply("", 404)
                request.encodedPath.endsWith("/cities") -> MockReply(
                    """[{"cityId":"gz","cityName":"广州","adcode":"440100","province":"广东"},{"cityId":"campus","cityName":"园区"}]"""
                )
                else -> MockReply("", 500)
            }
        }
        val cities = p.getSupportedCities()
        assertEquals(listOf("广州", "园区"), cities.map { it.cityName })
        assertEquals("440100", cities.first().adcode)
    }

    @Test
    fun lineDetailNormalizesSourceAndDefaults() = runTest {
        val p = provider { request ->
            if (request.encodedPath.endsWith("/line")) {
                MockReply("""{"line":{"lineId":"gz-b1-out","name":"B1路","startStop":"A","endStop":"B"},"stops":[{"stopId":"1","name":"A","order":1},{"stopId":"2","name":"B","order":2}],"buses":[],"operatingState":"WAITING"}""")
            } else MockReply("", 404)
        }
        val detail = p.getLineDetail(city, LineDetailRequest(lineId = "gz-b1-out", targetOrder = 2))
        assertEquals(DataSourceType.CUSTOM, detail.line.source)
        assertEquals(2, detail.stops.size)
        assertEquals(LineOperatingState.WAITING, detail.operatingState)
        assertNull(detail.reverseDirection)
    }

    @Test
    fun httpErrorsDoNotExposeToken() = runTest {
        val p = provider { MockReply("upstream error", 503) }
        val error = assertFailsWith<kotlinx.io.IOException> { p.search(city, "B1") }
        assertTrue(error.message.orEmpty().contains("503"))
        assertFalse(error.message.orEmpty().contains("secret"))
    }
}
