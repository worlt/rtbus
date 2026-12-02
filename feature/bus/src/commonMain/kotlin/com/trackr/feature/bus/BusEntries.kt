package com.trackr.feature.bus

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.trackr.core.domain.platform.MonotonicClock
import com.trackr.core.navigation.TrackrNavigator
import com.trackr.core.navigation.ScreenKey
import com.trackr.feature.bus.elder.ArrivalAlertViewModel
import com.trackr.feature.bus.elder.ElderBusHomeScreen
import com.trackr.feature.bus.home.BusHomeRoute
import com.trackr.feature.bus.home.BusHomeViewModel
import com.trackr.ui.navigation.LocalAppViewModelStoreOwner
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

fun EntryProviderScope<NavKey>.busEntries(navigator: TrackrNavigator) {
    entry<ScreenKey.Home> {
        // Activity 级的首页 ViewModel（权限回调、TrackrRoot 首帧关轮询也用它），和原来一样
        val viewModel: BusHomeViewModel = koinViewModel(viewModelStoreOwner = LocalAppViewModelStoreOwner.current)
        BusHomeRoute(viewModel = viewModel, navigator = navigator)
    }
}

fun EntryProviderScope<NavKey>.elderBusEntries(navigator: TrackrNavigator) {
    entry<ScreenKey.Home> {
        val viewModel: BusHomeViewModel = koinViewModel(viewModelStoreOwner = LocalAppViewModelStoreOwner.current)
        BusHomeRoute(viewModel = viewModel, navigator = navigator) { state, onEvent ->
            ElderBusHomeScreen(state = state, onEvent = onEvent)
        }
    }
}

/** 首页的 Koin 定义；仍取 Activity 级的一个实例 */
val busModule = module {
    viewModel {
        // 补刷判断用的单调时钟：原来直接读 SystemClock.elapsedRealtime()，Android 上注入的就是它
        val clock = get<MonotonicClock>()
        BusHomeViewModel(
            settings = get(),
            favorites = get(),
            realtime = get(),
            trackingController = get(),
            trackingRepository = get(),
            transitCodeLauncher = get(),
            elapsedRealtimeMillis = { clock.elapsedMillis() },
            announcer = get()
        )
    }

    viewModel {
        ArrivalAlertViewModel(
            trackingRepository = get(),
            trackingController = get(),
            settings = get(),
            transitCodeLauncher = get()
        )
    }
}
