package com.trackr.data.local

import android.content.Context
import android.util.Log
import com.trackr.core.data.local.FavoritesStore
import com.trackr.core.data.local.ReminderStore
import com.trackr.core.data.local.RoomDataStoreTransitStore
import com.trackr.core.data.local.RoomFavoritesStore
import com.trackr.core.data.local.RoomReminderScheduleStateStore
import com.trackr.core.data.local.RoomReminderStore
import com.trackr.core.data.local.SerialWriter
import com.trackr.core.data.local.TransitLocalStore
import com.trackr.core.data.repository.DataStoreTrackingSessionStore
import com.trackr.core.data.repository.TrackingSessionStore
import com.trackr.core.data.local.LineStopsCache
import com.trackr.core.data.local.RoomLineStopsCache
import com.trackr.core.database.TrackrDatabase
import com.trackr.core.database.createTrackrDatabase
import com.trackr.core.datastore.TrackrDataStoreFiles
import com.trackr.core.datastore.createPreferencesDataStore
import com.trackr.core.datastore.createTrackingSessionDataStore
import com.trackr.core.datastore.trackrDataStorePath
import com.trackr.util.CachedReminderScheduleState
import com.trackr.util.ReminderScheduleState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

/** 应用的 Room／DataStore 存储及生命周期。 */
class StorageBackend private constructor(
    val transitStore: TransitLocalStore,
    val favoritesStore: FavoritesStore,
    val reminderStore: ReminderStore,
    val reminderScheduleState: ReminderScheduleState,
    val trackingSessionStore: TrackingSessionStore,
    val lineStopsCache: LineStopsCache,
    private val onClose: () -> Unit
) {
    fun close() = onClose()

    companion object {
        fun open(context: Context, writeScope: CoroutineScope): StorageBackend {
            val appContext = context.applicationContext ?: context
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            var db: TrackrDatabase? = null
            try {
                val settings = createPreferencesDataStore(
                    path = appContext.trackrDataStorePath(TrackrDataStoreFiles.SETTINGS), scope = scope
                )
                val session = createTrackingSessionDataStore(
                    path = appContext.trackrDataStorePath(TrackrDataStoreFiles.TRACKING_SESSION), scope = scope
                )
                val database = createTrackrDatabase(appContext).also { db = it }
                val writer = SerialWriter(writeScope).apply {
                    onError = { Log.e("StorageBackend", "写盘失败", it) }
                }
                return runBlocking(Dispatchers.IO) {
                    StorageBackend(
                        transitStore = RoomDataStoreTransitStore(database, settings),
                        favoritesStore = RoomFavoritesStore(database),
                        reminderStore = RoomReminderStore(database),
                        reminderScheduleState = CachedReminderScheduleState.create(RoomReminderScheduleStateStore(database), writer),
                        trackingSessionStore = DataStoreTrackingSessionStore(session),
                        lineStopsCache = RoomLineStopsCache(database.lineStopsCache()) { System.currentTimeMillis() },
                        onClose = { scope.cancel(); database.close() }
                    )
                }
            } catch (error: Exception) {
                scope.cancel()
                runCatching { db?.close() }
                throw error
            }
        }
    }
}
