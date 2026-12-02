package com.trackr.deeplink

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import com.trackr.MainActivity
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.FavoriteStationLine
import com.trackr.core.model.TransitCodeProvider
import com.trackr.core.navigation.ScreenKey
import com.trackr.core.navigation.deeplink.DeepLink
import com.trackr.core.navigation.deeplink.DeepLinkUris
import com.trackr.widget.BusStopWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class DeepLinkIntentsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private val line49 = ScreenKey.LineDetail(
        cityId = "034",
        lineId = "line_49",
        targetOrder = 4,
        stopId = "stop_004",
        source = DataSourceType.KMB,
        lineName = "49路"
    )
    private val line49Stack = DeepLink.Stack(ScreenKey.Home, listOf(line49))



    @Test
    fun trackrLink_inData_isParsed() {
        val intent = DeepLinkIntents.activityIntent(
            context,
            DeepLinkUris.line("034", "line_49", DataSourceType.KMB, "stop_004", 4, "49路")
        )
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals(line49Stack, DeepLinkIntents.parse(intent))
    }







    @Test
    fun consume_clearsLinkSoTheSameIntentDoesNotReplay() {
        val fresh = DeepLinkIntents.activityIntent(context, DeepLinkUris.route("g1"))
        DeepLinkIntents.consume(fresh)
        assertNull(fresh.data)
        assertNull(DeepLinkIntents.parse(fresh))


    }

    @Test
    fun consume_leavesNonTrackrDataAlone() {
        val launcher = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/x"))
        DeepLinkIntents.consume(launcher)
        assertEquals("https://example.com/x", launcher.dataString)
    }

    @Test
    fun foreignOrBadIntents_areIgnored() {
        listOf(
            null,
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/line/034/L1")),
            Intent(Intent.ACTION_VIEW, Uri.parse("trackr://unknown/x")),
            Intent(Intent.ACTION_VIEW, Uri.parse("trackr://line/034/L1%0A")),
            // 别的 App 塞了类型不对的 extra：读不到当没有
            Intent().putExtra("extra_city_id", 34).putExtra("extra_line_id", 49),
        ).forEach { intent -> assertNull(DeepLinkIntents.parse(intent)) }
    }

    @Test
    fun dynamicShortcuts_sendTrackrLineLinks() {
        val favorite = FavoriteStationLine(
            id = "fav_1",
            cityId = "034",
            cityName = "上海",
            lineId = "line_49",
            lineName = "49路",
            startStop = "起点",
            endStop = "终点",
            targetStopId = "stop_004",
            targetStopName = "人民广场",
            targetOrder = 4,
            source = DataSourceType.KMB
        )

        BusStopWidgetProvider.updateDynamicShortcuts(context, listOf(favorite))

        val shortcut = ShortcutManagerCompat.getDynamicShortcuts(context).single()
        val intent = shortcut.intent
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertNull("不再带旧 extra", intent.getStringExtra("extra_city_id"))
        assertEquals(line49Stack, DeepLinkIntents.parse(intent))
    }
}
