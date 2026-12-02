package com.trackr.feature.me

import com.trackr.ui.screens.me.ThemeSettingsViewModel
import com.trackr.core.domain.platform.AppVersionInfo
import com.trackr.core.navigation.ScreenKey
import com.trackr.ui.screens.me.AboutViewModel
import com.trackr.ui.screens.me.MeNotices
import com.trackr.ui.screens.me.MeViewModel
import com.trackr.ui.screens.me.ReminderEditViewModel
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

val meModule = module {
    // 编辑页保存 / 删除后的提示交给「我的」页显示
    single { MeNotices() }
    viewModel {
        MeViewModel(
            settings = get(),
            reminderRepository = get(),
            notices = get(),
            liveUpdateAccess = getOrNull(),
            versionName = getOrNull<AppVersionInfo>()?.name,
            notificationHealthAccess = getOrNull(),
        )
    }
    viewModel { (key: ScreenKey.ReminderEdit) ->
        ReminderEditViewModel(
            reminderId = key.reminderId,
            reminderRepository = get(),
            alarms = get(),
            notices = get()
        )
    }
    viewModel { ThemeSettingsViewModel(settings = get()) }
    viewModel {
        val version = getOrNull<AppVersionInfo>() ?: AppVersionInfo(1, "0.0.1")
        AboutViewModel(
            updateChecker = getOrNull(),
            settings = get(),
            updateInstaller = getOrNull(),
            versionProvider = { version.code to version.name }
        )
    }
}
