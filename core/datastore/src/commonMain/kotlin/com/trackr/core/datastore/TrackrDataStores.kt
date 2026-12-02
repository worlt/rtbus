package com.trackr.core.datastore

import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Storage
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import okio.FileSystem
import okio.Path.Companion.toPath

object TrackrDataStoreFiles {
    const val DIRECTORY = "datastore"
    const val SETTINGS = "trackr_settings.preferences_pb"
    /** 当前追踪会话的持久化文件。 */
    const val TRACKING_SESSION = "tracking_session.json"
}

/**
 * `trackr_settings` 的设置键。
 */
object SettingsKeys {
    val SELECTED_CITY_JSON = stringPreferencesKey("selected_city_json")
    val ENGINE_MODE = stringPreferencesKey("engine_mode")
    val CUSTOM_SOURCE_JSON = stringPreferencesKey("custom_source_json")
    val PREFERRED_TRANSIT_CODE_PROVIDER = stringPreferencesKey("preferred_transit_code_provider")

    /** 首页右下角的「乘车码」悬浮按钮（用 NFC 刷卡的关掉，免得挡住列表）；没有 = 显示 */
    val SHOW_TRANSIT_CODE_BUTTON = booleanPreferencesKey("show_transit_code_button")
    val LIVE_NOTIFICATION_ENABLED = booleanPreferencesKey("is_live_notification_enabled")

    val SHOW_ON_LOCK_SCREEN = booleanPreferencesKey("show_on_lock_screen")

    val ALERT_THRESHOLD_STOPS = intPreferencesKey("alert_threshold_stops")

    val VOICE_ALERTS = booleanPreferencesKey("voice_alerts")
    /** 到站提醒震动；没有 = 开 */
    val VIBRATION_ALERTS = booleanPreferencesKey("vibration_alerts")
    val SORT_LINES_BY_ARRIVAL = booleanPreferencesKey("sort_lines_by_arrival")

    val FAVORITES_CURRENT_CITY_ONLY = booleanPreferencesKey("favorites_current_city_only")

    /** 检查更新也收测试版（beta 通道）；没有 = 关 */
    val BETA_UPDATES = booleanPreferencesKey("beta_updates")

    val UI_MODE = stringPreferencesKey("ui_mode")

    /** 线路详情走向条样式（`RailMode` 的名字）；没有或认不出 = 横排 */
    val RAIL_MODE = stringPreferencesKey("rail_mode")

    /** 深浅色偏好（`ThemeMode` 的名字）；没有或认不出 = 跟随系统 */
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val THEME_COLORS = stringPreferencesKey("theme_colors")

    val FONT_SCALE_PROMPT_DISMISSED = booleanPreferencesKey("font_scale_prompt_dismissed")

}

/** 各平台的系统文件系统（Android / iOS 都是 FileSystem.SYSTEM） */
expect fun systemFileSystem(): FileSystem

fun createPreferencesDataStore(
    path: String,
    scope: CoroutineScope,
    migrations: List<DataMigration<Preferences>> = emptyList()
): DataStore<Preferences> = createPreferencesDataStore(path, scope, migrations, storage = null)

/** Host tests may supply Android-compatible atomic replacement without duplicating recovery logic. */
internal fun createPreferencesDataStore(
    path: String,
    scope: CoroutineScope,
    migrations: List<DataMigration<Preferences>>,
    storage: Storage<Preferences>?
): DataStore<Preferences> {
    val corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
    return if (storage == null) {
        // Keep the platform's default storage in production (FileStorage on Android).
        PreferenceDataStoreFactory.createWithPath(
            corruptionHandler = corruptionHandler,
            migrations = migrations,
            scope = scope,
            produceFile = { path.toPath() }
        )
    } else {
        PreferenceDataStoreFactory.create(
            storage = storage,
            corruptionHandler = corruptionHandler,
            migrations = migrations,
            scope = scope
        )
    }
}

/** 建追踪会话的 DataStore（JSON 数组，没有会话时是空列表） */
fun createTrackingSessionDataStore(
    path: String,
    scope: CoroutineScope
): DataStore<List<com.trackr.core.model.TrackingSession>> = DataStoreFactory.create(
    storage = OkioStorage(
        fileSystem = systemFileSystem(),
        serializer = TrackingSessionSerializer,
        producePath = { path.toPath() }
    ),
    corruptionHandler = ReplaceFileCorruptionHandler { emptyList() },
    scope = scope
)
