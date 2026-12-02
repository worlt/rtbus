package com.trackr.core.database

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/** 规范地区编码列名，保留行、关联与字段值；使用最低支持平台可执行的 SQL。 */
val MIGRATION_4_5: Migration = object : Migration(4, 5) {
    private val schemas = mapOf(
        "favorite_line" to
            "CREATE TABLE IF NOT EXISTS `__TABLE__` (`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `cityId` TEXT NOT NULL, `cityName` TEXT NOT NULL, `lineId` TEXT NOT NULL, `lineName` TEXT NOT NULL, `lineNo` TEXT NOT NULL, `direction` INTEGER NOT NULL, `startStop` TEXT NOT NULL, `endStop` TEXT NOT NULL, `targetStopId` TEXT NOT NULL, `targetStopName` TEXT NOT NULL, `targetOrder` INTEGER NOT NULL, `totalStops` INTEGER NOT NULL, `wgsLat` REAL NOT NULL, `wgsLng` REAL NOT NULL, `source` TEXT NOT NULL, `adcode` TEXT NOT NULL, `addedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        "route_candidate_line" to
            "CREATE TABLE IF NOT EXISTS `__TABLE__` (`routeId` TEXT NOT NULL, `legPosition` INTEGER NOT NULL, `position` INTEGER NOT NULL, `cityId` TEXT NOT NULL, `cityName` TEXT NOT NULL, `lineId` TEXT NOT NULL, `lineName` TEXT NOT NULL, `source` TEXT NOT NULL, `direction` INTEGER NOT NULL, `fromStopOrder` INTEGER NOT NULL, `toStopOrder` INTEGER NOT NULL, `startStopName` TEXT NOT NULL, `endStopName` TEXT NOT NULL, `adcode` TEXT, PRIMARY KEY(`routeId`, `legPosition`, `position`), FOREIGN KEY(`routeId`, `legPosition`) REFERENCES `route_leg`(`routeId`, `position`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        "reminder" to
            "CREATE TABLE IF NOT EXISTS `__TABLE__` (`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, `hour` INTEGER NOT NULL, `minute` INTEGER NOT NULL, `daysOfWeek` TEXT NOT NULL, `cityId` TEXT NOT NULL, `cityName` TEXT NOT NULL, `lineId` TEXT NOT NULL, `lineName` TEXT NOT NULL, `direction` INTEGER NOT NULL, `endStopName` TEXT NOT NULL, `targetStopId` TEXT NOT NULL, `targetStopName` TEXT NOT NULL, `targetOrder` INTEGER NOT NULL, `totalStops` INTEGER NOT NULL, `dataSourceType` TEXT NOT NULL, `adcode` TEXT, `autoStartLiveTracking` INTEGER NOT NULL, `lastScheduledTriggerAt` INTEGER, PRIMARY KEY(`id`))",
        "favorite_station" to
            "CREATE TABLE IF NOT EXISTS `__TABLE__` (`id` TEXT NOT NULL, `position` INTEGER NOT NULL, `cityId` TEXT NOT NULL, `cityName` TEXT NOT NULL, `stopName` TEXT NOT NULL, `stopId` TEXT NOT NULL, `physicalStId` TEXT NOT NULL, `namesakeStId` TEXT NOT NULL, `platformLabel` TEXT NOT NULL, `wgsLat` REAL NOT NULL, `wgsLng` REAL NOT NULL, `source` TEXT NOT NULL, `adcode` TEXT NOT NULL, `addedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))"
    )

    override fun migrate(connection: SQLiteConnection) {
        for ((table, schema) in schemas) {
            val columns = mutableListOf<String>()
            connection.prepare("PRAGMA table_info(`$table`)").use { statement ->
                while (statement.step()) columns += statement.getText(1)
            }
            if ("adcode" in columns) continue
            val regionColumn = columns.single { it.endsWith("CityCode", ignoreCase = true) }
            val temporary = "${table}_normalized"
            fun quoted(name: String) = "`${name.replace("`", "``")}`"
            val targetColumns = columns.joinToString(",") { quoted(if (it == regionColumn) "adcode" else it) }
            val sourceColumns = columns.joinToString(",") { quoted(it) }
            connection.execSQL(schema.replace("__TABLE__", temporary))
            connection.execSQL("INSERT INTO `$temporary` ($targetColumns) SELECT $sourceColumns FROM `$table`")
            connection.execSQL("DROP TABLE `$table`")
            connection.execSQL("ALTER TABLE `$temporary` RENAME TO `$table`")
        }
    }
}

val TRACKR_MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_4_5)
