package com.trackr.core.network.remote.common

import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.plugins.timeout
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.IOException
import kotlinx.io.readByteArray

/**
 * 实时公交 API 客户端抽象基类。
 * 封装 Ktor 请求、取消传播与不含凭据的网络异常。
 */
abstract class BaseTransitApiClient(
    protected val httpClient: HttpClient
) {

    /** 一次请求的结果：状态码 + 响应文本 + 去掉 query 的地址（只用于异常信息） */
    protected class TextResponse(val code: Int, val body: String, val safeUrl: String) {
        val isSuccessful: Boolean get() = code in 200..299
    }

    /**
     * 发一次请求并读出响应文本。协程取消时底层请求一起取消（Ktor 自带）。
     *
     * 网络层抛出的异常（超时、连不上等）统一换成只带 scheme + host + path 的 [IOException]：
     * Ktor 的超时异常消息里带完整 URL，会把 key 等 query 参数写进日志。
     */
    protected open suspend fun executeHttpCall(block: HttpRequestBuilder.() -> Unit): TextResponse {
        val builder = HttpRequestBuilder().apply(block)
        val target = NetworkErrors.safeUrl(builder.url.build())
        return try {
            val response = httpClient.request(builder)
            TextResponse(response.status.value, response.bodyAsText(), target)
        } catch (ce: CancellationException) {
            // 自己被取消：照常往上抛；别处来的取消（如引擎内部超时）按网络错误处理
            currentCoroutineContext().ensureActive()
            throw IOException("HTTP request cancelled for $target")
        } catch (e: Exception) {
            throw NetworkErrors.sanitize(e, target)
        }
    }

    /** Read direct file bodies without buffering an unlimited response or depending on HTTP Content-Encoding. */
    protected suspend fun downloadPublicFile(
        maxBytes: Int,
        timeoutMillis: Long = NetworkTimeouts.REQUEST_MS,
        block: HttpRequestBuilder.() -> Unit
    ): ByteArray {
        val request = HttpRequestBuilder().apply {
            block()
            timeout { requestTimeoutMillis = timeoutMillis }
        }
        val target = NetworkErrors.safeUrl(request.url.build())
        return try {
            httpClient.prepareRequest(request).execute { response ->
                val code = response.status.value
                if (code !in 200..299) throw IOException("公交 API 返回 HTTP $code（$target）")
                val content = response.bodyAsChannel().readBuffer(maxBytes.toLong() + 1).readByteArray()
                if (content.size > maxBytes) throw IOException("公交 API 响应超过大小限制（$target）")
                if (content.isEmpty()) throw IOException("公交 API 返回空响应（$target）")
                content
            }
        } catch (ce: CancellationException) {
            currentCoroutineContext().ensureActive()
            throw IOException("HTTP request cancelled for $target")
        } catch (e: Exception) {
            throw NetworkErrors.sanitize(e, target)
        }
    }
}
