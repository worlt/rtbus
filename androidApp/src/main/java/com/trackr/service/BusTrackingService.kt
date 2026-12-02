package com.trackr.service

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.os.Build
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.trackr.core.data.repository.SettingsRepository
import com.trackr.core.data.repository.TrackingRepository
import com.trackr.core.data.repository.TrackingPoller
import com.trackr.core.domain.platform.Announcer
import com.trackr.core.domain.platform.MonotonicClock
import com.trackr.core.domain.tracking.AlertSpeech
import com.trackr.core.domain.tracking.TrackingEngine
import com.trackr.core.model.LegPhase
import com.trackr.core.model.TrackingSession
import com.trackr.core.model.TrackingSessionState
import com.trackr.core.model.WatchedLine
import com.trackr.data.repository.ITransitRepository
import com.trackr.di.AppScopeQualifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import kotlin.time.Clock

class BusTrackingService : LifecycleService() {

    private val trackingRepository: TrackingRepository by inject()
    private val repository: ITransitRepository by inject()
    private val settings: SettingsRepository by inject()
    private val liveProgressNotifier: LiveProgressNotifier by inject()
    private val arrivalAlerts: ArrivalAlertNotifier by inject()
    private val announcer: Announcer by inject()
    /** 朗读放应用级作用域：到站提醒常和「追踪结束」同一轮，服务马上就停，不能跟着 lifecycleScope 被取消 */
    private val appScope: CoroutineScope by inject(AppScopeQualifier)
    private val clock: Clock by inject()
    private val monotonicClock: MonotonicClock by inject()

    /**
     * 一路轮询：一份会话一个，互不影响（一项切程 / 失败退避 / 结束，不牵动别的项）。
     */
    private class PollWorker(val sessionId: String) {
        var job: Job? = null

        /** 正在轮询的代际号 */
        var generation: Int = NO_GENERATION

        /** 每条通知上次刷过的内容（key -> 内容），相同就不重复刷 */
        val rendered: MutableMap<String, Triple<TrackingSessionState, LiveProgressNotifier.WatchNotice?, String?>> = mutableMapOf()

        /**
         * 每条通知的 id（key -> id）。一项追踪可能对应好几条通知：
         * 一起等等车时**每条线一条**，各自有进度、各自能单独结束。
         */
        val notifyIds: MutableMap<String, Int> = mutableMapOf()
    }

    /**
     * 一条常驻通知要显示什么。
     * @param key 这条通知的身份：单线路/路线 = 会话 id；一起等 = 「会话#线」
     * @param watchLineId 一起等里这条通知属于哪条线（点「结束」只去掉这条）
     */
    private class NotificationSpec(
        val key: String,
        val state: TrackingSessionState,
        val watch: LiveProgressNotifier.WatchNotice?,
        val nextLineName: String? = null,
        val watchLineId: String = "",

        val boardingNotice: String? = null
    )

    private val networkRecovery by lazy { TrackingNetworkRecovery(getSystemService(ConnectivityManager::class.java)) }

    /** 一起等的取数（同一个实时仓库，条数不影响请求数） */
    private val poller by lazy {
        TrackingPoller(trackingRepository, repository, settings, clock, monotonicClock,
            onEffect = ::runEffect,
            onExpired = { arrivalAlerts.triggerTrackingExpired(this, it.state) }, requestDispatcher = Dispatchers.IO,
            networkRecovery = networkRecovery.recoveries)
    }

    private val workers = mutableMapOf<String, PollWorker>()

    /** 已经发出去的常驻通知 id（不管那一项还在不在），收摊时挨条撤掉，不留关不掉的旧通知 */
    private val postedNotifyIds = mutableSetOf<Int>()

    /** 本轮自然完成前刚发出的到站提醒；会话收尾只撤常驻通知，让最终提醒自行超时。 */
    private val finalArrivalSessions = mutableSetOf<String>()

