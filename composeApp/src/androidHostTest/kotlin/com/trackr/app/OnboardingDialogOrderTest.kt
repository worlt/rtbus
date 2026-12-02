package com.trackr.app

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.FontScale
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.trackr.core.designsystem.theme.TrackrTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class OnboardingDialogOrderTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val fontPrompt = "字太小看不清？"
    private val disclosure = "位置信息权限说明"

    private fun grant(vararg permissions: String) {
        shadowOf(composeTestRule.activity.application).grantPermissions(*permissions)
    }

    private fun setContent() {
        composeTestRule.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.FontScale(1.5f)) {
                TrackrTheme {
                    PermissionOnboarding {
                        FontScalePrompt(dismissed = false, onEnableElder = {}, onDismiss = {})
                    }
                }
            }
        }
        composeTestRule.waitForIdle()
    }

    /** 把最近一次系统权限申请的结果交回去（Robolectric 不会自己弹系统窗） */
    private fun answerPermissionRequest(granted: Boolean) {
        val request = shadowOf(composeTestRule.activity).lastRequestedPermission
        assertNotNull("应该已经发出系统权限申请", request)
        val results = IntArray(request.requestedPermissions.size) {
            if (granted) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        }
        composeTestRule.runOnIdle {
            composeTestRule.activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, results)
        }
        composeTestRule.waitForIdle()
    }

    @Test
    fun notificationPermissionGrantedShowsFontPromptWithoutLocationDisclosure() {
        grant(Manifest.permission.POST_NOTIFICATIONS)
        setContent()
        composeTestRule.onNodeWithText(disclosure).assertDoesNotExist()
        composeTestRule.onNodeWithText(fontPrompt).assertExists()
    }

    @Test
    fun onlyNotificationPermissionIsRequestedAndFontPromptWaitsForResult() {
        setContent()
        val request = shadowOf(composeTestRule.activity).lastRequestedPermission
        assertNotNull(request)
        org.junit.Assert.assertArrayEquals(arrayOf(Manifest.permission.POST_NOTIFICATIONS), request.requestedPermissions)
        composeTestRule.onNodeWithText(disclosure).assertDoesNotExist()
        composeTestRule.onNodeWithText(fontPrompt).assertDoesNotExist()
        answerPermissionRequest(granted = false)
        composeTestRule.onNodeWithText(fontPrompt).assertExists()
    }
}
