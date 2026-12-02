package com.trackr.core.data

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import com.trackr.core.database.TrackrDatabase
import com.trackr.core.database.TrackrDatabaseConstructor
import com.trackr.core.database.buildTrackrDatabase
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
class TrackrDatabaseMigrationTest {
    @Test fun regionColumnNormalizationPreservesEveryTableAndValue() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val file = context.getDatabasePath("schema-normalization-test.db")
        context.deleteDatabase(file.name)
        file.parentFile!!.mkdirs()
        val relative = "com.trackr.core.database.TrackrDatabase/5.json"
        val schema = listOf(File("../database/schemas/$relative"), File("core/database/schemas/$relative"))
            .first { it.exists() }.readText()
        val entities = JSONObject(schema).getJSONObject("database").getJSONArray("entities")
        val tables = (0 until entities.length()).map { entities.getJSONObject(it) }
        val affected = setOf("favorite_line", "favorite_station", "route_candidate_line", "reminder")
        SQLiteDatabase.openOrCreateDatabase(file, null).use { sql ->
            for (entity in tables) {
                val name = entity.getString("tableName")
                val create = entity.getString("createSql").replace("\${TABLE_NAME}", name)
                    .replace("`adcode`", "`regionCityCode`")
                sql.execSQL(create)
                val indices = entity.optJSONArray("indices") ?: org.json.JSONArray()
                for (i in 0 until indices.length()) sql.execSQL(indices.getJSONObject(i).getString("createSql").replace("\${TABLE_NAME}", name))
                val fields = entity.getJSONArray("fields")
                val row = ContentValues()
                for (i in 0 until fields.length()) {
                    val field = fields.getJSONObject(i)
                    val column = field.getString("columnName").let { if (it == "adcode") "regionCityCode" else it }
                    when {
                        column == "regionCityCode" -> row.put(column, "810000")
                        column in setOf("id", "routeId", "refId") -> row.put(column, "record")
                        column in setOf("source", "dataSourceType") -> row.put(column, "CUSTOM")
                        field.getString("affinity") == "TEXT" -> row.put(column, "")
                        else -> row.put(column, 0)
                    }
                }
                sql.insertOrThrow(name, null, row)
            }
            sql.version = 4
        }
        val db = Room.databaseBuilder<TrackrDatabase>(context, file.absolutePath, factory = { TrackrDatabaseConstructor.initialize() }).buildTrackrDatabase()
        try { assertEquals(1, db.favoriteLines().getAll().size) } finally { db.close() }
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { sql ->
            assertEquals(5, sql.version)
            for (entity in tables) {
                val table = entity.getString("tableName")
                sql.rawQuery("SELECT COUNT(*) FROM `$table`", null).use { assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0)) }
                if (table in affected) sql.rawQuery("SELECT adcode FROM `$table`", null).use {
                    assertTrue(it.moveToFirst()); assertEquals("810000", it.getString(0))
                }
            }
        }
        context.deleteDatabase(file.name)
    }
}
