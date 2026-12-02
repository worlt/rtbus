package com.trackr.core.network.remote.common

/** Decode a gzip file body, rejecting corrupt files and limiting decompressed size. */
internal expect fun decodeGzip(input: ByteArray, maxBytes: Int): ByteArray
