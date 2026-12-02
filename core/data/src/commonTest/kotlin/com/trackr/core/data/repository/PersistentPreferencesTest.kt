package com.trackr.core.data.repository

import com.trackr.core.data.local.SerialWriter
import com.trackr.core.data.local.TransitLocalSnapshot
import com.trackr.core.data.local.TransitLocalStore
import com.trackr.core.model.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class PersistentPreferencesTest {
    @Test
    fun freshInstallHasNoTransitSourceUntilAValidSourceIsSaved() = runTest {
        val store = MemoryPreferencesStore()
        val writer = SerialWriter(backgroundScope)
        val settings = DefaultSettingsRepository.create(store, writer)

        assertEquals(TransitApiProvider.NONE, settings.customSource.value.provider)
        assertEquals("", settings.customSource.value.normalizedBaseUrl)
        assertFalse(settings.customSource.value.isConfigured)

        settings.setCustomSource(CustomSourceConfig(provider = TransitApiProvider.KMB_LWB))
        settings.flushWrites()

        val reopened = DefaultSettingsRepository.create(store, writer)
        assertEquals(TransitApiProvider.KMB_LWB, reopened.customSource.value.provider)
        assertTrue(reopened.customSource.value.isConfigured)
    }

    @Test
    fun voiceAndVibrationAreIndependentAndPersistAllCombinations() = runTest {
        val store = MemoryPreferencesStore()
        val writer = SerialWriter(backgroundScope)
        val settings = DefaultSettingsRepository.create(store, writer)
        assertFalse(settings.voiceAlerts.value)
        assertTrue(settings.vibrationAlerts.value)
        for (voice in listOf(false, true)) for (vibration in listOf(false, true)) {
            settings.setVoiceAlerts(voice)
            settings.setVibrationAlerts(vibration)
            settings.flushWrites()
            val reopened = DefaultSettingsRepository.create(store, writer)
            assertEquals(voice, reopened.voiceAlerts.value)
            assertEquals(vibration, reopened.vibrationAlerts.value)
        }
    }

    @Test
    fun choosingNoneSurvivesReopeningWithoutAnotherSetupPrompt() = runTest {
        val store = MemoryPreferencesStore()
        val writer = SerialWriter(backgroundScope)
        val settings = DefaultSettingsRepository.create(store, writer)
        assertTrue(settings.customSource.value.needsSetup)
        settings.setCustomSource(CustomSourceConfig(setupCompleted = true))
        settings.flushWrites()
        val reopened = DefaultSettingsRepository.create(store, writer)
        assertFalse(reopened.customSource.value.needsSetup)
        assertFalse(reopened.customSource.value.isConfigured)
        assertEquals("", reopened.selectedCity.value.cityId)
    }

    @Test
    fun oldCityIsIgnoredAndNoneClearsAddressAndKey() = runTest {
        val store = MemoryPreferencesStore(TransitLocalSnapshot(selectedCityJson = "{\"cityId\":\"034\",\"cityName\":\"上海\"}"))
        val writer = SerialWriter(backgroundScope)
        val settings = DefaultSettingsRepository.create(store, writer)
        assertEquals("", settings.selectedCity.value.cityId)
        settings.setCustomSource(CustomSourceConfig("https://example.test", "secret", TransitApiProvider.RTBUS_COMPAT))
        settings.selectCity(TransitCity("api", "API"))
        settings.setCustomSource(CustomSourceConfig("https://old.test", "secret", TransitApiProvider.NONE, setupCompleted = true))
        settings.flushWrites()
        assertEquals(CustomSourceConfig(setupCompleted = true), settings.customSource.value)
        assertEquals("", settings.selectedCity.value.cityId)
    }

    @Test
    fun settingsSurviveReopeningAndClampInvalidValues() = runTest {
        val store = MemoryPreferencesStore()
        val writer = SerialWriter(backgroundScope)
        val first = DefaultSettingsRepository.create(store, writer)
        first.selectCity(TransitCity(cityId = "001", cityName = "北京"))
        first.setThemeMode(ThemeMode.Dark)
        first.setEngineMode(EngineMode.CUSTOM)
        first.setCustomSource(CustomSourceConfig("https://rtbus.example.test", "personal-key", TransitApiProvider.RTBUS_COMPAT))
        first.setAlertThresholdStops(-5)
        first.setShowTransitCodeButton(false)
        first.setFavoritesCurrentCityOnly(true)
        first.dismissFontScalePrompt()
        first.flushWrites()
        val reopened = DefaultSettingsRepository.create(store, writer)
        assertEquals("", reopened.selectedCity.value.cityName)
        assertEquals(ThemeMode.Dark, reopened.themeMode.value)
        assertEquals(EngineMode.CUSTOM, reopened.engineMode.value)
        assertEquals(CustomSourceConfig("https://rtbus.example.test", "personal-key", TransitApiProvider.RTBUS_COMPAT), reopened.customSource.value)
        assertEquals(AlertThreshold.MIN_STOPS, reopened.alertThresholdStops.value)
        assertFalse(reopened.showTransitCodeButton.value)
        assertTrue(reopened.favoritesCurrentCityOnly.value)
        assertTrue(reopened.fontScalePromptDismissed.value)
    }

    @Test
    fun malformedValuesFallBackToUsableDefaults() = runTest {
        val store = MemoryPreferencesStore(TransitLocalSnapshot(
            selectedCityJson = "{broken", engineMode = "unknown", themeColorsJson = "not json",
            alertThresholdStops = 99, uiMode = "unknown", themeMode = "unknown"
        ))
        val settings = DefaultSettingsRepository.create(store, SerialWriter(backgroundScope))
        assertEquals("", settings.selectedCity.value.cityName)
        assertEquals(EngineMode.CUSTOM, settings.engineMode.value)
        assertEquals(ThemeMode.System, settings.themeMode.value)
        assertEquals(AlertThreshold.MAX_STOPS, settings.alertThresholdStops.value)
    }

    @Test
    fun historyIsDeduplicatedBoundedAndPersistedUnderConcurrentEdits() = runTest {
        val store = MemoryPreferencesStore()
        val writer = SerialWriter(backgroundScope)
        val history = DefaultSearchHistoryRepository.create(store, writer)
        (1..30).map { launch { history.addSearchHistory("Line $it") } }.forEach { it.join() }
        history.addSearchHistory(" line 30 ")
        history.addSearchHistory("   ")
        assertEquals(20, history.searchHistory.value.size)
        assertEquals("line 30", history.searchHistory.value.first())
        assertEquals(1, history.searchHistory.value.count { it.equals("line 30", true) })
        val reopened = DefaultSearchHistoryRepository.create(store, writer)
        assertEquals(history.searchHistory.value, reopened.searchHistory.value)
        reopened.removeSearchHistory("LINE 30")
        assertEquals(19, store.snapshot.searchHistory.size)
        reopened.clearSearchHistory()
        assertTrue(DefaultSearchHistoryRepository.create(store, writer).searchHistory.value.isEmpty())
    }
}

