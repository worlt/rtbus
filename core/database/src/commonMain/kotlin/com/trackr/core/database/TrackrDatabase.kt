package com.trackr.core.database

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import com.trackr.core.database.dao.FavoriteGroupDao
import com.trackr.core.database.dao.FavoriteLineDao
import com.trackr.core.database.dao.FavoritesDao
import com.trackr.core.database.dao.LineStopsCacheDao
import com.trackr.core.database.dao.ReminderDao
import com.trackr.core.database.dao.RouteDao
import com.trackr.core.database.dao.SearchHistoryDao
import com.trackr.core.database.dao.StoreMetaDao
import com.trackr.core.database.entity.CandidateLineEntity
import com.trackr.core.database.entity.FavoriteGroupEntity
import com.trackr.core.database.entity.FavoriteItemEntity
import com.trackr.core.database.entity.FavoriteLineEntity
import com.trackr.core.database.entity.FavoriteStationEntity
import com.trackr.core.database.entity.LineStopsCacheEntity
import com.trackr.core.database.entity.ReminderEntity
import com.trackr.core.database.entity.RouteEntity
import com.trackr.core.database.entity.RouteLegEntity
import com.trackr.core.database.entity.SearchHistoryEntity
import com.trackr.core.database.entity.StoreMetaEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

@Database(
    entities = [
        FavoriteLineEntity::class,
        FavoriteGroupEntity::class,
        RouteEntity::class,
        RouteLegEntity::class,
        CandidateLineEntity::class,
        ReminderEntity::class,
        SearchHistoryEntity::class,
        LineStopsCacheEntity::class,
        StoreMetaEntity::class,
        FavoriteItemEntity::class,
        FavoriteStationEntity::class
    ],
    version = TrackrDatabase.VERSION,
    exportSchema = true
)
@ConstructedBy(TrackrDatabaseConstructor::class)
abstract class TrackrDatabase : RoomDatabase() {
    abstract fun favoriteLines(): FavoriteLineDao
    abstract fun favoriteGroups(): FavoriteGroupDao
    abstract fun favorites(): FavoritesDao
    abstract fun routes(): RouteDao
    abstract fun reminders(): ReminderDao
    abstract fun searchHistory(): SearchHistoryDao
    abstract fun lineStopsCache(): LineStopsCacheDao
    abstract fun storeMeta(): StoreMetaDao

    companion object {
        /** Android 上的库文件名（`databases/` 下），备份规则按这个名字写 */
        const val FILE_NAME = "trackr.db"

        const val VERSION = 5
    }
}

/** Room 编译器为每个平台生成 actual */
@Suppress("NO_ACTUAL_FOR_EXPECT", "KotlinNoActualForExpect")
expect object TrackrDatabaseConstructor : RoomDatabaseConstructor<TrackrDatabase> {
    override fun initialize(): TrackrDatabase
}

/** 各平台的 builder 统一收尾：加上全部迁移（不开 destructive fallback），查询跑在 IO 线程 */
fun RoomDatabase.Builder<TrackrDatabase>.buildTrackrDatabase(): TrackrDatabase =
    addMigrations(*TRACKR_MIGRATIONS)
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()
