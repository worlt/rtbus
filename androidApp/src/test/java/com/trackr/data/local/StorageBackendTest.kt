package com.trackr.data.local

import android.content.Context
import com.trackr.core.database.TrackrDatabase
import com.trackr.core.datastore.TrackrDataStoreFiles
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.TransitApiProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@org.robolectric.annotation.Config(application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class StorageBackendTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var backend: StorageBackend? = null

    @Before fun reset() {
        context.deleteDatabase(TrackrDatabase.FILE_NAME)
        File(context.filesDir, TrackrDataStoreFiles.DIRECTORY).deleteRecursively()
    }
    @After fun close() { backend?.close(); scope.cancel() }
    private fun open() = StorageBackend.open(context, scope).also { backend = it }
    private fun reopen(): StorageBackend { backend?.close(); return open() }

    @Test fun freshInstallHasNoSourceOrHistory() = runBlocking {
        val snapshot = open().transitStore.load()
        assertNull(snapshot.customSourceJson)
        assertTrue(snapshot.searchHistory.isEmpty())
        assertTrue(CustomSourceConfig().needsSetup)
    }
    @Test fun sourceAndExplicitNoneSurviveReopening() = runBlocking {
        val config = CustomSourceConfig("https://example.com", "test-token", TransitApiProvider.RTBUS_COMPAT, true)
        open().transitStore.saveCustomSourceJson(Json.encodeToString(config))
        assertEquals(config, Json.decodeFromString<CustomSourceConfig>(reopen().transitStore.load().customSourceJson!!))
        val none = CustomSourceConfig(setupCompleted = true)
        backend!!.transitStore.saveCustomSourceJson(Json.encodeToString(none))
        val loaded = Json.decodeFromString<CustomSourceConfig>(reopen().transitStore.load().customSourceJson!!)
        assertEquals(none, loaded)
        assertFalse(loaded.needsSetup)
        assertFalse(loaded.isConfigured)
    }
    @Test fun settingsAndHistorySurviveReopening() = runBlocking {
        val store = open().transitStore
        store.saveUiMode("Elder")
        store.saveThemeMode("Dark")
        store.saveThemeColors("{\"primary\":\"blue\"}")
        store.saveFontScalePromptDismissed(true)
        store.saveSearchHistory(listOf("1A", "Central"))
        val snapshot = reopen().transitStore.load()
        assertEquals("Elder", snapshot.uiMode)
        assertEquals("Dark", snapshot.themeMode)
        assertEquals("{\"primary\":\"blue\"}", snapshot.themeColorsJson)
        assertEquals(true, snapshot.fontScalePromptDismissed)
        assertEquals(listOf("1A", "Central"), snapshot.searchHistory)
    }
    @Test fun cannotOpenDatabaseFailsWithoutCreatingAnAlternateStore() {
        context.getDatabasePath(TrackrDatabase.FILE_NAME).apply { parentFile!!.mkdirs(); mkdir() }
        assertThrows(Exception::class.java) { runBlocking { open().favoritesStore.load() } }
        assertTrue(File(context.applicationInfo.dataDir, "shared_prefs").listFiles().orEmpty().isEmpty())
    }
}