    /** 前台服务（实时活动 / 上岛）绑在哪一份会话的通知上；null = 还没进前台 */
    private var foregroundSessionId: String? = null

    private var foregroundNotifyId: Int = LiveProgressNotifier.NOTIFICATION_ID_LIVE_PROGRESS
    private var foregroundAliasKey: String? = null
    private var lastForegroundMoveFailMillis: Long = -1L

    internal var foregroundStarter: (notificationId: Int, notification: Notification, type: Int) -> Unit =
        { id, notification, type -> ServiceCompat.startForeground(this, id, notification, type) }

    /** 最近一次 onStartCommand 的 startId：停止时只停到这一次，之后又来的启动请求不受影响 */
    private var lastStartId: Int = 0

    /** 最近一次 startForeground 用的前台服务类型（测试读） */
    internal var lastForegroundServiceType: Int = -1
        private set

    override fun onCreate() {
        super.onCreate()
        networkRecovery.start()
        // 用 Dispatchers.Main（不是 lifecycleScope 默认的 Main.immediate）：仓库在锁里发出变化，
        // 这里排到下一轮再处理，不在仓库的锁里跑服务的代码
        lifecycleScope.launch(Dispatchers.Main) {
            trackingRepository.sessions.collect { onSessionsChanged(it) }
        }

    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        lastStartId = startId
        return when (intent?.action) {
            ACTION_START_TRACKING -> handleStart(intent.getStringExtra(EXTRA_SESSION_ID))
            // START_STICKY：进程被杀后系统重建服务，intent 为 null，从仓库读回会话继续
            null -> handleRestart()
            else -> START_NOT_STICKY
        }
    }

    private fun handleStart(sessionId: String?): Int {
        val sessions = trackingRepository.sessions.value.filter { it.state.isActive }
        val session = sessions.firstOrNull { it.sessionId == sessionId }
        // startForegroundService 要求尽快 startForeground：即使这一份已经没了，也要先进前台再停。
        // 已经在追别的会话时（启动请求过时了），前台通知仍显示最新开始的那一项
        val shown = session ?: sessions.lastOrNull()
        val notification = notificationOf(shown)

        val previousForegroundId = foregroundNotifyId
        val wasForeground = foregroundSessionId != null
        try {
            enterForeground(notification, notifyIdOf(shown))
        } catch (e: IllegalStateException) {
            endStartFailure(session, e)
            return START_NOT_STICKY
        } catch (e: SecurityException) {
            endStartFailure(session, e)
            return START_NOT_STICKY
        }
        // 已经在前台、又从后台来了一个新追踪（定时提醒等），挪不动前台通知：前台留给原来那一项，
        // 新的一项照常发自己的通知（syncForeground 一分钟后 / App 回前台时再挪）
        val moved = !wasForeground || foregroundNotifyId != previousForegroundId || foregroundNotifyId == notifyIdOf(shown)
        if (moved) {
            foregroundSessionId = shown?.sessionId
            foregroundAliasKey = null
        } else {
            lastForegroundMoveFailMillis = monotonicClock.elapsedMillis()
        }
        if (session == null) {
            // 启动请求发出后用户又结束了（或换了新会话，新会话自己会再来一次启动请求）
            if (shown == null) {
                shutdown()
                return START_NOT_STICKY
            }
            render(shown, force = true)
            return START_STICKY
        }
        val resumed = if (session.interrupted) trackingRepository.resume(session.sessionId) else session
        if (resumed == null) {
            if (trackingRepository.sessions.value.none { it.state.isActive }) {
                shutdown()
                return START_NOT_STICKY
            }
            return START_STICKY
        }
        attach(resumed)
        return START_STICKY
    }

