package com.trackr.core.data.repository

import com.trackr.core.domain.platform.*
import com.trackr.core.domain.tracking.TrackingEngine
import com.trackr.core.model.*
import kotlinx.coroutines.*
import kotlin.time.Clock

/** Main-thread lifecycle owner for platforms that may only poll while the app is active. */
class ForegroundTrackingController(
    private val repository: TrackingRepository,
    realtime: RealtimeRepository,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
    private val clock: Clock,
    monotonicClock: MonotonicClock,
    onEffect: (TrackingEngine.Effect, String) -> Unit = { _, _ -> },
    onExpired: (TrackingSession) -> Unit = {},
    requestDispatcher: CoroutineDispatcher = Dispatchers.Default
) : TrackingController {
    private var active = false
    private var lifecycleJob: Job? = null
    private val poller = TrackingPoller(repository, realtime, settings, clock, monotonicClock,
        onEffect = onEffect, onExpired = onExpired, requestDispatcher = requestDispatcher)

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        lifecycleJob?.cancel()
        lifecycleJob = null
        if (!value) {
            repository.pauseAll()
            return
        }
        lifecycleJob = scope.launch {
            repository.awaitLoaded()
            expireAndResume()
            coroutineScope {
                val workers = mutableMapOf<String, Pair<Int, Job>>()
                repository.sessions.collect { sessions ->
                    val live = sessions.filter { !it.interrupted && it.state.isActive }
                    workers.keys.filter { id -> live.none { it.sessionId == id } }.toList().forEach {
                        workers.remove(it)?.second?.cancel()
                    }
                    live.forEach { session ->
                        val previous = workers[session.sessionId]
                        if (previous == null || previous.first != session.generation) {
                            previous?.second?.cancel()
                            workers[session.sessionId] = session.generation to launch {
                                poller.run(session.sessionId, session.generation)
                            }
                        }
                    }

                }
            }
        }
    }

    private fun expireAndResume() {
        repository.sessions.value.forEach { repository.discardIfExpired(it) }
        repository.resumeAll()
    }

    override fun resumeInterrupted(): Boolean {
        if (!active) return false
        val hadInterrupted = repository.sessions.value.any { it.interrupted }
        expireAndResume()
        return hadInterrupted && repository.sessions.value.any { !it.interrupted }
    }
    override fun start(target: TrackingTarget) = active && repository.start(target) != null
    override fun stopTracking(sessionId: String?) = repository.stop(sessionId)
    override fun confirmBoarded(sessionId: String?) = repository.confirmBoarded(sessionId)
    override fun chooseBoardedBus(busId: String?, sessionId: String?) = repository.chooseBoardedBus(busId, sessionId)
    override fun removeWatchLine(sessionId: String, lineId: String) = repository.removeWatchLine(sessionId, lineId)
    override fun switchToNextLeg(sessionId: String?) = repository.switchToNextLeg(sessionId)
    override fun cycleThreshold(sessionId: String?) = repository.cycleThreshold(sessionId)
    fun close() = setActive(false)
}
