package com.trackr.data.local

import android.app.Application
import android.content.res.XmlResourceParser
import androidx.test.core.app.ApplicationProvider
import com.trackr.R
import com.trackr.core.database.TrackrDatabase
import com.trackr.core.datastore.TrackrDataStoreFiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class BackupRulesTest {

    private data class Rule(val tag: String, val domain: String, val path: String)

    private val context: Application = ApplicationProvider.getApplicationContext()

    /** 读出一份规则 XML：section（cloud-backup / device-transfer / full-backup-content）-> 规则 */
    private fun readRules(resId: Int): Map<String, List<Rule>> {
        val parser: XmlResourceParser = context.resources.getXml(resId)
        val result = linkedMapOf<String, MutableList<Rule>>()
        var section = ""
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when (parser.name) {
                "full-backup-content", "cloud-backup", "device-transfer" -> {
                    section = parser.name
                    result.getOrPut(section) { mutableListOf() }
                }
                "include", "exclude" -> result.getValue(section) += Rule(
                    tag = parser.name,
                    domain = parser.getAttributeValue(null, "domain"),
                    path = parser.getAttributeValue(null, "path")
                )
            }
        }
        return result
    }

    private fun assertSection(name: String, rules: List<Rule>) {
        assertEquals(name, listOf(Rule("include", "database", TrackrDatabase.FILE_NAME)), rules)
    }

    @Test
    fun previousBackupRules_android11AndBelow() {
        val rules = readRules(R.xml.backup_rules)
        assertEquals(listOf("full-backup-content"), rules.keys.toList())
        assertSection("backup_rules", rules.getValue("full-backup-content"))
    }

    @Test
    fun dataExtractionRules_cloudAndDeviceTransfer() {
        val rules = readRules(R.xml.data_extraction_rules)
        assertEquals(listOf("cloud-backup", "device-transfer"), rules.keys.toList())
        assertSection("cloud-backup", rules.getValue("cloud-backup"))
        assertSection("device-transfer", rules.getValue("device-transfer"))
    }

    @Test
    fun allThreeSections_haveSameRules() {
        val previous = readRules(R.xml.backup_rules).getValue("full-backup-content").toSet()
        val extraction = readRules(R.xml.data_extraction_rules)
        assertEquals(previous, extraction.getValue("cloud-backup").toSet())
        assertEquals(previous, extraction.getValue("device-transfer").toSet())
    }

    @Test
    fun manifest_pointsAtBothRuleFiles() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:fullBackupContent=\"@xml/backup_rules\""))
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))
    }
}