    /**
     * 进不了前台时的收尾。
     *
     * 中断会话（进程重建读回来的）保留下来，发一条「追踪已中断」提醒，等用户打开 App 再接续——
     * 会话本身没进行过，用户主动决定要不要继续。
     *
     * 正常会话是用户刚点下开始追踪的：服务起不来就没人轮询，留着会话只会让界面一直显示「追踪中」，
     * 所以直接结束全部追踪（发一条「追踪已中断」说明原因）。不这么做的话，[AndroidTrackingController.start]
     * 已经返回了 true，没有任何别的路径会来收拾这个会话。
     */
    internal fun endStartFailure(session: TrackingSession?, error: Exception) {
        if (session == null) {
            Log.w(TAG, "Cannot enter foreground, nothing to track", error)
            shutdown()
            return
        }
        arrivalAlerts.triggerTrackingInterrupted(this, session.state)
        if (!session.interrupted) {
            Log.w(TAG, "Cannot enter foreground, ending session", error)
            // 进不了前台就没人轮询这一次新开的追踪：只结束这一项，别的项还在追，不能一起停
            runCatching { trackingRepository.stop(session.sessionId) }
        } else {
            Log.w(TAG, "Cannot enter foreground while resuming tracking", error)
        }
        // 还有别的项在追就继续跑（服务已经在前台了），一项不剩才收摊
        val othersAlive = trackingRepository.sessions.value.any {
            it.sessionId != session.sessionId && !it.interrupted && it.state.isActive
        }
        if (!othersAlive) shutdown()
    }

    private fun handleRestart(): Int {
        lifecycleScope.launch {
            trackingRepository.awaitLoaded()
            trackingRepository.discardExpiredAlightingReminders()
            val stored = trackingRepository.sessions.value.filter { it.state.isActive }
            if (stored.isEmpty()) {
                shutdown()
                return@launch
            }
            val focus = stored.last()

            val notification = notificationOf(focus)
            try {
                enterForeground(notification, notifyIdOf(focus))
            } catch (e: IllegalStateException) {
                // 系统不允许从后台重启前台服务：保留中断会话，等用户打开 App 再接续
                Log.w(TAG, "Cannot restart tracking in foreground", e)
                stored.forEach { arrivalAlerts.triggerTrackingInterrupted(this@BusTrackingService, it.state) }
                shutdown()
                return@launch
            } catch (e: SecurityException) {
                Log.w(TAG, "Cannot restart tracking in foreground", e)
                stored.forEach { arrivalAlerts.triggerTrackingInterrupted(this@BusTrackingService, it.state) }
                shutdown()
                return@launch
            }
            foregroundSessionId = focus.sessionId
            // 全部接上（代际号 +1）；接上后 collect 会把每一路轮询都拉起来
            if (trackingRepository.resumeAll().isEmpty()) {
                if (trackingRepository.sessions.value.none { it.state.isActive }) shutdown()
            }
        }
        return START_STICKY
    }

    private fun enterForeground(notification: Notification, notificationId: Int) {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        foregroundStarter(notificationId, notification, type)
        lastForegroundServiceType = type
        foregroundNotifyId = notificationId
        postedNotifyIds += notificationId
    }

