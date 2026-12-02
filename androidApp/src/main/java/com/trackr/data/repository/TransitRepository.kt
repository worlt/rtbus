package com.trackr.data.repository

import android.content.Context
import android.util.Log
import com.trackr.core.data.local.SerialWriter
import com.trackr.core.data.local.TransitLocalSnapshot
import com.trackr.core.data.local.TransitLocalStore
import com.trackr.core.data.provider.TransitProviderCoordinator
import com.trackr.core.data.repository.DefaultFavoritesRepository
import com.trackr.core.data.repository.DefaultRealtimeRepository
import com.trackr.core.data.repository.FavoritesRepository
import com.trackr.core.domain.platform.MonotonicClock
import com.trackr.core.domain.platform.ProcessMonotonicClock
import com.trackr.core.model.AlertThreshold
import com.trackr.core.model.BusLineDetail
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusLineSummary
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.EngineMode
import com.trackr.core.model.LineTimetable
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.TransitCity
import com.trackr.core.model.TransitCodeProvider
import com.trackr.core.model.TransitSearchResult
import com.trackr.core.model.RailMode
import com.trackr.core.model.ThemeColors
import com.trackr.core.model.ThemeMode
import com.trackr.core.model.UiMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class TransitRepository(
    private val context: Context,
    val coordinator: TransitProviderCoordinator,
    private val store: TransitLocalStore,
    /** 收藏合一仓库（应用里是唯一一份，RouteGroupRepository 也转调它） */
    private val favoritesRepository: DefaultFavoritesRepository,
    /** 写盘排队用的作用域（应用级）；测试可注入 */
    writeScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    /** 单调时钟，用于线路详情短缓存；测试可注入 */
    clock: MonotonicClock = ProcessMonotonicClock,
    /** 线路详情合并请求的执行作用域；测试可注入 */
    fetchScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : ITransitRepository, FavoritesRepository by favoritesRepository {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val writer = SerialWriter(writeScope).apply {
        onError = { Log.e(TAG, "Failed to persist transit settings", it) }
    }

    /** 搜索历史「读内存 -> 算新列表 -> 排队写盘」整体串行，并发调用也不会丢更新或乱序写盘 */
    private val libraryMutex = Mutex()

    private val initial: TransitLocalSnapshot = runBlocking { store.load() }

    private val _selectedCity = MutableStateFlow(loadInitialCity())
    override val selectedCity: StateFlow<TransitCity> = _selectedCity.asStateFlow()

    private val _engineMode = MutableStateFlow(loadInitialEngineMode())
    override val engineMode: StateFlow<EngineMode> = _engineMode.asStateFlow()
    private val _customSource = MutableStateFlow(
        initial.customSourceJson?.let { runCatching { json.decodeFromString<CustomSourceConfig>(it) }.getOrNull() }
            ?: CustomSourceConfig()
    )
    override val customSource: StateFlow<CustomSourceConfig> = _customSource.asStateFlow()

    private val _searchHistory = MutableStateFlow(initial.searchHistory)
    override val searchHistory: StateFlow<List<String>> = _searchHistory.asStateFlow()

    private val _preferredTransitCodeProvider = MutableStateFlow(TransitCodeProvider.fromId(initial.transitCodeProvider ?: TransitCodeProvider.ASK_ALWAYS.id))
    override val preferredTransitCodeProvider: StateFlow<TransitCodeProvider> = _preferredTransitCodeProvider.asStateFlow()

    private val _showTransitCodeButton = MutableStateFlow(initial.showTransitCodeButton ?: true)
    override val showTransitCodeButton: StateFlow<Boolean> = _showTransitCodeButton.asStateFlow()

    private val _voiceAlerts = MutableStateFlow(initial.voiceAlerts ?: false)
    override val voiceAlerts: StateFlow<Boolean> = _voiceAlerts.asStateFlow()
    private val _vibrationAlerts = MutableStateFlow(initial.vibrationAlerts ?: true)
    override val vibrationAlerts: StateFlow<Boolean> = _vibrationAlerts.asStateFlow()
    private val _sortLinesByArrival = MutableStateFlow(initial.sortLinesByArrival ?: false)
    override val sortLinesByArrival: StateFlow<Boolean> = _sortLinesByArrival.asStateFlow()
    private val _favoritesCurrentCityOnly = MutableStateFlow(initial.favoritesCurrentCityOnly ?: false)
    override val favoritesCurrentCityOnly: StateFlow<Boolean> = _favoritesCurrentCityOnly.asStateFlow()
    private val _betaUpdates = MutableStateFlow(initial.betaUpdates ?: false)
    override val betaUpdates: StateFlow<Boolean> = _betaUpdates.asStateFlow()


    private val _isLiveNotificationEnabled = MutableStateFlow(initial.liveNotificationEnabled ?: true)
    override val isLiveNotificationEnabled: StateFlow<Boolean> = _isLiveNotificationEnabled.asStateFlow()

    private val _showOnLockScreen = MutableStateFlow(initial.showOnLockScreen ?: true)
    override val showOnLockScreen: StateFlow<Boolean> = _showOnLockScreen.asStateFlow()

    private val _alertThresholdStops = MutableStateFlow(
        (initial.alertThresholdStops ?: AlertThreshold.DEFAULT_STOPS).coerceIn(AlertThreshold.MIN_STOPS, AlertThreshold.MAX_STOPS)
    )
    override val alertThresholdStops: StateFlow<Int> = _alertThresholdStops.asStateFlow()

    private val _uiMode = MutableStateFlow(UiMode.entries.firstOrNull { it.name == initial.uiMode } ?: UiMode.Standard)
    override val uiMode: StateFlow<UiMode> = _uiMode.asStateFlow()

    private val _railMode = MutableStateFlow(RailMode.entries.firstOrNull { it.name == initial.railMode } ?: RailMode.Horizontal)
    override val railMode: StateFlow<RailMode> = _railMode.asStateFlow()

    private val _themeColors = MutableStateFlow(
        initial.themeColorsJson?.let { runCatching { json.decodeFromString<ThemeColors>(it).normalized() }.getOrNull() } ?: ThemeColors()
    )
    override val themeColors: StateFlow<ThemeColors> = _themeColors.asStateFlow()

    private val _themeMode = MutableStateFlow(ThemeMode.entries.firstOrNull { it.name == initial.themeMode } ?: ThemeMode.System)
    override val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _fontScalePromptDismissed = MutableStateFlow(initial.fontScalePromptDismissed ?: false)
    override val fontScalePromptDismissed: StateFlow<Boolean> = _fontScalePromptDismissed.asStateFlow()

    private val realtime = DefaultRealtimeRepository(
        coordinator = coordinator,
        settings = this,
        favoritesRepository = favoritesRepository,
        searchHistory = this,
        clock = clock,
        fetchScope = fetchScope
    )

    private fun loadInitialCity(): TransitCity = TransitCity(cityId = "", cityName = "")



    override fun setLiveNotificationEnabled(enabled: Boolean) {
        _isLiveNotificationEnabled.value = enabled
        writer.enqueue { store.saveLiveNotificationEnabled(enabled) }
    }

    override fun setShowOnLockScreen(enabled: Boolean) {
        _showOnLockScreen.value = enabled
        writer.enqueue { store.saveShowOnLockScreen(enabled) }
    }

    override fun setShowTransitCodeButton(enabled: Boolean) {
        _showTransitCodeButton.value = enabled
        writer.enqueue { store.saveShowTransitCodeButton(enabled) }
    }

    override fun setVoiceAlerts(enabled: Boolean) {
        _voiceAlerts.value = enabled
        writer.enqueue { store.saveVoiceAlerts(enabled) }
    }

    override fun setVibrationAlerts(enabled: Boolean) {
        _vibrationAlerts.value = enabled
        writer.enqueue { store.saveVibrationAlerts(enabled) }
    }

    override fun setSortLinesByArrival(enabled: Boolean) {
        _sortLinesByArrival.value = enabled
        writer.enqueue { store.saveSortLinesByArrival(enabled) }
    }

    override fun setFavoritesCurrentCityOnly(enabled: Boolean) {
        _favoritesCurrentCityOnly.value = enabled
        writer.enqueue { store.saveFavoritesCurrentCityOnly(enabled) }
    }

    override fun setBetaUpdates(enabled: Boolean) {
        _betaUpdates.value = enabled
        writer.enqueue { store.saveBetaUpdates(enabled) }
    }

    override fun setAlertThresholdStops(stops: Int) {
        val clamped = stops.coerceIn(AlertThreshold.MIN_STOPS, AlertThreshold.MAX_STOPS)
        _alertThresholdStops.value = clamped
        writer.enqueue { store.saveAlertThresholdStops(clamped) }
    }

    override fun setUiMode(mode: UiMode) {
        _uiMode.value = mode
        writer.enqueue { store.saveUiMode(mode.name) }
    }

    override fun setRailMode(mode: RailMode) {
        _railMode.value = mode
        writer.enqueue { store.saveRailMode(mode.name) }
    }

    override fun setThemeColors(colors: ThemeColors) {
        val normalized = colors.normalized()
        _themeColors.value = normalized
        writer.enqueue { store.saveThemeColors(json.encodeToString(normalized)) }
    }

    override fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        writer.enqueue { store.saveThemeMode(mode.name) }
    }

    override fun dismissFontScalePrompt() {
        if (_fontScalePromptDismissed.value) return
        _fontScalePromptDismissed.value = true
        writer.enqueue { store.saveFontScalePromptDismissed(true) }
    }

    private fun loadInitialEngineMode(): EngineMode = EngineMode.CUSTOM

    override fun setEngineMode(mode: EngineMode) {
        _engineMode.value = EngineMode.CUSTOM
        writer.enqueue { store.saveEngineMode(EngineMode.CUSTOM.name) }
    }

    override fun setCustomSource(config: CustomSourceConfig) {
        val normalized = if (config.provider == TransitApiProvider.NONE) {
            CustomSourceConfig(setupCompleted = config.setupCompleted)
        } else config.copy(baseUrl = config.baseUrl.trim(), token = config.token.trim())
        if (normalized == _customSource.value) return
        _selectedCity.value = TransitCity(cityId = "", cityName = "")
        _customSource.value = normalized
        writer.enqueue { store.saveCustomSourceJson(json.encodeToString(normalized)) }
    }

    override suspend fun selectCity(city: TransitCity) {
        _selectedCity.value = city
    }

    override suspend fun getSupportedCities(forceRefresh: Boolean): Result<List<TransitCity>> =
        realtime.getSupportedCities(forceRefresh)

    override suspend fun getNearbyStops(
        city: TransitCity,
        wgsLat: Double,
        wgsLng: Double,
        limit: Int
    ): Result<List<NearbyStop>> = realtime.getNearbyStops(city, wgsLat, wgsLng, limit)

    override suspend fun getStopDetail(
        city: TransitCity,
        stopId: String?,
        stopName: String?,
        physicalStId: String?,
        namesakeStId: String?,
        stationLat: Double?,
        stationLng: Double?,
        userLat: Double?,
        userLng: Double?
    ): Result<List<NearbyStop>> = realtime.getStopDetail(
        city, stopId, stopName, physicalStId, namesakeStId, stationLat, stationLng, userLat, userLng
    )

    override suspend fun search(
        city: TransitCity,
        keyword: String,
        userLat: Double?,
        userLng: Double?
    ): Result<TransitSearchResult> = realtime.search(city, keyword, userLat, userLng)

    override suspend fun getLineDetail(
        city: TransitCity,
        lineId: String,
        targetOrder: Int?,
        stationId: String?,
        wgsLat: Double?,
        wgsLng: Double?,
        source: DataSourceType,
        lineNameHint: String,
        directionHint: Int
    ): Result<BusLineDetail> = realtime.getLineDetail(
        city, lineId, targetOrder, stationId, wgsLat, wgsLng, source, lineNameHint, directionHint
    )

    override suspend fun getTimetable(
        city: TransitCity,
        line: BusLineDirection,
        atTimeHHMM: String?
    ): Result<LineTimetable> = realtime.getTimetable(city, line, atTimeHHMM)

    override suspend fun refreshFavoritesRealtime(): Result<Map<String, NearbyStop>> =
        realtime.refreshFavoritesRealtime()

    override suspend fun listAllLines(city: TransitCity): Result<List<BusLineSummary>> =
        realtime.listAllLines(city)

    private suspend fun persistSearchHistory(list: List<String>) {
        writer.enqueue { store.saveSearchHistory(list) }.join()
    }

    override suspend fun addSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        libraryMutex.withLock { addSearchHistoryLocked(trimmed) }
    }

    private suspend fun addSearchHistoryLocked(trimmed: String) {
        val current = _searchHistory.value.toMutableList()
        current.removeAll { it.equals(trimmed, ignoreCase = true) }
        current.add(0, trimmed)
        val limited = if (current.size > MAX_SEARCH_HISTORY) current.take(MAX_SEARCH_HISTORY) else current
        _searchHistory.value = limited
        persistSearchHistory(limited)
    }

    override suspend fun removeSearchHistory(query: String) = libraryMutex.withLock {
        val trimmed = query.trim()
        val current = _searchHistory.value.toMutableList()
        val removed = current.removeAll { it.equals(trimmed, ignoreCase = true) }
        if (removed) {
            _searchHistory.value = current
            persistSearchHistory(current)
        }
    }

    override suspend fun clearSearchHistory() = libraryMutex.withLock {
        _searchHistory.value = emptyList()
        writer.enqueue { store.clearSearchHistory() }.join()
    }

    override suspend fun setPreferredTransitCodeProvider(provider: TransitCodeProvider) {
        _preferredTransitCodeProvider.value = provider
        writer.enqueue { store.saveTransitCodeProvider(provider.id) }.join()
    }

    /** 等排队的写盘做完（测试用） */
    suspend fun flushWrites() = writer.flush()

    companion object {
        private const val TAG = "TransitRepository"
        const val MAX_SEARCH_HISTORY = 20

        /** 线路详情短缓存时长（实现搬到了 [DefaultRealtimeRepository]） */
        const val LINE_DETAIL_CACHE_TTL_MS = DefaultRealtimeRepository.LINE_DETAIL_CACHE_TTL_MS
    }
}
