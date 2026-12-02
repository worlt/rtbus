package com.trackr.core.network.remote.common

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import kotlinx.io.IOException

internal actual fun decodeGzip(input: ByteArray, maxBytes: Int): ByteArray = try {
    GZIPInputStream(input.inputStream()).use { stream ->
        val result = ByteArrayOutputStream()
        val block = ByteArray(8192)
        while (true) {
            val count = stream.read(block)
            if (count < 0) break
            if (count > maxBytes - result.size()) throw IOException("公交 gzip 解压后超过大小限制")
            result.write(block, 0, count)
        }
        result.toByteArray()
    }
} catch (e: java.io.IOException) {
    throw IOException("公交 gzip 无法解压或超过大小限制", e)
}
