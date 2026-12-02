package com.trackr.core.datastore

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.okio.OkioSerializer
import com.trackr.core.model.TrackingSession
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okio.BufferedSink
import okio.BufferedSource

object TrackingSessionSerializer : OkioSerializer<List<TrackingSession>> {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val listSerializer = ListSerializer(TrackingSession.serializer())

    override val defaultValue: List<TrackingSession> = emptyList()

    override suspend fun readFrom(source: BufferedSource): List<TrackingSession> {
        val text = source.readUtf8().trim()
        if (text.isEmpty()) return emptyList()
        return try {
            if (text.startsWith("[")) {
                json.decodeFromString(listSerializer, text)
            } else {

                listOf(json.decodeFromString(TrackingSession.serializer(), text))
            }
        } catch (e: SerializationException) {
            throw CorruptionException("tracking_session.json 解析失败", e)
        } catch (e: IllegalArgumentException) {
            throw CorruptionException("tracking_session.json 解析失败", e)
        }
    }

    override suspend fun writeTo(t: List<TrackingSession>, sink: BufferedSink) {
        if (t.isNotEmpty()) {
            sink.writeUtf8(json.encodeToString(listSerializer, t))
        }
    }
}
