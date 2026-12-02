package com.trackr.core.network.remote.common

import com.trackr.core.network.testing.MockReply
import com.trackr.core.network.testing.mockHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.url
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class BaseTransitApiClientTest {
    private class Client(http: HttpClient) : BaseTransitApiClient(http) {
        suspend fun fetch(): Triple<Int, String, String> {
            val result = executeHttpCall { url("https://api.example.test/data?key=private-token#secret") }
            return Triple(result.code, result.body, result.safeUrl)
        }
    }

    @Test fun transportPreservesStatusAndBodyButRedactsQuery() = runTest {
        mockHttpClient { MockReply("response", 503) }.use { http ->
            val (status, body, safeUrl) = Client(http).fetch()
            assertEquals(503, status)
            assertEquals("response", body)
            assertEquals("https://api.example.test/data", safeUrl)
        }
    }

    @Test fun networkFailuresDoNotExposeCredentials() = runTest {
        mockHttpClient { error("failed at https://api.example.test/data?key=private-token") }.use { http ->
            val failure = assertFailsWith<IOException> { Client(http).fetch() }
            assertFalse(failure.message.orEmpty().contains("private-token"))
            assertFalse(failure.message.orEmpty().contains("key="))
        }
    }

    @Test fun callerCancellationIsNotConvertedToNetworkFailure() = runTest {
        mockHttpClient { delay(1_000); MockReply("late") }.use { http ->
            assertFailsWith<TimeoutCancellationException> { withTimeout(50) { Client(http).fetch() } }
        }
    }
}
