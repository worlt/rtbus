package com.trackr.core.data.repository

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import com.trackr.core.model.*
import com.trackr.core.testing.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlin.test.*
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundTrackingControllerTest {
    private val target = TrackingTarget.SingleLine(cityId = "sh", lineId = "L1", lineName = "1路",
        targetStopId = "s5", targetStopName = "站5", targetOrder = 5)

    private class Fixture(val test: TestScope) {
        val clock = FakeClock()
        val store = InMemoryTrackingSessionStore()
        val repo = DefaultTrackingRepository(store, test.backgroundScope, clock)
        val realtime = FakeRealtimeRepository()
        val settings = FakeSettingsRepository()
        val effects = mutableListOf<String>()
        val controller = ForegroundTrackingController(repo, realtime, settings,
            test.backgroundScope, clock, clock, onEffect = { _, id -> effects += id },
            requestDispatcher = StandardTestDispatcher(test.testScheduler))
    }

    @Test fun backgroundCancelsPollingAndResumesWithNewGeneration() = runTest {
        val f = Fixture(this)
        assertFalse(f.controller.start(target))
        f.controller.setActive(true)
        runCurrent()
        assertTrue(f.controller.start(target))
        runCurrent()
        val before = f.repo.sessions.value.single()
        assertEquals(1, f.realtime.lineDetailCalls.size)
        f.controller.setActive(false)
        runCurrent()
        assertTrue(f.repo.sessions.value.single().interrupted)
        advanceTimeBy(120_000)
        runCurrent()
        assertEquals(1, f.realtime.lineDetailCalls.size)
        f.controller.setActive(true)
        runCurrent()
        assertEquals(2, f.realtime.lineDetailCalls.size)
        assertTrue(f.repo.sessions.value.single().generation > before.generation)
        assertFalse(f.repo.sessions.value.single().interrupted)
    }

    @Test fun nonCooperativeLateResponseCannotUpdatePausedOrReplacedSession() = runTest {
        val f = Fixture(this)
        val pending = CompletableDeferred<Unit>()
        f.realtime.lineDetailHook = { withContext(NonCancellable) { pending.await() } }
        f.controller.setActive(true)
        runCurrent()
        f.controller.start(target)
        runCurrent()
        f.controller.setActive(false)
        val paused = f.repo.sessions.value.single()
        pending.complete(Unit)
        runCurrent()
        assertEquals(paused, f.repo.sessions.value.single())
        assertTrue(f.effects.isEmpty())
        f.controller.setActive(true)
        runCurrent()
        assertFalse(f.repo.sessions.value.single().interrupted)
    }

    @Test fun backgroundExpiredSessionIsRemovedBeforeAnyRefresh() = runTest {
        val f = Fixture(this)
        f.controller.setActive(true); runCurrent()
        f.controller.start(target); runCurrent()
        f.controller.setActive(false)
        f.clock.advanceBy(12.hours)
        f.controller.setActive(true); runCurrent()
        assertTrue(f.repo.sessions.value.isEmpty())
        assertEquals(1, f.realtime.lineDetailCalls.size)
    }

    @Test fun delayedArrivalResponseCannotReviveExpiredRideOrEmitArrival() = runTest {
        val f = Fixture(this)
        val pending = CompletableDeferred<Unit>()
        f.realtime.lineDetailHook = { pending.await() }
        f.realtime.lineDetailsMap["L1"] = BusLineDetail(
            line = BusLineDirection(lineId = "L1", name = "1路", startStop = "始", endStop = "终"),
            stops = emptyList(), buses = listOf(LiveBus("mine", "mine", order = 5, isArrived = true)))
        f.controller.setActive(true); runCurrent()
        assertTrue(f.controller.start(target.copy(pinnedBusId = "mine"))); runCurrent()
        assertEquals(listOf("L1"), f.realtime.lineDetailCalls)
        f.clock.advanceBy(1.hours)
        pending.complete(Unit); runCurrent()
        assertEquals(target.targetStopName, f.repo.expiredAlightingReminders.first().stopName)
        assertTrue(f.repo.sessions.value.isEmpty())
        assertTrue(f.effects.isEmpty())
    }

    @Test fun repeatedForegroundAndStartDoNotDuplicateWorkers() = runTest {
        val f = Fixture(this)
        f.controller.setActive(true); runCurrent()
        f.controller.start(target); runCurrent()
        repeat(3) { f.controller.setActive(true) }
        runCurrent()
        assertEquals(1, f.realtime.lineDetailCalls.size)
        f.controller.start(target); runCurrent()
        assertEquals(1, f.repo.sessions.value.size)
        assertEquals(2, f.realtime.lineDetailCalls.size)
        f.controller.start(target.copy(lineId = "L2")); runCurrent()
        assertEquals(2, f.repo.sessions.value.size)
        f.controller.stopTracking(f.repo.sessions.value.first().sessionId); runCurrent()
        assertEquals("L2", f.repo.sessions.value.single().leg.lineId)
    }

    @Test fun failureBacksOffAndThenRecovers() = runTest {
        val f = Fixture(this)
        f.realtime.lineDetailResult = Result.failure(IllegalStateException("offline"))
        f.controller.setActive(true); runCurrent()
        f.controller.start(target); runCurrent()
        // 失败一次：不取定位时 10 秒 ×2 退避到 20 秒
        advanceTimeBy(19_999); runCurrent()
        assertEquals(1, f.realtime.lineDetailCalls.size)
        f.realtime.lineDetailResult = null
        advanceTimeBy(1); runCurrent()
        assertEquals(2, f.realtime.lineDetailCalls.size)
        assertFalse(f.repo.sessions.value.single().refreshFailed)
        val fresh = f.repo.sessions.value.single().lastRealtimeAtMillis
        f.realtime.lineDetailResult = Result.failure(IllegalStateException("offline again"))
        f.clock.advanceBy(1.hours)
        // 成功后恢复 10 秒一轮
        advanceTimeBy(10_000); runCurrent()
        assertEquals(3, f.realtime.lineDetailCalls.size)
        assertTrue(f.repo.sessions.value.single().refreshFailed)
        assertEquals(fresh, f.repo.sessions.value.single().lastRealtimeAtMillis)
    }

    @Test fun manualRefreshWakesTwoRidesButNotAnOrdinaryTrackingSession() = runTest {
        val f = Fixture(this)
        f.realtime.lineDetailResult = Result.failure(IllegalStateException("offline"))
        f.controller.setActive(true); runCurrent()
        assertTrue(f.controller.start(target.copy(pinnedBusId = "A")))
        assertTrue(f.controller.start(target.copy(pinnedBusId = "B")))
        assertTrue(f.controller.start(target.copy(lineId = "L2")))
        runCurrent()
        assertEquals(3, f.realtime.lineDetailCalls.size)
        advanceTimeBy(7_000); f.clock.advanceBy(7.seconds)
        f.realtime.lineDetailsMap["L1"] = rideDetail("A", "B")
        repeat(8) { f.repo.requestAlightingRefresh() }
        runCurrent()
        assertEquals(4, f.realtime.lineDetailCalls.count { it == "L1" })
        assertEquals(1, f.realtime.lineDetailCalls.count { it == "L2" })
        assertEquals(listOf("A", "B"), f.repo.sessions.value.filter { !it.refreshFailed }.map { it.state.currentBusId })
        assertEquals(2, f.repo.sessions.value.count { it.alightingBusPosition != null })
        assertTrue(f.effects.isEmpty())
    }

    @Test fun manualRefreshDuringRequestDoesNotStartOrQueueADuplicate() = runTest {
        val f = Fixture(this)
        val pending = CompletableDeferred<Unit>()
        f.realtime.lineDetailHook = { pending.await() }
        f.realtime.lineDetailsMap["L1"] = rideDetail("A")
        f.controller.setActive(true); runCurrent()
        assertTrue(f.controller.start(target.copy(pinnedBusId = "A"))); runCurrent()
        repeat(4) { f.repo.requestAlightingRefresh() }
        runCurrent()
        assertEquals(1, f.realtime.lineDetailCalls.size)
        pending.complete(Unit); runCurrent()
        advanceTimeBy(5_000); f.clock.advanceBy(5.seconds); runCurrent()
        assertEquals(1, f.realtime.lineDetailCalls.size)
    }

    @Test fun networkRecoveryDuringFailedRequestIsNotLostAndDoesNotWakeHealthyRide() = runTest {
        val f = Fixture(this)
        val recovery = MutableStateFlow(0L)
        val pending = CompletableDeferred<Unit>()
        f.realtime.lineDetailHook = {
            if (f.realtime.lineDetailCalls.size == 1) {
                pending.await()
                throw IllegalStateException("request started when offline")
            }
        }
        f.realtime.lineDetailsMap["L1"] = rideDetail("A")
        f.repo.awaitLoaded()
        val session = checkNotNull(f.repo.start(target.copy(pinnedBusId = "A")))
        val poller = TrackingPoller(f.repo, f.realtime, f.settings, f.clock, f.clock,
             onEffect = { _, _ -> error("Unexpected alert") },
            requestDispatcher = StandardTestDispatcher(testScheduler), networkRecovery = recovery)
        backgroundScope.launch { poller.run(session.sessionId, session.generation) }
        runCurrent()
        advanceTimeBy(7_000); f.clock.advanceBy(7.seconds)
        recovery.value++
        pending.complete(Unit); runCurrent()
        assertEquals(2, f.realtime.lineDetailCalls.size)
        assertFalse(f.repo.sessions.value.single().refreshFailed)
        assertNotNull(f.repo.sessions.value.single().alightingBusPosition)
        recovery.value++; runCurrent()
        assertEquals(2, f.realtime.lineDetailCalls.size)
    }

    @Test fun reconnectionWakesOnlyWaitingRideWithMissingVehicle() = runTest {
        val f = Fixture(this)
        val recovery = MutableStateFlow(0L)
        f.realtime.lineDetailsMap["L1"] = rideDetail("B")
        f.repo.awaitLoaded()
        val session = checkNotNull(f.repo.start(target.copy(pinnedBusId = "A")))
        val poller = TrackingPoller(f.repo, f.realtime, f.settings, f.clock, f.clock,
             onEffect = { _, _ -> error("Unexpected alert") },
            requestDispatcher = StandardTestDispatcher(testScheduler), networkRecovery = recovery)
        backgroundScope.launch { poller.run(session.sessionId, session.generation) }
        runCurrent()
        assertNull(f.repo.sessions.value.single().alightingBusPosition)
        assertFalse(f.repo.sessions.value.single().refreshFailed)
        advanceTimeBy(7_000); f.clock.advanceBy(7.seconds)
        f.realtime.lineDetailsMap["L1"] = rideDetail("A", "B")
        recovery.value++; runCurrent()
        assertEquals(2, f.realtime.lineDetailCalls.size)
        assertEquals("A", f.repo.sessions.value.single().state.currentBusId)
        assertNotNull(f.repo.sessions.value.single().alightingBusPosition)
    }

    @Test fun repeatedManualRefreshRespectsShortCacheAndDoesNotRetryAgainByItself() = runTest {
        val f = Fixture(this)
        f.realtime.lineDetailsMap["L1"] = rideDetail("A")
        f.controller.setActive(true); runCurrent()
        assertTrue(f.controller.start(target.copy(pinnedBusId = "A"))); runCurrent()
        repeat(4) { f.repo.requestAlightingRefresh() }
        runCurrent()
        advanceTimeBy(1_999); runCurrent()
        assertEquals(1, f.realtime.lineDetailCalls.size)
        f.clock.advanceBy(2.seconds)
        advanceTimeBy(1); runCurrent()
        assertEquals(2, f.realtime.lineDetailCalls.size)
        advanceTimeBy(2_000); f.clock.advanceBy(2.seconds); runCurrent()
        assertEquals(2, f.realtime.lineDetailCalls.size)
    }

    @Test fun aFailedRecoveryRetryFallsBackToBackoffWithoutLooping() = runTest {
        val f = Fixture(this)
        val recovery = MutableStateFlow(0L)
        f.realtime.lineDetailResult = Result.failure(IllegalStateException("provider still unavailable"))
        f.repo.awaitLoaded()
        val session = checkNotNull(f.repo.start(target.copy(pinnedBusId = "A")))
        val poller = TrackingPoller(f.repo, f.realtime, f.settings, f.clock, f.clock,
             onEffect = { _, _ -> error("Unexpected alert") },
            requestDispatcher = StandardTestDispatcher(testScheduler), networkRecovery = recovery)
        backgroundScope.launch { poller.run(session.sessionId, session.generation) }
        runCurrent()
        recovery.value++; runCurrent()
        assertEquals(2, f.realtime.lineDetailCalls.size)
        assertTrue(f.repo.sessions.value.single().refreshFailed)
        assertNull(f.repo.sessions.value.single().alightingBusPosition)
        advanceTimeBy(39_999); runCurrent()
        assertEquals(2, f.realtime.lineDetailCalls.size)
        advanceTimeBy(1); runCurrent()
        assertEquals(3, f.realtime.lineDetailCalls.size)
    }

    private fun rideDetail(vararg ids: String) = BusLineDetail(
        line = BusLineDirection(lineId = "L1", name = "1路", startStop = "始", endStop = "终"),
        stops = emptyList(), buses = ids.map { LiveBus(it, it, order = 1, nextStopName = "下一站") })

    @Test fun closeBeforeDiskLoadDoesNotStartWorkers() = runTest {
        val f = Fixture(this)
        f.controller.setActive(true)
        f.controller.close()
        runCurrent()
        assertFalse(f.controller.start(target))
        assertTrue(f.realtime.lineDetailCalls.isEmpty())
    }

    private fun lineWithStops(lineId: String, source: DataSourceType, busOrder: Int) = BusLineDetail(
        line = BusLineDirection(lineId = lineId, name = "1路", startStop = "站1", endStop = "站8", source = source),
        stops = (1..8).map { BusStop(stopId = "$it", name = "站$it", order = it) },
        buses = listOf(LiveBus(busId = "b1", plateOrFleetNo = "b1", order = busOrder, etaSeconds = 600))
    )

    @Test fun sharedLineDetailRefreshesSessionWithoutExtraRequest() = runTest {
        val f = Fixture(this)
        f.realtime.lineDetailsMap["L1"] = lineWithStops("L1", DataSourceType.CUSTOM, busOrder = 1)
        f.controller.setActive(true); runCurrent()
        assertTrue(f.controller.start(target)); runCurrent()
        assertEquals(1, f.realtime.lineDetailCalls.size)
        assertEquals(4, f.repo.sessions.value.single().state.stopsRemaining)

        // 别的候车站的数据不能用
        f.clock.advanceBy(6.seconds)
        f.realtime.lineDetailUpdateFlow.emit(
            LineDetailUpdate(DataSourceType.CUSTOM, "L1", 3, lineWithStops("L1", DataSourceType.CUSTOM, busOrder = 2))
        )
        runCurrent()
        assertEquals(4, f.repo.sessions.value.single().state.stopsRemaining)

        // 同一条线、同一个候车站：马上刷新，不再请求
        f.realtime.lineDetailUpdateFlow.emit(
            LineDetailUpdate(DataSourceType.CUSTOM, "L1", 5, lineWithStops("L1", DataSourceType.CUSTOM, busOrder = 4))
        )
        runCurrent()
        assertEquals(1, f.repo.sessions.value.single().state.stopsRemaining)
        assertEquals(1, f.realtime.lineDetailCalls.size)
    }

    @Test fun sharedLineDetailTooSoonAfterPollIsIgnored() = runTest {
        val f = Fixture(this)
        f.realtime.lineDetailsMap["L1"] = lineWithStops("L1", DataSourceType.CUSTOM, busOrder = 1)
        f.controller.setActive(true); runCurrent()
        f.controller.start(target); runCurrent()
        f.clock.advanceBy(1.seconds)
        f.realtime.lineDetailUpdateFlow.emit(
            LineDetailUpdate(DataSourceType.CUSTOM, "L1", 5, lineWithStops("L1", DataSourceType.CUSTOM, busOrder = 4))
        )
        runCurrent()
        assertEquals(4, f.repo.sessions.value.single().state.stopsRemaining)
    }

    @Test fun apiBogusTargetOrderIsCorrectedByStopName() = runTest {
        val f = Fixture(this)
        val lineId = "api:0:玉林市:1路:1"
        f.realtime.lineDetailsMap[lineId] = lineWithStops(lineId, DataSourceType.KMB, busOrder = 3)
        f.controller.setActive(true); runCurrent()
        assertTrue(f.controller.start(target.copy(lineId = lineId, targetOrder = 900, totalStops = 900,
            targetStopName = "站5", source = DataSourceType.KMB)))
        runCurrent()
        assertEquals(listOf<Int?>(900, 5), f.realtime.lineDetailTargetOrders)
        val state = f.repo.sessions.value.single().state
        assertEquals(5, state.targetOrder)
        assertEquals(5, state.totalStops)
        assertEquals(2, state.stopsRemaining)
    }
}
