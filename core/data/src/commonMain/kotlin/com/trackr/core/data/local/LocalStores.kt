package com.trackr.core.data.local

import com.trackr.core.model.FavoriteGroup
import com.trackr.core.model.FavoriteItemRecord
import com.trackr.core.model.FavoriteStation
import com.trackr.core.model.FavoriteStationLine
import com.trackr.core.model.ScheduledReminder
import com.trackr.core.model.TransitGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class TransitLocalSnapshot(
    /** API 服务地区（TransitCity 的 JSON）。 */
    val selectedCityJson: String? = null,
    /** API 查询模式（`EngineMode` 的名字）。 */
    val engineMode: String? = null,
    /** JSON-encoded CustomSourceConfig; stored locally and never included in repository files. */
    val customSourceJson: String? = null,
    val transitCodeProvider: String? = null,
    /** 首页「乘车码」悬浮按钮显不显示；没存过为 null，按显示 */
    val showTransitCodeButton: Boolean? = null,

    val voiceAlerts: Boolean? = null,
    /** 到站提醒震动；没存过为 null，按开 */
    val vibrationAlerts: Boolean? = null,

    val sortLinesByArrival: Boolean? = null,

    val favoritesCurrentCityOnly: Boolean? = null,
    /** 检查更新也收测试版；没存过为 null，按关 */
    val betaUpdates: Boolean? = null,
    val liveNotificationEnabled: Boolean? = null,
    val showOnLockScreen: Boolean? = null,
    val alertThresholdStops: Int? = null,
    /** 界面模式（`UiMode` 的名字）；没存过为 null，按标准版 */
    val uiMode: String? = null,
    /** 走向条样式（`RailMode` 的名字）；没存过为 null，按横排 */
    val railMode: String? = null,
    /** 深浅色偏好（`ThemeMode` 的名字）；没存过为 null，按跟随系统 */
    val themeMode: String? = null,
    val themeColorsJson: String? = null,
    val fontScalePromptDismissed: Boolean? = null,
    val favorites: List<FavoriteStationLine> = emptyList(),
    val searchHistory: List<String> = emptyList()
)

/** TransitRepository 的设置与搜索历史存储。 */
interface TransitLocalStore {
    suspend fun load(): TransitLocalSnapshot
    suspend fun saveSelectedCityJson(json: String)
    suspend fun saveEngineMode(name: String)
    suspend fun saveCustomSourceJson(json: String)
    suspend fun saveTransitCodeProvider(id: String)
    suspend fun saveShowTransitCodeButton(enabled: Boolean)
    suspend fun saveVoiceAlerts(enabled: Boolean)
    suspend fun saveVibrationAlerts(enabled: Boolean)
    suspend fun saveSortLinesByArrival(enabled: Boolean)
    suspend fun saveFavoritesCurrentCityOnly(enabled: Boolean)
    suspend fun saveBetaUpdates(enabled: Boolean)
    suspend fun saveLiveNotificationEnabled(enabled: Boolean)
    suspend fun saveShowOnLockScreen(enabled: Boolean)
    suspend fun saveAlertThresholdStops(stops: Int)
    suspend fun saveUiMode(name: String)
    suspend fun saveRailMode(name: String)
    suspend fun saveThemeMode(name: String)
    suspend fun saveThemeColors(json: String)
    suspend fun saveFontScalePromptDismissed(dismissed: Boolean)
    suspend fun saveSearchHistory(list: List<String>)
    suspend fun clearSearchHistory()

    }

data class FavoritesSnapshot(
    val stops: List<FavoriteStationLine> = emptyList(),
    val routes: List<TransitGroup>? = null,
    val groups: List<FavoriteGroup>? = null,
    val items: List<FavoriteItemRecord>? = null,
    val groupsInitialized: Boolean = false,
    val stations: List<FavoriteStation> = emptyList()
)

/**
 * 一次写入。为 null 的部分不动，给了的整份替换；[itemUpdates] 只改（或补上）列出的那几行索引。
 * Room 在同一个事务内写入这些部分。
 *
 * 仓库保证：[stops]、[routes] 按合一顺序排好；[routes] 里每条的 `customGroupId` 和索引的分组一致。
 */
data class FavoritesWrite(
    val stops: List<FavoriteStationLine>? = null,
    val routes: List<TransitGroup>? = null,
    val groups: List<FavoriteGroup>? = null,
    val items: List<FavoriteItemRecord>? = null,
    val itemUpdates: List<FavoriteItemRecord> = emptyList(),

    val stations: List<FavoriteStation>? = null,
    /**
     * 顺手记下「分组建过了」（[FavoritesSnapshot.groupsInitialized]）。仓库每次写入都带上，
     * 所以 [groups] 写成空列表之后，下次启动读回来就知道那是用户删空的，不是没建过。
     */
    val markGroupsInitialized: Boolean = false
)

/** DefaultFavoritesRepository 的存储：收藏的车、路线、收藏的站、收藏分组、合一索引 */
interface FavoritesStore {
    suspend fun load(): FavoritesSnapshot
    suspend fun write(change: FavoritesWrite)
}

/** ScheduledReminderRepository 的存储 */
interface ReminderStore {
    /** 旧实现里 JSON 损坏时先备份原文再返回空列表 */
    suspend fun load(): List<ScheduledReminder>

    /** 整份写回；新实现保留每个提醒已记下的计划触发时刻 */
    suspend fun save(list: List<ScheduledReminder>)
}

/** 每个提醒上次安排的触发时刻（`reminder.lastScheduledTriggerAt`）。 */
interface ReminderScheduleStateStore {
    suspend fun loadAll(): Map<String, Long>
    suspend fun set(reminderId: String, triggerAtMillis: Long)
    suspend fun remove(reminderId: String)
}

/**
 * 按调用顺序串行执行写入，不阻塞调用方（给非挂起的 setter 用，效果同 SharedPreferences.apply()）。
 * Mutex 是先到先得的，[CoroutineStart.UNDISPATCHED] 保证在调用线程上就去排队，所以执行顺序 = 调用顺序。
 */
class SerialWriter(private val scope: CoroutineScope) {
    private val mutex = Mutex()

    fun enqueue(block: suspend () -> Unit): Job =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            mutex.withLock {

                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError(e)
                }
            }
        }

    /** 写入失败时的回调（默认什么都不做；Android 上接日志） */
    var onError: (Exception) -> Unit = {}

    /** 等之前排进来的写入都做完 */
    suspend fun flush() {
        mutex.withLock { }
    }
}
