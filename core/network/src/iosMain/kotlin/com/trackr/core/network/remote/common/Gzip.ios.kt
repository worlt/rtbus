package com.trackr.core.network.remote.common

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.readByteArray
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2
import platform.zlib.z_stream

@OptIn(ExperimentalForeignApi::class)
internal actual fun decodeGzip(input: ByteArray, maxBytes: Int): ByteArray = memScoped {
    if (input.isEmpty()) throw IOException("公交 gzip 响应为空")
    // The extra 16 selects the gzip wrapper and validates the trailer/checksum.
    val stream = alloc<z_stream> {
        next_in = null
        avail_in = 0u
        zalloc = null
        zfree = null
        opaque = null
    }
    if (inflateInit2(stream.ptr, 15 + 16) != Z_OK) throw IOException("公交 gzip 初始化失败")
    try {
        val result = Buffer()
        val block = ByteArray(8192)
        input.usePinned { source ->
            stream.next_in = source.addressOf(0).reinterpret()
            stream.avail_in = input.size.toUInt()
            block.usePinned { output ->
                do {
                    stream.next_out = output.addressOf(0).reinterpret()
                    stream.avail_out = block.size.toUInt()
                    val status = inflate(stream.ptr, Z_NO_FLUSH)
                    if (status != Z_OK && status != Z_STREAM_END) throw IOException("公交 gzip 无法解压")
                    val count = block.size - stream.avail_out.toInt()
                    if (result.size + count > maxBytes) throw IOException("公交 gzip 解压后超过大小限制")
                    result.write(block, 0, count)
                } while (status != Z_STREAM_END)
            }
        }
        result.readByteArray()
    } finally {
        inflateEnd(stream.ptr)
    }
}
