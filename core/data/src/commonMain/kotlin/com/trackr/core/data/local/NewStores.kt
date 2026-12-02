package com.trackr.core.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.trackr.core.database.TrackrDatabase
import com.trackr.core.database.entity.SearchHistoryEntity
import com.trackr.core.datastore.SettingsKeys
import com.trackr.core.model.ScheduledReminder
import kotlinx.coroutines.flow.first

class RoomDataStoreTransitStore(
    private val db: TrackrDatabase,
    private val settings: DataStore<Preferences>
) : TransitLocalStore {

    override suspend fun load(): TransitLocalSnapshot {
        val prefs = settings.data.first()
        return TransitLocalSnapshot(
            selectedCityJson = prefs[SettingsKeys.SELECTED_CITY_JSON],
            engineMode = prefs[SettingsKeys.ENGINE_MODE],
            customSourceJson = prefs[SettingsKeys.CUSTOM_SOURCE_JSON],
            transitCodeProvider = prefs[SettingsKeys.PREFERRED_TRANSIT_CODE_PROVIDER],
            showTransitCodeButton = prefs[SettingsKeys.SHOW_TRANSIT_CODE_BUTTON],
            voiceAlerts = prefs[SettingsKeys.VOICE_ALERTS],
            vibrationAlerts = prefs[SettingsKeys.VIBRATION_ALERTS],
            sortLinesByArrival = prefs[SettingsKeys.SORT_LINES_BY_ARRIVAL],
            favoritesCurrentCityOnly = prefs[SettingsKeys.FAVORITES_CURRENT_CITY_ONLY],
            betaUpdates = prefs[SettingsKeys.BETA_UPDATES],
            liveNotificationEnabled = prefs[SettingsKeys.LIVE_NOTIFICATION_ENABLED],
            showOnLockScreen = prefs[SettingsKeys.SHOW_ON_LOCK_SCREEN],
            alertThresholdStops = prefs[SettingsKeys.ALERT_THRESHOLD_STOPS],
            uiMode = prefs[SettingsKeys.UI_MODE],
            railMode = prefs[SettingsKeys.RAIL_MODE],
            themeMode = prefs[SettingsKeys.THEME_MODE],
            themeColorsJson = prefs[SettingsKeys.THEME_COLORS],
            fontScalePromptDismissed = prefs[SettingsKeys.FONT_SCALE_PROMPT_DISMISSED],
            searchHistory = db.searchHistory().getAll().map { it.query }
        )
    }

    override suspend fun saveSelectedCityJson(json: String) {
        settings.edit { it[SettingsKeys.SELECTED_CITY_JSON] = json }
    }

    override suspend fun saveEngineMode(name: String) {
        settings.edit { it[SettingsKeys.ENGINE_MODE] = name }
    }

    override suspend fun saveCustomSourceJson(json: String) {
        settings.edit { it[SettingsKeys.CUSTOM_SOURCE_JSON] = json }
    }

    override suspend fun saveTransitCodeProvider(id: String) {
        settings.edit { it[SettingsKeys.PREFERRED_TRANSIT_CODE_PROVIDER] = id }
    }



    override suspend fun saveShowTransitCodeButton(enabled: Boolean) {
        settings.edit { it[SettingsKeys.SHOW_TRANSIT_CODE_BUTTON] = enabled }
    }

    override suspend fun saveVoiceAlerts(enabled: Boolean) {
        settings.edit { it[SettingsKeys.VOICE_ALERTS] = enabled }
    }

    override suspend fun saveVibrationAlerts(enabled: Boolean) {
        settings.edit { it[SettingsKeys.VIBRATION_ALERTS] = enabled }
    }

    override suspend fun saveSortLinesByArrival(enabled: Boolean) {
        settings.edit { it[SettingsKeys.SORT_LINES_BY_ARRIVAL] = enabled }
    }

    override suspend fun saveFavoritesCurrentCityOnly(enabled: Boolean) {
        settings.edit { it[SettingsKeys.FAVORITES_CURRENT_CITY_ONLY] = enabled }
    }

    override suspend fun saveBetaUpdates(enabled: Boolean) {
        settings.edit { it[SettingsKeys.BETA_UPDATES] = enabled }
    }
    override suspend fun saveLiveNotificationEnabled(enabled: Boolean) {
        settings.edit { it[SettingsKeys.LIVE_NOTIFICATION_ENABLED] = enabled }
    }

    override suspend fun saveShowOnLockScreen(enabled: Boolean) {
        settings.edit { it[SettingsKeys.SHOW_ON_LOCK_SCREEN] = enabled }
    }

    override suspend fun saveAlertThresholdStops(stops: Int) {
        settings.edit { it[SettingsKeys.ALERT_THRESHOLD_STOPS] = stops }
    }

    override suspend fun saveUiMode(name: String) {
        settings.edit { it[SettingsKeys.UI_MODE] = name }
    }

    override suspend fun saveRailMode(name: String) {
        settings.edit { it[SettingsKeys.RAIL_MODE] = name }
    }

    override suspend fun saveThemeColors(json: String) {
        settings.edit { it[SettingsKeys.THEME_COLORS] = json }
    }

    override suspend fun saveThemeMode(name: String) {
        settings.edit { it[SettingsKeys.THEME_MODE] = name }
    }

    override suspend fun saveFontScalePromptDismissed(dismissed: Boolean) {
        settings.edit { it[SettingsKeys.FONT_SCALE_PROMPT_DISMISSED] = dismissed }
    }

    override suspend fun saveSearchHistory(list: List<String>) {

        db.searchHistory().replaceAll(list.distinct().mapIndexed { index, query -> SearchHistoryEntity(query, index) })
    }

    override suspend fun clearSearchHistory() {
        db.searchHistory().deleteAll()
    }

}

