package com.trackr.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.result.rememberResultEventBus
import androidx.navigation3.runtime.result.rememberResultEventBusNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.trackr.core.navigation.ElderNavigator
import com.trackr.core.navigation.ElderRoutes
import com.trackr.core.navigation.ScreenKey
import com.trackr.core.navigation.TrackrTransitions
import com.trackr.core.navigation.deeplink.DeepLink
import com.trackr.core.navigation.rememberElderBackStack
import com.trackr.core.navigation.scene.BottomSheetSceneStrategy
import com.trackr.feature.bus.elder.ElderArrivalAlertHost
import com.trackr.feature.bus.elderBusEntries
import com.trackr.feature.bus.home.BusHomeViewModel
import com.trackr.feature.line.elderLineEntries
import com.trackr.feature.me.meEntries
import com.trackr.feature.route.routeEntries
import com.trackr.feature.search.elderSearchEntries
import com.trackr.feature.stop.elderStopEntries
import com.trackr.ui.components.message.HostMessage
import com.trackr.ui.components.message.UserMessageHost
import com.trackr.ui.navigation.LocalAppViewModelStoreOwner
import org.koin.compose.viewmodel.koinViewModel

/** 长辈版不支持的页面被打开时的提示（§8.4）。点「知道了」才关，不会自己消失 */
internal const val ELDER_UNSUPPORTED_NOTICE = "长辈版不支持此功能，可在设置里切回标准版"

@Composable
internal fun ElderNavApp(
    deepLink: DeepLink?,
    onDeepLinkConsumed: () -> Unit,
) {
    val stack = rememberElderBackStack()
    val navigator = remember(stack) { ElderNavigator(stack) }

    // 和标准版一样先取 Activity 级的首页 ViewModel；恢复到子页时首页 Route 不组合，先关掉它默认开着的轮询
    val homeViewModel = koinViewModel<BusHomeViewModel>(viewModelStoreOwner = LocalAppViewModelStoreOwner.current)
    LaunchedEffect(homeViewModel) {
        if (navigator.currentKey != ElderRoutes.root) homeViewModel.setPollingActive(false)
    }

    // 小组件 / 快捷方式 / 通知的跳转（§3.6）：一次性消费；冷启动直接落到子页时补关首页轮询（同标准版）
    val coldStartLink = remember { deepLink }
    LaunchedEffect(deepLink) {
        val link = deepLink ?: return@LaunchedEffect
        when (link) {
            is DeepLink.Stack -> {
                navigator.applyDeepLink(link)
                if (link === coldStartLink && navigator.currentKey != ElderRoutes.root) {
                    homeViewModel.setPollingActive(false)
                }
            }
            // 「上了哪辆？」：弹层叠在当前栈顶
            is DeepLink.ChooseBoardedBus -> navigator.open(ScreenKey.ChooseBoardedBus(link.sessionId))
            // 乘车码由平台层直接拉起，不会传到这里
            is DeepLink.TransitCode -> Unit
        }
        onDeepLinkConsumed()
    }

    val resultEventBus = rememberResultEventBus()
    val entries = rememberDecoratedNavEntries(
        backStack = stack,
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
            rememberResultEventBusNavEntryDecorator(resultEventBus),
        ),
        entryProvider = remember(navigator) { entryProvider<NavKey> { elderEntries(navigator) } },
    )
    Box(modifier = Modifier.fillMaxSize()) {
        NavDisplay(
            entries = entries,
            // 单栈：首页按返回交给系统退出
            onBack = { navigator.back() },
            modifier = Modifier.fillMaxSize(),
            sceneStrategies = remember { listOf(BottomSheetSceneStrategy<NavKey>()) },
            transitionSpec = TrackrTransitions.push,
            popTransitionSpec = TrackrTransitions.pop,
            predictivePopTransitionSpec = TrackrTransitions.predictivePop
        )

        ElderArrivalAlertHost()
    }

    UserMessageHost(
        message = if (navigator.unsupportedNotice) HostMessage(key = ELDER_UNSUPPORTED_NOTICE, text = ELDER_UNSUPPORTED_NOTICE) else null,
        onResult = { _, _ -> navigator.dismissUnsupportedNotice() },
        persistent = true
    )
}

private fun EntryProviderScope<NavKey>.elderEntries(navigator: ElderNavigator) {
    elderBusEntries(navigator)
    elderSearchEntries(navigator)
    elderLineEntries(navigator)
    elderStopEntries(navigator)
    routeEntries(navigator)
    meEntries(navigator)
}
