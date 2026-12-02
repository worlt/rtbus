package com.trackr.ui.screens.me

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.AnnotatedString
import com.trackr.core.designsystem.theme.TrackrTheme
import com.trackr.ui.components.source.CustomSourceDialog
import com.trackr.ui.components.source.DataSourceSetupDialog
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.TransitApiProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
// Robolectric #8460: custom w/h qualifiers loop when Dialog contains a TextField.
@Config(qualifiers = "zh-rCN")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CustomSourceDialogTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun firstLaunchCanChooseNoneWithoutEnteringAnApi() {
        var saved: CustomSourceConfig? = null
        compose.setContent { TrackrTheme { DataSourceSetupDialog(CustomSourceConfig()) { saved = it } } }
        compose.onNodeWithText("选择数据源").assertExists()
        compose.onNodeWithText("添加数据源").assertIsEnabled()
        compose.onNodeWithText("无").performClick()
        assertEquals(TransitApiProvider.NONE, saved?.provider)
        assertTrue(saved?.setupCompleted == true)
        assertTrue(saved?.isConfigured == false)
        assertTrue(saved?.needsSetup == false)
        captureDialog("first-choice-none.png")
    }

    @Test
    fun addingAKeylessSourceStartsWithNoPresetSource() {
        var saved: CustomSourceConfig? = null
        compose.setContent { TrackrTheme { DataSourceSetupDialog(CustomSourceConfig()) { saved = it } } }
        compose.onNodeWithText("添加数据源").performClick()
        compose.onNodeWithText("数据源：无").assertExists()
        captureDialog("source-default-none.png")
        compose.onNodeWithText("数据源：无").performClick()
        compose.onNodeWithText("九巴 / 龙运（免 Key）").performClick()
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[1].assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("")))
        compose.onNodeWithText("保存").assertIsEnabled().performClick()
        assertEquals(TransitApiProvider.KMB_LWB, saved?.provider)
        assertEquals(TransitApiProvider.KMB_LWB.defaultBaseUrl, saved?.normalizedBaseUrl)
        assertEquals("", saved?.token)
        assertTrue(saved?.isConfigured == true)
        captureDialog("source-kmb-no-key.png")
    }

    @Test
    fun newOfficialSourcesFillInUrlWithoutAskingForKeys() {
        var saved: CustomSourceConfig? = null
        compose.setContent { TrackrTheme {
            CustomSourceDialog(CustomSourceConfig(), { saved = it }, {})
        } }
        var previous = TransitApiProvider.NONE
        for (provider in listOf(TransitApiProvider.NLB, TransitApiProvider.GMB, TransitApiProvider.MTR_BUS, TransitApiProvider.TAIPEI_BUS)) {
            compose.onNodeWithText("数据源：${previous.displayName}").performClick()
            compose.onNodeWithText(provider.displayName).performClick()
            compose.onNodeWithText(provider.defaultBaseUrl).assertExists()
            compose.onNodeWithText("API Key / Bearer Token（可选）").assertDoesNotExist()
            compose.onNodeWithText("保存").assertIsEnabled().performClick()
            assertEquals(provider, saved?.provider)
            assertEquals(provider.defaultBaseUrl, saved?.normalizedBaseUrl)
            assertEquals("", saved?.token)
            previous = provider
        }
    }

    @Test
    fun choosingNoneRemovesTheExistingAddressAndToken() {
        var saved: CustomSourceConfig? = null
        compose.setContent { TrackrTheme {
            CustomSourceDialog(CustomSourceConfig("https://example.test", "secret", TransitApiProvider.RTBUS_COMPAT), { saved = it }, {})
        } }
        compose.onNodeWithText("数据源：自建 RTBus Provider").performClick()
        compose.onNodeWithText("无").performClick()
        compose.onNodeWithText("保存").performClick()
        assertEquals(CustomSourceConfig(setupCompleted = true), saved)
    }

    @Test
    fun cancelAddingReturnsToTheFirstChoice() {
        compose.setContent { TrackrTheme { DataSourceSetupDialog(CustomSourceConfig()) {} } }
        compose.onNodeWithText("添加数据源").performClick()
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("选择数据源").assertExists()
        compose.onNodeWithText("无").assertIsEnabled()
    }

    @Test
    fun customApiRequiresHttpsAndKeepsTheOptionalToken() {
        var saved: CustomSourceConfig? = null
        compose.setContent {
            TrackrTheme {
                CustomSourceDialog(CustomSourceConfig(), { saved = it }, {})
            }
        }
        compose.onNodeWithText("数据源：无").performClick()
        compose.onNodeWithText("自建 RTBus Provider").performClick()
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextReplacement("http://api.example.test/rtbus")
        compose.onNodeWithText("保存").assertIsNotEnabled()
        fields[0].performTextReplacement("https://api.example.test/rtbus")
        fields[1].performTextReplacement("test-token")
        compose.onNodeWithText("保存").assertIsEnabled().performClick()
        assertEquals(TransitApiProvider.RTBUS_COMPAT, saved?.provider)
        assertEquals("https://api.example.test/rtbus", saved?.baseUrl)
        assertEquals("test-token", saved?.token)
    }

    private fun captureDialog(name: String) {
        System.getenv("RTBUS_SCREENSHOT_DIR")?.let { directory ->
            val file = java.io.File(directory, name)
            file.parentFile?.mkdirs()
            file.outputStream().use {
                compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
                    .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }
}
