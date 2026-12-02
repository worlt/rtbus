package com.trackr.ui.screens.me

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.trackr.core.designsystem.theme.TrackrTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "zh-rCN-w360dp-h800dp")
class MeSettingsContentsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun settingsContainApiConfigurationWithoutFileBackupActions() {
        compose.setContent { TrackrTheme { MeScreen(MeUiState(), {}) } }
        compose.onNodeWithText("公交数据源 API").assertExists()
        compose.onNodeWithText("收藏备份").assertDoesNotExist()
        compose.onNodeWithText("导出收藏").assertDoesNotExist()
        compose.onNodeWithText("导入收藏").assertDoesNotExist()
        compose.onNodeWithTag("me_settings_list").performScrollToNode(hasText("关于"))
        compose.onNodeWithText("关于").assertIsDisplayed()
    }
}
