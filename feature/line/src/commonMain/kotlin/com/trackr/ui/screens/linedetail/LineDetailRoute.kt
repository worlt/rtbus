package com.trackr.ui.screens.linedetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trackr.core.domain.platform.TransitCodeLauncher
import com.trackr.core.model.TransitCodeProvider
import org.koin.compose.koinInject

@Composable
fun LineDetailRoute(
    viewModel: LineDetailViewModel,
    onBack: () -> Unit,
    /** 画哪个页面：标准版 [LineDetailScreen]，长辈版 `ElderLineDetailScreen`（§8.5：共用 ViewModel 和事件处理，只换页面） */
    screen: @Composable (state: LineDetailUiState, onEvent: (LineDetailEvent) -> Unit) -> Unit = { state, onEvent ->
        LineDetailScreen(state = state, onEvent = onEvent)
    }
) {

    LifecycleResumeEffect(viewModel) {
        viewModel.onScreenResumed()
        onPauseOrDispose { viewModel.onScreenPaused() }
    }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val transitCodeLauncher: TransitCodeLauncher = koinInject()

    screen(
        state,
        { event ->
            when (event) {
                // 顶栏返回：卡片里有车辆列表 / 跟随就先退一级，站点卡时才离开页面
                LineDetailEvent.Back -> if (!viewModel.backFromPanel()) onBack()
                is LineDetailEvent.Refresh -> viewModel.refreshNow(fromPull = event.fromPull)
                is LineDetailEvent.SelectStop -> viewModel.selectStop(event.stop)
                is LineDetailEvent.FollowBus -> viewModel.selectBusToFollow(event.bus)
                LineDetailEvent.OpenBusList -> viewModel.openBusList()
                LineDetailEvent.BackFromPanel -> viewModel.backFromPanel()
                LineDetailEvent.SwitchDirection -> viewModel.switchOppositeDirection()
                LineDetailEvent.ToggleFavorite -> viewModel.toggleFavoriteStop()
                LineDetailEvent.OpenGroupPicker -> viewModel.openGroupPicker()
                LineDetailEvent.DismissGroupPicker -> viewModel.dismissGroupPicker()
                is LineDetailEvent.MoveToGroup -> viewModel.moveFavoriteToGroup(event.groupId)
                LineDetailEvent.OpenTimetable -> viewModel.loadTimetable()
                LineDetailEvent.DismissTimetable -> viewModel.dismissTimetable()
                LineDetailEvent.OpenReminder -> viewModel.openReminderDialog()
                LineDetailEvent.DismissReminder -> viewModel.dismissReminderDialog()
                is LineDetailEvent.SaveReminder -> viewModel.saveReminder(
                    hour = event.hour,
                    minute = event.minute,
                    daysOfWeek = event.daysOfWeek,
                    autoStartTracking = event.autoStartTracking
                )
                LineDetailEvent.ToggleTracking -> {
                    if (state.isTrackingThisStop || state.followedTracking != null) {
                        viewModel.stopTracking(state.trackingSessionId)
                    } else if (state.selectedStop != null) {
                        // 不拦：系统实时活动开没开都能追，普通通知栏照常出进度（引导在「我的」里）
                        viewModel.startTrackingSelectedStop()
                    }
                }
                is LineDetailEvent.SetBoardingSortByArrival -> viewModel.setBoardingSortByArrival(event.enabled)
                is LineDetailEvent.SelectBoardingBus -> viewModel.selectBoardingBus(event.busId)
                LineDetailEvent.OpenAlightingPicker -> viewModel.openAlightingPicker()
                LineDetailEvent.DismissAlightingPicker -> viewModel.dismissAlightingPicker()
                is LineDetailEvent.StartAlightingReminder -> viewModel.startAlightingReminder(event.stop)
                LineDetailEvent.StartTrackingFollowedBus -> viewModel.startTrackingFollowedBus()
                is LineDetailEvent.ResumeRide -> viewModel.resumeRide(event.sessionId)
                // 一点就开默认渠道，「每次询问」才弹选择（不用长按）
                LineDetailEvent.OpenTransitCode -> when (val provider = state.preferredTransitCodeProvider) {
                    TransitCodeProvider.ALIPAY, TransitCodeProvider.UNIONPAY -> transitCodeLauncher.open(provider)
                    TransitCodeProvider.ASK_ALWAYS -> viewModel.openTransitCodeSheet()
                }
                LineDetailEvent.DismissTransitCodeSheet -> viewModel.dismissTransitCodeSheet()
                is LineDetailEvent.PickTransitCode -> {
                    viewModel.dismissTransitCodeSheet()
                    if (event.saveAsDefault) viewModel.setPreferredTransitCodeProvider(event.provider)
                    transitCodeLauncher.open(event.provider)
                }
                is LineDetailEvent.MessageShown -> viewModel.onMessageShown(event.id)
                LineDetailEvent.ReadAloud -> viewModel.onReadAloud()
            }
        }
    )
}
