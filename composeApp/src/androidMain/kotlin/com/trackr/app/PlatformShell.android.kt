package com.trackr.app

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.Person
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.trackr.core.designsystem.theme.TrackrTheme
import com.trackr.core.navigation.ScreenKey

/** 同步系统栏；内容始终在同一组合位置，主题变化不能重建导航子树。 */
@Composable
internal actual fun PlatformHost(content: @Composable () -> Unit) {
    val activity = LocalActivity.current as? ComponentActivity
    val darkTheme = TrackrTheme.isDark
    LaunchedEffect(activity, darkTheme) {
        activity?.let {
            val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme }
            it.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                it.window.isNavigationBarContrastEnforced = false
            }
        }
    }
    content()
}

@Composable
internal actual fun bottomTabIcon(key: ScreenKey): ImageVector = when (key) {
    ScreenKey.Home -> Icons.Default.DirectionsBus
    ScreenKey.RoutePlan -> Icons.AutoMirrored.Filled.AltRoute
    ScreenKey.More -> Icons.Default.Person
    else -> error("$key 不是顶层页签")
}

/** 通知用于到站提醒；应用不申请位置权限。 */
@Composable
internal actual fun PermissionOnboarding(afterOnboarding: @Composable () -> Unit) {
    val context = LocalContext.current
    var checked by rememberSaveable { mutableStateOf(false) }
    var awaitingResult by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        awaitingResult = false
    }
    LaunchedEffect(Unit) {
        if (!checked) {
            checked = true
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                    context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                awaitingResult = true
                launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    if (checked && !awaitingResult) afterOnboarding()
}
