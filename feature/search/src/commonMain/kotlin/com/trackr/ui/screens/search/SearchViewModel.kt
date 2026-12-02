package com.trackr.ui.screens.search

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.mutableStateOf
import com.trackr.core.data.repository.RealtimeRepository
import com.trackr.core.data.repository.SearchHistoryRepository
import com.trackr.core.data.repository.SettingsRepository
import com.trackr.core.model.TransitCity
import com.trackr.core.model.TransitSearchResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    /** 已选城市（搜索框提示文字、结果里的城市 id） */
    val currentCity: TransitCity = TransitCity(cityId = "", cityName = ""),
    /**
     * 最近一次 [SearchViewModel.updateSearchQuery] 收到的词，供「记进最近搜过」「切换数据源后重搜」用。
     *
     * 不要拿它当输入框的文字：它是 StateFlow 的快照，回写晚一拍，中文输入法组字期间会把正在组的字覆盖掉。
     * 输入框读 [SearchViewModel.queryText]（Compose 快照状态），由 `SearchScreen(queryText = …)` 传进去。
     */
    val searchQuery: String = "",
    val searchResult: TransitSearchResult? = null,
    val isSearching: Boolean = false,
    val searchHistory: List<String> = emptyList()
)

class SearchViewModel(
    private val settings: SettingsRepository,
    private val realtime: RealtimeRepository,
    private val searchHistoryRepository: SearchHistoryRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle()
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState(currentCity = settings.selectedCity.value))
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    /** 输入框的 Compose 快照状态。单独保存一份，避免中文输入法组字期间 StateFlow 快照回写导致丢字。 */
    var queryText: String by mutableStateOf("")
        private set

    private var searchJob: Job? = null
    private var searchGeneration = 0

    init {
        // 进程重建后恢复输入框文字，并按它重搜（结果不存，太大）
        val restoredQuery = savedStateHandle.get<String>(KEY_QUERY).orEmpty()
        if (restoredQuery.isNotEmpty()) updateSearchQuery(restoredQuery)

        viewModelScope.launch {
            settings.selectedCity.collect { city ->
                _uiState.update {
                    if (it.currentCity == city) it else it.copy(currentCity = city, searchResult = null)
                }
            }
        }

        // 观察搜索历史
        viewModelScope.launch {
            searchHistoryRepository.searchHistory.collect { history ->
                _uiState.update { it.copy(searchHistory = history) }
            }
        }

        // API 配置改变后，有关键词就用新接口重新搜索。
        // 跳过初值：恢复的词已由上面的启动逻辑搜索。
        // 和上一次的值比，不用 drop(1)：测试调度器下若在收集开始前就切换，drop(1) 会把新值当初值丢掉
        var lastSource = settings.customSource.value
        viewModelScope.launch {
            settings.customSource.collect { source ->
                if (source == lastSource) return@collect
                lastSource = source
                val currentQuery = _uiState.value.searchQuery
                if (currentQuery.isNotBlank()) {
                    updateSearchQuery(currentQuery)
                }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        queryText = query
        _uiState.update { it.copy(searchQuery = query) }
        savedStateHandle[KEY_QUERY] = query
        searchJob?.cancel()
        val generation = ++searchGeneration
        if (query.isBlank() || !settings.customSource.value.isConfigured) {
            _uiState.update { it.copy(searchResult = null, isSearching = false) }
            return
        }
        val source = settings.customSource.value
        searchJob = viewModelScope.launch {
            delay(SEARCH_DEBOUNCE_MS) // 300ms 防抖
            _uiState.update { it.copy(isSearching = true) }
            val city = settings.selectedCity.value.takeIf { it.cityId.isNotBlank() || it.cityName.isNotBlank() }
                ?: realtime.getSupportedCities().getOrNull()?.firstOrNull()
            coroutineContext.ensureActive()
            if (generation != searchGeneration || source != settings.customSource.value) return@launch
            if (city == null) {
                _uiState.update { it.copy(isSearching = false, searchResult = null) }
                return@launch
            }
            _uiState.update { it.copy(currentCity = city) }
            val res = realtime.search(
                city = city,
                keyword = query.trim(),
                userLat = null,
                userLng = null
            )
            coroutineContext.ensureActive()
            if (generation != searchGeneration || source != settings.customSource.value || query != queryText) return@launch
            _uiState.update {
                it.copy(
                    isSearching = false,
                    searchResult = res.getOrNull()
                )
            }
        }
    }

    fun addSearchHistory(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            searchHistoryRepository.addSearchHistory(query.trim())
        }
    }

    fun removeSearchHistory(query: String) {
        viewModelScope.launch {
            searchHistoryRepository.removeSearchHistory(query)
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            searchHistoryRepository.clearSearchHistory()
        }
    }

    override fun onCleared() {
        super.onCleared()
        searchJob?.cancel()
    }

    companion object {
        const val SEARCH_DEBOUNCE_MS = 300L

        /** [SavedStateHandle] 里输入框文字的 key */
        const val KEY_QUERY = "search_query"
    }
}
