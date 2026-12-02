package com.trackr.ui.platform

interface NotificationHealthAccess {
    /** Native asynchronous permission changes, when available. */
    val changes: kotlinx.coroutines.flow.StateFlow<NotificationHealth>? get() = null

    /** 现在的状态；每次回到前台重查（用户可能刚去过系统设置） */
    fun status(): NotificationHealth

    /** 打开「公交到站与进站强提醒」渠道的设置页；渠道不存在时退到应用通知设置 */
    fun openAlertChannelSettings()

    /** Only platforms with explicit haptic diagnostics expose the test action. */
    val supportsVibrationTest: Boolean get() = false

    /** Returns a human-readable request result, never a claim that the motor actually moved. */
    fun testVibration(): String? = null

    val supportsArrivalTest: Boolean get() = false
    /** Exercises the real arrival notification and haptic path without creating a tracking session. */
    fun testArrivalAlert(): String? = null
}

/**
 * @param notificationsEnabled 通知总开关（`POST_NOTIFICATIONS` 没给 / 被系统关掉时为 false）
 * @param alertChannelAudible 「公交到站与进站强提醒」渠道还在不在出声：低于 `IMPORTANCE_HIGH` 就没有横幅和声音
 * @param liveChannelOff 「实时在途追踪与进度」渠道被整个关掉（进度通知不会出现）
 */
data class NotificationHealth(
    val notificationsEnabled: Boolean = true,
    val alertChannelAudible: Boolean = true,
    val liveChannelOff: Boolean = false
) {
    /** 三项都正常。任何一项不正常，「不让用户错过车」这条链路就断了一截 */
    val healthy: Boolean get() = notificationsEnabled && alertChannelAudible && !liveChannelOff
}