class RoomFavoritesStore(private val db: TrackrDatabase) : FavoritesStore {

    override suspend fun load(): FavoritesSnapshot {
        val rows = db.favorites().loadAll()
        return FavoritesSnapshot(
            stops = rows.stops.map { it.toModel() },
            routes = if (rows.routes.isEmpty()) null else rows.routes.map { it.toModel() },
            groups = if (rows.groups.isEmpty()) null else rows.groups.map { it.toModel() },
            items = if (rows.items.isEmpty()) null else rows.items.mapNotNull { it.toRecordOrNull() },
            groupsInitialized = rows.groupsInitialized,
            stations = rows.stations.map { it.toModel() }
        )
    }

    override suspend fun write(change: FavoritesWrite) {
        db.favorites().write(
            stops = change.stops?.mapIndexed { index, item -> item.toEntity(index) },
            routes = change.routes?.mapIndexed { index, route -> route.toRows(index) },
            groups = change.groups?.mapIndexed { index, group -> group.toEntity(index) },
            items = change.items?.map { it.toEntity() },
            itemUpdates = change.itemUpdates.map { it.toEntity() },
            stations = change.stations?.mapIndexed { index, station -> station.toEntity(index) },
            markGroupsInitialized = change.markGroupsInitialized
        )
    }
}

/** 定时提醒（reminder 表）；改列表时保留 lastScheduledTriggerAt */
class RoomReminderStore(private val db: TrackrDatabase) : ReminderStore {

    override suspend fun load(): List<ScheduledReminder> = db.reminders().getAll().map { it.toModel() }

    override suspend fun save(list: List<ScheduledReminder>) {
        db.reminders().replaceAllKeepingTriggers(list.mapIndexed { index, reminder -> reminder.toEntity(index) })
    }
}

/**
 * 计划触发时刻存在 `reminder.lastScheduledTriggerAt`。
 * 提醒行还不存在时（理论上不会：仓库先写提醒、再排闹钟）这次记录会被丢掉，效果等同「没记过」，开机时照常重排。
 */
class RoomReminderScheduleStateStore(private val db: TrackrDatabase) : ReminderScheduleStateStore {

    override suspend fun loadAll(): Map<String, Long> =
        db.reminders().getTriggers().mapNotNull { row -> row.lastScheduledTriggerAt?.let { row.id to it } }.toMap()

    override suspend fun set(reminderId: String, triggerAtMillis: Long) {
        db.reminders().setLastScheduledTriggerAt(reminderId, triggerAtMillis)
    }

    override suspend fun remove(reminderId: String) {
        db.reminders().setLastScheduledTriggerAt(reminderId, null)
    }
}