    /** 仓库里的会话列表变了：对齐每一路轮询和通知 */
    private fun onSessionsChanged(sessions: List<TrackingSession>) {
        val live = sessions.filter { !it.interrupted && it.state.isActive }
        val liveIds = live.mapTo(mutableSetOf()) { it.sessionId }
        // 会话没了（用户结束、走完、过期）：先停那一路轮询（通知等前台换人之后再撤，
        // 免得把正在当前台通知的那条先撤掉，留下一个没有通知的前台服务）
        val gone = workers.keys.filterNot { it in liveIds }
        val endedWorkers = mutableListOf<PollWorker>()
        gone.forEach { sessionId ->
            workers.remove(sessionId)?.let { worker ->
                worker.job?.cancel()
                worker.job = null
                endedWorkers += worker
            }
            // 主动结束仍清掉提醒；自然完成时保留本轮刚发的最终到站通知，避免通知震动
            // 尚未播放就被取消。常驻进度仍立即清理，最终提醒沿用五分钟自动过期。
            ArrivalAlertNotifier.cancelSessionAlerts(this, sessionId, keepArrived = finalArrivalSessions.remove(sessionId))
            if (foregroundSessionId == sessionId) foregroundSessionId = null
        }
        // 新增 / 换代：接上或重开这一路（通知 id 跟会话绑定，不用挪）
        live.forEach { session ->
            val worker = workers.getOrPut(session.sessionId) { PollWorker(session.sessionId) }
            when {
                worker.job?.isActive != true -> attach(session)
                worker.generation != session.generation -> attach(session)
                else -> render(session)
            }
        }
        syncForeground(live)
        // 前台通知已经换到还活着的那一项身上了，这才撤掉结束那几项的通知
        endedWorkers.forEach { worker ->
            // 前台通知撤不掉（系统不让），而且挪不动时它已经画着接替的那一项了
            worker.notifyIds.values.filter { it != foregroundNotifyId }
                .forEach { liveProgressNotifier.cancelNotification(this, it) }
        }

        // 不然它会一直躺在通知栏，点它的「结束」还可能把别的项一起停掉
        if (live.isNotEmpty()) liveProgressNotifier.cancelNotification(this)

        if (live.isEmpty() && sessions.none { it.interrupted }) {
            shutdown()
        }
    }

    private fun syncForeground(live: List<TrackingSession>) {
        val focus = live.lastOrNull()
        val focusId = focus?.sessionId
        if (focusId == foregroundSessionId) return
        if (focus == null) {
            foregroundSessionId = null
            return
        }

        val ownerAlive = live.any { it.sessionId == foregroundSessionId }
        if (ownerAlive && foregroundMoveRecentlyFailed()) return
        moveForegroundTo(focus, live)
        // 换焦点后每条通知都按新身份重画一遍（原来那条从前台通知变成普通常驻通知）
        live.forEach { render(it, force = true) }
    }

    private fun moveForegroundTo(focus: TrackingSession, live: List<TrackingSession>) {
        val targetId = notifyIdOf(focus)

        try {
            enterForeground(notificationOf(focus), targetId)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Cannot move foreground tracking to another session", e)
        } catch (e: SecurityException) {
            Log.w(TAG, "Cannot move foreground tracking to another session", e)
        }
        if (foregroundNotifyId == targetId) {
            foregroundSessionId = focus.sessionId
            foregroundAliasKey = null
            lastForegroundMoveFailMillis = -1L
            return
        }
        lastForegroundMoveFailMillis = monotonicClock.elapsedMillis()
        val owner = live.firstOrNull { session ->
            notificationsOf(session).any { naturalNotifyId(it.key) == foregroundNotifyId || it.key == foregroundAliasKey }
        }
        if (owner != null) {
            foregroundSessionId = owner.sessionId
        } else {
            foregroundSessionId = focus.sessionId
            foregroundAliasKey = notificationsOf(focus).first().key
        }
    }

    private fun foregroundMoveRecentlyFailed(): Boolean =
        lastForegroundMoveFailMillis >= 0L &&
            monotonicClock.elapsedMillis() - lastForegroundMoveFailMillis < FOREGROUND_MOVE_RETRY_MILLIS

    /** 一条通知本来的 id（由 key 决定） */
    private fun naturalNotifyId(key: String): Int = liveProgressNotifier.notificationIdOf(key)

    /** 一条通知实际画在哪个 id 上：前台通知挪不动时，接替的那条画在原来的前台通知上 */
    private fun notifyIdForKey(key: String): Int =
        if (key == foregroundAliasKey) foregroundNotifyId else naturalNotifyId(key)

    /** 接上一个会话（或同一会话的新一代）：重置轮询状态、刷新通知、重开轮询 */
    private fun attach(session: TrackingSession) {
        val worker = workers.getOrPut(session.sessionId) { PollWorker(session.sessionId) }
        if (worker.generation == session.generation && worker.job?.isActive == true) {

            render(session, force = true)
            return
        }
        worker.job?.cancel()
        worker.job = null
        worker.generation = session.generation
        render(session, force = true)
        startPolling(worker)
    }

