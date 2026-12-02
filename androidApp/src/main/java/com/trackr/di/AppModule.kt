package com.trackr.di

import com.trackr.core.data.local.FavoritesStore
import com.trackr.core.data.local.LineStopsCache
import com.trackr.core.data.local.ReminderStore
import com.trackr.core.data.local.TransitLocalStore
import com.trackr.core.data.provider.TransitProviderCoordinator
import com.trackr.core.data.repository.DefaultFavoritesRepository
import com.trackr.core.data.repository.FavoritesRepository
import com.trackr.core.data.repository.RealtimeRepository
import com.trackr.core.data.repository.SearchHistoryRepository
import com.trackr.core.data.repository.SettingsRepository
import com.trackr.core.data.repository.DefaultTrackingRepository
import com.trackr.core.data.repository.TrackingRepository
import com.trackr.core.domain.platform.AppUpdateInstaller
import com.trackr.core.domain.platform.MonotonicClock
import com.trackr.core.domain.platform.ReminderAlarms
import com.trackr.core.domain.platform.TrackingController
import com.trackr.core.domain.platform.UpdateChecker
import com.trackr.core.domain.tracking.TrackingEngine
import com.trackr.core.network.provider.hk.ConfiguredTransitProvider
import com.trackr.core.network.remote.common.createTrackrHttpClient
import com.trackr.app.di.trackrModules
import com.trackr.data.local.StorageBackend
import com.trackr.data.time.AndroidMonotonicClock
import com.trackr.data.remote.update.AndroidAppUpdateInstaller
import com.trackr.data.remote.update.GithubUpdateChecker
import com.trackr.data.repository.IRouteGroupRepository
import com.trackr.data.repository.IScheduledReminderRepository
import com.trackr.data.repository.ITransitRepository
import com.trackr.data.repository.RouteGroupRepository
import com.trackr.data.repository.ScheduledReminderRepository
import com.trackr.data.repository.TransitRepository
import com.trackr.service.AndroidTrackingController
import com.trackr.service.ArrivalAlertNotifier
import com.trackr.service.LiveProgressNotifier
import com.trackr.util.ReminderAlarmScheduler
import com.trackr.util.ReminderScheduleState
import com.trackr.widget.BusStopWidgetUpdater
import com.trackr.widget.FavoritesShortcutWidgetSync
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.Module
import org.koin.core.qualifier.named
import org.koin.dsl.module
import org.koin.dsl.onClose
import kotlin.time.Clock

/** 应用级协程作用域的限定名：活得和进程一样久，接收器、小组件、收藏同步都用它 */
val AppScopeQualifier = named("app")

val appModule: Module = module {
    // Ktor（OkHttp 引擎）：总超时 20 秒，连接 12 秒、读 15 秒、写 12 秒，和原来的 OkHttpClient 一样
    single<HttpClient> { createTrackrHttpClient() } onClose { it?.close() }
    single { ConfiguredTransitProvider(get<HttpClient>()) { get<SettingsRepository>().customSource.value } }
    single {
        TransitProviderCoordinator(
            mapOf(com.trackr.core.model.DataSourceType.CUSTOM to get<ConfiguredTransitProvider>())
        )
    }

    single { StorageBackend.open(androidContext(), get(AppScopeQualifier)) } onClose { it?.close() }
    single<TransitLocalStore> { get<StorageBackend>().transitStore }
    single<FavoritesStore> { get<StorageBackend>().favoritesStore }
    single<ReminderStore> { get<StorageBackend>().reminderStore }
    single<ReminderScheduleState> { get<StorageBackend>().reminderScheduleState }

    single<LineStopsCache> { get<StorageBackend>().lineStopsCache }

    single<ITransitRepository> {
        TransitRepository(
            context = androidContext(),
            coordinator = get(),
            store = get(),
            favoritesRepository = get(),
            writeScope = get(AppScopeQualifier)
        )
    }

    single<DefaultFavoritesRepository> { RouteGroupRepository.openFavorites(get<FavoritesStore>()) }

    single<SettingsRepository> { get<ITransitRepository>() }
    single<FavoritesRepository> { get<DefaultFavoritesRepository>() }
    single<RealtimeRepository> { get<ITransitRepository>() }
    single<SearchHistoryRepository> { get<ITransitRepository>() }
    single<IScheduledReminderRepository> {
        ScheduledReminderRepository(store = get(), alarms = get())
    }
    single<IRouteGroupRepository> {
        RouteGroupRepository(favorites = get<DefaultFavoritesRepository>())
    }

    // 应用级作用域：SupervisorJob，一个任务失败不影响别的；Koin 关闭时取消
    single<CoroutineScope>(AppScopeQualifier) { CoroutineScope(SupervisorJob() + Dispatchers.Default) } onClose { it?.cancel() }

    // 收藏真变了才同步桌面快捷方式和小组件（原来挂在 MainActivity 的组合里）
    single { FavoritesShortcutWidgetSync(androidContext(), get(), get(AppScopeQualifier)) }

    single { BusStopWidgetUpdater(favoritesRepository = get(), realtime = get()) }

    // 原来是 object 的有状态组件，改成类后由 Koin 提供唯一实例
    single {
        LiveProgressNotifier(
            liveNotificationSetting = { get<ITransitRepository>().isLiveNotificationEnabled.value },
            nextLegLineNameOf = { legIndex ->
                get<TrackingRepository>().session.value?.let { TrackingEngine.nextLegLineName(it, legIndex) }
            },
            showOnLockScreenSetting = { get<ITransitRepository>().showOnLockScreen.value },
            transitCodeProviderSetting = { get<ITransitRepository>().preferredTransitCodeProvider.value }
        )
    }
    single {
        ArrivalAlertNotifier(
            liveProgressNotifier = get(),
            // 强提醒的锁屏可见性跟常驻通知同一份设置（D3）
            showOnLockScreenSetting = { get<ITransitRepository>().showOnLockScreen.value },
            vibrationEnabledProvider = { get<ITransitRepository>().vibrationAlerts.value }
        )
    }
    single<ReminderAlarms> { ReminderAlarmScheduler(androidContext(), get()) }

    single<TrackingRepository> {
        DefaultTrackingRepository(
            store = get<StorageBackend>().trackingSessionStore,
            scope = get(AppScopeQualifier),
            clock = get()
        )
    }

    // 时钟：墙钟（写进会话的时刻）和单调时钟（轮询与缓存）
    single<Clock> { Clock.System }
    single<MonotonicClock> { AndroidMonotonicClock }

    // 平台能力：ViewModel 不再直接拿 Context
    // 冷启动接续要等仓库读盘完成，用应用级作用域（AppScopeQualifier），不能阻塞 onStart
    single<TrackingController> {
        val settings = get<SettingsRepository>()
        AndroidTrackingController(
            androidContext(),
            get(),
            get(),
            alertThresholdStops = { settings.alertThresholdStops.value },
            appScope = get(AppScopeQualifier)
        )
    }
    // 原来每个 AboutViewModel 都新建一个检查器，这里保持 factory
    factory<UpdateChecker> { GithubUpdateChecker(get()) }
    // 应用内更新：下载安装包并调系统安装器，用自己的 HttpClient（不限下载总时长）
    single<AppUpdateInstaller> { AndroidAppUpdateInstaller(androidContext()) } onClose {
        (it as? AndroidAppUpdateInstaller)?.close()
    }
}

val appModules: List<Module> = listOf(appModule, platformBridgeModule) + trackrModules
