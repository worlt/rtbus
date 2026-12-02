package com.trackr.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.trackr.core.navigation.Navigator
import com.trackr.core.navigation.ScreenKey
import com.trackr.core.navigation.TopLevel

@Composable
fun rememberVisibleTabs(navigator: Navigator): List<ScreenKey> {
    // 可见页签固定；继续清理可能恢复出的旧 RoutePlan 当前页签。
    val tabs = remember { TopLevel.visibleTabs() }
    LaunchedEffect(navigator, tabs) {
        navigator.onTabsChanged(tabs.toSet())
    }
    return tabs
}