    private fun startPolling(worker: PollWorker) {
        worker.job?.cancel()
        worker.job = lifecycleScope.launch(Dispatchers.Main) {
            poller.run(worker.sessionId, worker.generation) { afterUpdate(worker) }
        }
    }

    private fun sessionOf(sessionId: String): TrackingSession? = trackingRepository.sessionById(sessionId)

    private fun runEffect(effect: TrackingEngine.Effect, sessionId: String) {
        speakIfEnabled(effect)
        when (effect) {
            is TrackingEngine.Effect.Alert -> when (effect.kind) {
                TrackingEngine.AlertKind.ARRIVED -> {
                    // poller 成功提交 Finished 后先派发效果；会话 collector 在同一 Main 队列随后收尾。
                    // 仅保留本轮自然完成的最终到站提醒，不保留用户主动结束时的旧提醒。
                    if (sessionOf(sessionId) == null) finalArrivalSessions += sessionId
                    arrivalAlerts.triggerArrivedAlert(this, effect.state, effect.forceStandalone, sessionId)
                }
                TrackingEngine.AlertKind.APPROACHING ->
                    arrivalAlerts.triggerApproachingAlert(this, effect.state, sessionId)
                TrackingEngine.AlertKind.MISSED ->
                    arrivalAlerts.triggerMissedBusAlert(this, effect.state, sessionId)
            }
            is TrackingEngine.Effect.TransferAlert -> {
                Log.d(TAG, "到换乘站 ${effect.stationName}，自动切换到下一程: ${effect.nextLineName}")
                arrivalAlerts.triggerTransferAlert(this, effect.stationName, effect.nextLineName, sessionId)
            }
            TrackingEngine.Effect.Finished.Completed -> {
                ReminderFeedbackLog.tracking(this, null, completed = true)
                Log.d(TAG, "本次追踪已完成到达终点！")
            }

            is TrackingEngine.Effect.Finished.Boarded -> {
                Log.d(TAG, "定位判断已上车，结束追踪: ${effect.state.lineName}")
                arrivalAlerts.triggerEndedAfterBoarding(this, effect.state, sessionId)
            }
        }
    }

    private fun speakIfEnabled(effect: TrackingEngine.Effect) {
        val enabled = runCatching { settings.voiceAlerts.value }.getOrDefault(false)
        if (!enabled) return
        val sentence = AlertSpeech.sentenceFor(effect) ?: return
        appScope.launch {
            if (!announcer.speak(sentence)) Log.w(TAG, "语音播报失败：没有可用的朗读引擎")
        }
    }

    /** 服务自己写回仓库后：这一路没了就收摊，切了程就重开轮询，否则刷新通知 */
    private fun afterUpdate(worker: PollWorker) {
        val now = sessionOf(worker.sessionId)
        if (now != null) ReminderFeedbackLog.tracking(this, now.state)
        when {
            now == null -> {
                worker.job?.cancel()
                // 留给 onSessionsChanged 统一收尾：先把前台交给仍在追的项，再撤通知。
                // 提前移除 worker 会使 collect 漏掉这份会话，前台通知撤不掉后也无人重试。
            }
            now.generation != worker.generation -> attach(now)
            else -> render(now)
        }
    }

