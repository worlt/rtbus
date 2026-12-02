package com.trackr.feature.bus.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.trackr.core.data.repository.FavoritesRepository
import com.trackr.core.data.repository.RealtimeRepository
import com.trackr.core.data.repository.SettingsRepository
import com.trackr.core.data.repository.TrackingRepository
import com.trackr.core.domain.platform.Announcer
import com.trackr.core.domain.platform.NoAnnouncer
import com.trackr.core.domain.platform.ProcessMonotonicClock
import com.trackr.core.domain.platform.TrackingController
import com.trackr.core.domain.platform.TransitCodeLauncher
import com.trackr.core.model.FavoriteItem
import com.trackr.core.model.TransitCodeProvider
import com.trackr.ui.components.elder.TTS_UNAVAILABLE_MESSAGE
import com.trackr.ui.util.FixedDelayPollingStrategy
import com.trackr.ui.util.PollingCoordinator
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.concurrent.Volatile

import kotlinx.coroutines.CancellationException

/** 数据源驱动的公交首页：地区和线路只来自已配置 API，不使用设备定位。 */
class BusHomeViewModel(
    private val settings: SettingsRepository,
    private val favorites: FavoritesRepository,
    private val realtime: RealtimeRepository,
    private val trackingController: TrackingController,
    private val trackingRepository: TrackingRepository,
    private val transitCodeLauncher: TransitCodeLauncher,
    private val enableAutoPolling: Boolean = true,
    private val elapsedRealtimeMillis: () -> Long = { ProcessMonotonicClock.elapsedMillis() },
    private val announcer: Announcer = NoAnnouncer
) : ViewModel() {
    private val _uiState = MutableStateFlow(BusHomeUiState())
    val uiState: StateFlow<BusHomeUiState> = _uiState.asStateFlow()
    private inline fun edit(crossinline transform: (BusHomeUiState) -> BusHomeUiState) {
        _uiState.update { old -> BusHomeMapper.derive(old, transform(old)) }
    }
    @Volatile private var lastRealtimeRefreshAtMs = 0L
    private var catchUpPollJob: Job? = null
    private var refreshJob: Job? = null
    private var sourceGeneration = 0
    private var nextMessageId = 1L
    internal val pollingCoordinator = PollingCoordinator(
        scope = viewModelScope,
        strategy = FixedDelayPollingStrategy(POLLING_INTERVAL_MS),
        initialEnabled = enableAutoPolling
    ) { pollRealtimeOnce() }
    val isPollingActive: Boolean get() = pollingCoordinator.isPollingActive

    private suspend fun pollRealtimeOnce() {
        val source = settings.customSource.value
        val generation = sourceGeneration
        if (!source.isConfigured || _uiState.value.isRefreshing) return
        val result = realtime.refreshFavoritesRealtime()
        if (generation == sourceGeneration && source == settings.customSource.value) {
            edit { it.copy(favoritesRealtime = result.getOrNull() ?: it.favoritesRealtime) }
            lastRealtimeRefreshAtMs = elapsedRealtimeMillis()
        }
    }

    init {
        viewModelScope.launch {
            settings.customSource.collect { source ->
                sourceGeneration++
                refreshJob?.cancel()
                catchUpPollJob?.cancel()
                lastRealtimeRefreshAtMs = 0L
                edit { it.copy(
                    sourceConfigured = source.isConfigured,
                    sourceName = if (source.isConfigured) source.provider.displayName else "当前无数据源",
                    currentCity = BusHomeUiState.DEFAULT_CITY,
                    cityLines = emptyList(), favoritesRealtime = emptyMap(),
                    isRefreshing = false, isLoadingCityLines = false, sourceError = null
                ) }
                if (source.isConfigured) refresh()
            }
        }
        // 收藏的车（小组件 / 快捷方式的同步在应用级收集器里做，这里只显示）
        viewModelScope.launch {
            favorites.favorites.collect { favs ->
                edit { it.copy(favorites = favs) }
            }
        }

        // 收藏合一列表（车和路线排在一起）
        viewModelScope.launch {
            favorites.favoriteItems.collect { items ->
                edit { it.copy(favoriteItems = items) }
            }
        }

        viewModelScope.launch {
            favorites.favoriteStations
                .map { list -> list.map { it.id }.toSet() }
                .distinctUntilChanged()
                .drop(1)
                .collect { ids ->
                    if (ids.any { FavoriteItem.stationKey(it) !in _uiState.value.favoritesRealtime }) refreshFavoritesRealtime()
                }
        }

        // 收藏分组；选中的分组被删了就回到「全部」
        viewModelScope.launch {
            favorites.favoriteGroups.collect { groups ->
                edit { state ->
                    val selected = state.selectedGroupId?.takeIf { id -> groups.any { it.id == id } }
                    state.copy(favoriteGroups = groups, selectedGroupId = selected)
                }
            }
        }

        // 追踪：所有会话（可以同时追多项，首页一项一张卡）+ 主会话这一程的状态
        viewModelScope.launch {
            trackingRepository.sessions.collect { sessions ->
                edit { it.copy(trackingSessions = sessions) }
            }
        }
        viewModelScope.launch {
            trackingRepository.legState.collect { session ->
                edit { it.copy(activeTracking = session) }
            }
        }

        viewModelScope.launch {
            trackingRepository.expiredAlightingReminders.collect { expired ->
                val trip = listOf(expired.lineName, expired.stopName).filter { it.isNotBlank() }.joinToString(" · ")
                addMessage((if (trip.isEmpty()) "" else "$trip：") + "未能确认到站，已清除过期的下车提醒。")
            }
        }

        // 首页右下角的「乘车码」按钮显不显示（「我的」里的开关）
        viewModelScope.launch {
            settings.showTransitCodeButton.collect { visible ->
                edit { it.copy(showTransitCodeButton = visible) }
            }
        }

        viewModelScope.launch {
            settings.sortLinesByArrival.collect { enabled ->
                edit { it.copy(sortNearbyByArrival = enabled) }
            }
        }

        viewModelScope.launch {
            settings.favoritesCurrentCityOnly.collect { enabled ->
                edit { it.copy(favoritesCurrentCityOnly = enabled) }
            }
        }

    }

    fun onEvent(event: BusHomeEvent) {
        when (event) {
            BusHomeEvent.Refresh -> { trackingRepository.requestAlightingRefresh(); refresh() }
            is BusHomeEvent.SetFavoritesCurrentCityOnly -> settings.setFavoritesCurrentCityOnly(event.enabled)
            BusHomeEvent.ToggleFavoritesExpanded -> edit { it.copy(isFavoritesExpanded = !it.isFavoritesExpanded) }
            is BusHomeEvent.DeleteFavorite -> viewModelScope.launch {
                when (val item = _uiState.value.favoriteItems.firstOrNull { it.key == event.key }) {
                    is FavoriteItem.Stop -> favorites.removeFavorite(item.stop.id)
                    is FavoriteItem.Station -> favorites.removeStation(item.station.id)
                    is FavoriteItem.Route -> favorites.removeRoute(item.route.id)
                    null -> Unit
                }
            }
            is BusHomeEvent.StopTracking -> stopTracking(event.sessionId, event.watchLineId)
            is BusHomeEvent.SelectGroup -> selectGroup(event.groupId)
            BusHomeEvent.TransitCodeClicked -> onTransitCodeClicked()
            is BusHomeEvent.TransitCodeChosen -> onTransitCodeChosen(event.provider, event.saveAsDefault)
            BusHomeEvent.TransitCodeSheetDismissed -> edit { it.copy(isTransitCodeSheetOpen = false) }
            is BusHomeEvent.MessageShown -> onMessageShown(event.id)
            is BusHomeEvent.ReadAloud -> readAloud(event.text)
            else -> Unit // 导航和数据源编辑由 Route 处理
        }
    }

    private fun refreshFavoritesRealtime() {
        viewModelScope.launch { pollRealtimeOnce() }
    }

    fun refresh() {
        val source = settings.customSource.value
        if (!source.isConfigured) return
        refreshJob?.cancel()
        val generation = sourceGeneration
        refreshJob = viewModelScope.launch {
            edit { it.copy(isRefreshing = true, isLoadingCityLines = true, sourceError = null) }
            try {
                val city = realtime.getSupportedCities().getOrThrow().firstOrNull()
                    ?: error("数据源未返回服务地区，请检查 API 配置")
                if (generation != sourceGeneration || source != settings.customSource.value) return@launch
                settings.selectCity(city)
                val linesResult = realtime.listAllLines(city)
                coroutineContext.ensureActive()
                if (generation != sourceGeneration || source != settings.customSource.value) return@launch
                val favResult = realtime.refreshFavoritesRealtime()
                if (generation != sourceGeneration || source != settings.customSource.value) return@launch
                val lines = linesResult.getOrNull().orEmpty()
                    .sortedWith(compareBy({ Regex("^([0-9]+)").find(it.name)?.value?.toIntOrNull() ?: Int.MAX_VALUE }, { it.name }))
                    .mapNotNull { summary ->
                        val direction = summary.primaryDirection ?: return@mapNotNull null
                        CityLineUi(
                            key = direction.lineId, lineName = summary.name,
                            startStop = direction.startStop, endStop = direction.endStop,
                            isBidirectional = summary.directions.size > 1,
                            open = LineTarget(city.cityId, direction.lineId, 1, "", direction.source, summary.name)
                        )
                    }
                edit { it.copy(currentCity = city, cityLines = lines,
                    favoritesRealtime = favResult.getOrNull().orEmpty(),
                    sourceError = if (linesResult.isFailure) "数据源加载失败，请检查 API 配置后重试" else null) }
                lastRealtimeRefreshAtMs = elapsedRealtimeMillis()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (generation == sourceGeneration && source == settings.customSource.value) {
                    edit { it.copy(sourceError = "数据源加载失败，请检查 API 配置后重试") }
                }
            } finally {
                if (generation == sourceGeneration && source == settings.customSource.value) {
                    edit { it.copy(isRefreshing = false, isLoadingCityLines = false) }
                }
            }
        }
    }

    fun setPollingActive(active: Boolean) {
        val resuming = active && !pollingCoordinator.isPollingActive
        pollingCoordinator.setActive(active)
        if (!active) { catchUpPollJob?.cancel(); catchUpPollJob = null; return }
        if (resuming && lastRealtimeRefreshAtMs > 0L &&
            elapsedRealtimeMillis() - lastRealtimeRefreshAtMs >= POLLING_INTERVAL_MS && catchUpPollJob?.isActive != true
        ) catchUpPollJob = viewModelScope.launch { pollRealtimeOnce() }
    }
    fun pausePolling() = pollingCoordinator.pause()
    fun resumePolling() = pollingCoordinator.resume()

    fun selectGroup(groupId: String?) {
        edit { state ->
            val valid = groupId?.takeIf { id -> state.favoriteGroups.any { it.id == id } }
            state.copy(selectedGroupId = valid)
        }
    }

    /**
     * 一张追踪卡上的「结束」：只停这一项，别的追踪继续。
     * @param watchLineId 一起等里的哪一条线（只去掉这条）；null = 结束整份会话
     */
    fun stopTracking(sessionId: String, watchLineId: String? = null) {
        try {
            if (watchLineId != null) {
                trackingController.removeWatchLine(sessionId, watchLineId)
            } else {
                trackingController.stopTracking(sessionId)
            }
        } catch (_: Exception) {
        }
    }

    fun onTransitCodeClicked() {
        when (val provider = settings.preferredTransitCodeProvider.value) {
            TransitCodeProvider.ASK_ALWAYS -> edit { it.copy(isTransitCodeSheetOpen = true) }
            else -> transitCodeLauncher.open(provider)
        }
    }

    /** 在选择弹层里选了平台；勾了「以后都用这个」就记成默认 */
    fun onTransitCodeChosen(provider: TransitCodeProvider, saveAsDefault: Boolean) {
        edit { it.copy(isTransitCodeSheetOpen = false) }
        if (provider == TransitCodeProvider.ASK_ALWAYS) return
        if (saveAsDefault) {
            viewModelScope.launch { settings.setPreferredTransitCodeProvider(provider) }
        }
        // 打不开（没装）时 Android 实现自己会弹 Toast，这里不再重复提示
        transitCodeLauncher.open(provider)
    }

    fun onMessageShown(id: Long) {
        edit { state -> state.copy(userMessages = state.userMessages.filterNot { it.id == id }) }
    }

    private fun addMessage(text: String, elderText: String? = null) {
        val id = nextMessageId++
        edit { state -> state.copy(userMessages = state.userMessages + UserMessage(id, text, elderText)) }
    }

    /** 读一张卡片的到站；手机读不了时给一条提示 */
    private fun readAloud(text: String) {
        if (text.isBlank()) return
        viewModelScope.launch {
            if (!announcer.speak(text)) addMessage(TTS_UNAVAILABLE_MESSAGE)
        }
    }

    override fun onCleared() {
        pausePolling()
        super.onCleared()
    }
    companion object { const val POLLING_INTERVAL_MS = 30_000L }
}