private class MemoryPreferencesStore(var snapshot: TransitLocalSnapshot = TransitLocalSnapshot()) : TransitLocalStore {
    override suspend fun load() = snapshot
    override suspend fun saveSelectedCityJson(json: String) { snapshot = snapshot.copy(selectedCityJson = json) }
    override suspend fun saveEngineMode(name: String) { snapshot = snapshot.copy(engineMode = name) }
    override suspend fun saveCustomSourceJson(json: String) { snapshot = snapshot.copy(customSourceJson = json) }
    override suspend fun saveTransitCodeProvider(id: String) { snapshot = snapshot.copy(transitCodeProvider = id) }
    override suspend fun saveShowTransitCodeButton(enabled: Boolean) { snapshot = snapshot.copy(showTransitCodeButton = enabled) }
    override suspend fun saveVoiceAlerts(enabled: Boolean) { snapshot = snapshot.copy(voiceAlerts = enabled) }
    override suspend fun saveVibrationAlerts(enabled: Boolean) { snapshot = snapshot.copy(vibrationAlerts = enabled) }
    override suspend fun saveSortLinesByArrival(enabled: Boolean) { snapshot = snapshot.copy(sortLinesByArrival = enabled) }
    override suspend fun saveFavoritesCurrentCityOnly(enabled: Boolean) { snapshot = snapshot.copy(favoritesCurrentCityOnly = enabled) }
    override suspend fun saveBetaUpdates(enabled: Boolean) { snapshot = snapshot.copy(betaUpdates = enabled) }
    override suspend fun saveLiveNotificationEnabled(enabled: Boolean) { snapshot = snapshot.copy(liveNotificationEnabled = enabled) }
    override suspend fun saveShowOnLockScreen(enabled: Boolean) { snapshot = snapshot.copy(showOnLockScreen = enabled) }
    override suspend fun saveAlertThresholdStops(stops: Int) { snapshot = snapshot.copy(alertThresholdStops = stops) }
    override suspend fun saveUiMode(name: String) { snapshot = snapshot.copy(uiMode = name) }
    override suspend fun saveRailMode(name: String) { snapshot = snapshot.copy(railMode = name) }
    override suspend fun saveThemeMode(name: String) { snapshot = snapshot.copy(themeMode = name) }
    override suspend fun saveThemeColors(json: String) { snapshot = snapshot.copy(themeColorsJson = json) }
    override suspend fun saveFontScalePromptDismissed(dismissed: Boolean) { snapshot = snapshot.copy(fontScalePromptDismissed = dismissed) }
    override suspend fun saveSearchHistory(list: List<String>) { snapshot = snapshot.copy(searchHistory = list) }
    override suspend fun clearSearchHistory() { snapshot = snapshot.copy(searchHistory = emptyList()) }
}