    private fun render(session: TrackingSession, force: Boolean = false) {
        val worker = workers.getOrPut(session.sessionId) { PollWorker(session.sessionId) }
        val specs = notificationsOf(session)
        val keep = specs.mapTo(mutableSetOf()) { it.key }
        // 前台通知要跟着换到新的第一条上：一起等刚拿到线、从「总通知」拆成按线通知时，
        // 旧的前台通知在服务还是前台时系统不让撤，必须先挪走
        if (session.sessionId == foregroundSessionId && specs.isNotEmpty()) {
            val first = specs.first().key
            if (notifyIdForKey(first) != foregroundNotifyId && !foregroundMoveRecentlyFailed()) {
                val live = trackingRepository.sessions.value.filter { !it.interrupted && it.state.isActive }
                moveForegroundTo(session, live.ifEmpty { listOf(session) })
            }
        }
        // 这一项不再需要的通知（一起等里去掉了一条线）：撤掉（前台那条撤不掉，留给接替它的那条画）
        worker.rendered.keys.filterNot { it in keep }.toList().forEach { key ->
            worker.rendered.remove(key)
            worker.notifyIds.remove(key)?.takeIf { it != foregroundNotifyId }
                ?.let { liveProgressNotifier.cancelNotification(this, it) }
        }
        // 实时活动（上岛）只给这一项的第一条通知
        val promotionKey = specs.firstOrNull()?.key
        specs.forEach { spec ->
            val content = Triple(spec.state, spec.watch, spec.boardingNotice)
            val notificationId = notifyIdForKey(spec.key)
            val previousId = worker.notifyIds[spec.key]
            if (!force && worker.rendered[spec.key] == content && previousId == notificationId) return@forEach
            // 换了 id（接替了挪不动的前台通知 / 又挪回来了）：原来那条撤掉，别留两条一样的
            if (previousId != null && previousId != notificationId && previousId != foregroundNotifyId) {
                liveProgressNotifier.cancelNotification(this, previousId)
            }
            worker.rendered[spec.key] = content
            worker.notifyIds[spec.key] = notificationId
            postedNotifyIds += notificationId
            liveProgressNotifier.updateNotification(
                context = this,
                state = spec.state,
                watch = spec.watch,
                sessionId = session.sessionId,
                allowPromotion = session.sessionId == foregroundSessionId && spec.key == promotionKey,
                nextLineName = spec.nextLineName,
                notificationId = notificationId,
                watchLineId = spec.watchLineId,
                boardingNotice = spec.boardingNotice
            )
        }

    }

    /** 这一项要显示哪几条通知 */
    private fun notificationsOf(session: TrackingSession): List<NotificationSpec> {
        val notice: String? = null
        val watch = session.watchTarget
        val watched = session.watchedLines
        // 一起等等车：每条线一条通知（用户要的是每条线单独，能各自结束）
        if (watch != null && watched.isNotEmpty() && session.state.legPhase == LegPhase.WAITING_BOARD) {
            return watched.map { line ->
                NotificationSpec(
                    key = LiveProgressNotifier.watchLineKey(session.sessionId, line.line.lineId),
                    state = watchLineState(session, line),
                    watch = null,
                    watchLineId = line.line.lineId,
                    boardingNotice = notice
                )
            }
        }
        return listOf(
            NotificationSpec(
                key = session.sessionId,
                state = session.state,
                watch = LiveProgressNotifier.WatchNotice.of(session),
                nextLineName = TrackingEngine.nextLegLineName(session),
                boardingNotice = notice
            )
        )
    }

    /**
     * 一起等里一条线的通知状态：线名、终点、站序、那辆车的位置和还有几站都是这条线自己的
     * （会话的 state 只有排第一的那条线的数据）。
     */
    private fun watchLineState(session: TrackingSession, line: WatchedLine): TrackingSessionState {
        val watch = session.watchTarget ?: return session.state
        val state = session.state
        val stopOrder = line.line.stopOrder
        return state.copy(
            lineId = line.line.lineId,
            lineName = line.line.lineName,
            endStopName = line.line.endStopName,
            targetStopId = watch.stopId.ifBlank { state.targetStopId },
            targetStopName = watch.stopName.ifBlank { state.targetStopName },
            boardStopName = watch.stopName.ifBlank { state.boardStopName },
            boardStopOrder = stopOrder,
            targetOrder = stopOrder,
            startTrackingOrder = (stopOrder - 1).coerceAtLeast(1),
            totalStops = if (line.stopsRemaining >= 0) stopOrder + line.stopsRemaining else state.totalStops,
            currentBusId = line.busId,
            currentBusOrder = line.busOrder,
            currentBusProgress = line.busProgress,
            stopsRemaining = line.stopsRemaining,
            etaSeconds = line.etaSeconds,
            isBusArrivedAtStop = line.isArrived,
            legPhase = LegPhase.WAITING_BOARD,
            totalLegs = 1,
            // 一起等是一条通知一条线：文案里写「第 1/1 程」，不是换乘
            currentLegIndex = 0,
            groupId = null,
            groupName = null,
            isSignalLost = false,
            statusSummary = line.statusText.ifBlank {
                when {
                    line.busId != null -> state.statusSummary
                    line.hasData -> "暂无来车"
                    else -> "正在连接实时公交数据…"
                }
            }
        )
    }

    /** 一项追踪的第一条通知 id：进前台、重启、换焦点时用它 */
    private fun notifyIdOf(session: TrackingSession?): Int =
        if (session == null) {
            LiveProgressNotifier.NOTIFICATION_ID_LIVE_PROGRESS
        } else {
            liveProgressNotifier.notificationIdOf(notificationsOf(session).first().key)
        }

    /** 撤掉所有发出去过的常驻通知（收摊 / 被销毁时用） */
    private fun cancelPostedNotifications() {
        postedNotifyIds.forEach { liveProgressNotifier.cancelNotification(this, it) }
        postedNotifyIds.clear()

        liveProgressNotifier.cancelNotification(this)
    }

    /** 一份会话的常驻通知（进前台、重启、换焦点时用；一起等用第一条线的） */
    private fun notificationOf(session: TrackingSession?): Notification =
        if (session == null) {
            liveProgressNotifier.buildNotification(
                this,
                TrackingSessionState(isActive = true),
                sessionId = ""
            )
        } else {
            val spec = notificationsOf(session).first()
            liveProgressNotifier.buildNotification(
                context = this,
                state = spec.state,
                nextLineName = spec.nextLineName,
                watch = spec.watch,
                sessionId = session.sessionId,
                allowPromotion = true,
                watchLineId = spec.watchLineId,
                boardingNotice = spec.boardingNotice
            )
        }

    private fun shutdown() {
        workers.values.forEach { it.job?.cancel() }
        workers.clear()
        foregroundSessionId = null
        foregroundAliasKey = null

        // 顺序很重要：前台通知在服务还处于前台时撤不掉（系统不让），要先退出前台再撤，
        // 否则那条通知会一直留在通知栏，点它的按钮也再没会话可改
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        cancelPostedNotifications()
        stopSelf(lastStartId)
    }

    override fun onDestroy() {
        networkRecovery.close()

        workers.values.forEach { it.job?.cancel() }
        workers.clear()

        // 服务被销毁（含系统回收）时结束正在追的会话，避免 UI 一直显示“追踪中”
        val active = trackingRepository.sessions.value.filter { !it.interrupted }
        active.forEach { runCatching { trackingRepository.stop(it.sessionId) } }
        // 会话没了，这些追踪留下的到站提醒也跟着撤（#28）
        active.forEach { ArrivalAlertNotifier.cancelSessionAlerts(this, it.sessionId) }
        foregroundSessionId = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        cancelPostedNotifications()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "BusTrackingService"
        private const val NO_GENERATION = -1

        private const val FOREGROUND_MOVE_RETRY_MILLIS = 60_000L

        const val ACTION_START_TRACKING = "com.trackr.action.START_TRACKING"
        const val EXTRA_SESSION_ID = "extra_session_id"

        /** 启动服务追踪仓库里的会话 [sessionId]（会话要先由 `TrackingRepository.start` 建好） */
        fun startIntent(context: Context, sessionId: String): Intent =
            Intent(context, BusTrackingService::class.java).apply {
                action = ACTION_START_TRACKING
                putExtra(EXTRA_SESSION_ID, sessionId)
            }
    }
}
