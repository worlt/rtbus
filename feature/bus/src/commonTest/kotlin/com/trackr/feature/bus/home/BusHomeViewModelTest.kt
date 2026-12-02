package com.trackr.feature.bus.home

import kotlinx.coroutines.CompletableDeferred

import com.trackr.core.data.repository.RealtimeRepository

import com.trackr.core.data.repository.DefaultTrackingRepository
import com.trackr.core.data.repository.InMemoryTrackingSessionStore
import com.trackr.core.model.AlightingBusPosition
import com.trackr.core.model.DataSourceType
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.BusLineSummary
import com.trackr.core.model.CandidateLine
import com.trackr.core.model.FavoriteGroup
import com.trackr.core.model.FavoriteItem
import com.trackr.core.model.GroupColor
import com.trackr.core.model.LiveBus
import com.trackr.core.model.NearbyStopLineStatus
import com.trackr.core.model.TransitCodeProvider
import com.trackr.core.model.TransitGroup
import com.trackr.core.model.TransitLeg
import com.trackr.core.model.EngineMode
import com.trackr.core.model.CustomSourceConfig
import com.trackr.core.model.TransitApiProvider
import com.trackr.core.model.FavoriteStation
import com.trackr.core.model.FavoriteStationLine
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.ProvinceCityCatalog
import com.trackr.core.model.TrackingTarget
import com.trackr.core.model.TransitCity
import com.trackr.core.testing.FakeAnnouncer
import com.trackr.core.testing.FakeClock
import com.trackr.core.testing.FakeFavoritesRepository
import com.trackr.core.testing.FakeRealtimeRepository
import com.trackr.core.testing.FakeSettingsRepository
import com.trackr.core.testing.FakeTrackingController
import com.trackr.core.testing.FakeTransitCodeLauncher
import com.trackr.core.testing.MainDispatcherHolder
import com.trackr.ui.components.elder.TTS_UNAVAILABLE_MESSAGE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

private class HomeFakes(city: TransitCity, val favoritesRepo: FakeFavoritesRepository = FakeFavoritesRepository()) {
    val settings = FakeSettingsRepository(city).apply { setCustomSource(CustomSourceConfig(provider = TransitApiProvider.KMB_LWB)) }
    val realtime = FakeRealtimeRepository(currentCity = { settings.selectedCity.value })

    val selectedCity get() = settings.selectedCity
    suspend fun toggleFavorite(item: FavoriteStationLine) = favoritesRepo.toggleFavorite(item)

    var supportedCitiesResult: Result<List<TransitCity>> by realtime::supportedCitiesResult
    var nearbyStopsResult: Result<List<NearbyStop>> by realtime::nearbyStopsResult
}

@OptIn(ExperimentalCoroutinesApi::class)
class BusHomeViewModelTest {

    private val main = MainDispatcherHolder()

    private lateinit var fakeRepository: HomeFakes
    private lateinit var trackingRepository: DefaultTrackingRepository
    private lateinit var trackingController: FakeTrackingController
    private val transitCodeLauncher = FakeTransitCodeLauncher()
    private val shanghai = TransitCity(cityId = "034", cityName = "上海", pinyin = "shanghai", province = "直辖市")
    private val beijing = TransitCity(cityId = "001", cityName = "北京", pinyin = "beijing", province = "直辖市")
    private val hangzhou = TransitCity(cityId = "0571", cityName = "杭州", pinyin = "hangzhou", province = "浙江省")

    @BeforeTest
    fun setup() {
        main.install()
        fakeRepository = HomeFakes(shanghai)
        fakeRepository.supportedCitiesResult = Result.success(listOf(shanghai, beijing, hangzhou))
        trackingRepository = DefaultTrackingRepository(
            InMemoryTrackingSessionStore(),
            CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        )
        trackingController = FakeTrackingController(trackingRepository)
    }

    @AfterTest
    fun tearDown() {
        main.reset()
    }

    @Test
    fun expiryBeforeHomeOpens_showsTripOnce_withoutReportingArrivalOrManualStops() = runTest(main.dispatcher) {
        val clock = FakeClock()
        trackingRepository = DefaultTrackingRepository(InMemoryTrackingSessionStore(), backgroundScope, clock)
        trackingController = FakeTrackingController(trackingRepository)
        trackingRepository.awaitLoaded()
        val ride = TrackingTarget.SingleLine(cityId = "sh", lineId = "L1", lineName = "49路", targetOrder = 3,
            targetStopName = "体育馆", pinnedBusId = "mine")
        trackingRepository.start(ride)
        trackingRepository.stop()
        trackingRepository.start(ride)
        clock.advanceBy(1_800_000.milliseconds)
        trackingRepository.discardExpiredAlightingReminders()
        val vm = createViewModel()
        testScheduler.runCurrent()
        val notice = vm.uiState.value.userMessages.single()
        assertEquals("49路 · 体育馆：未能确认到站，已清除过期的下车提醒。", notice.text)
        vm.onMessageShown(notice.id)
        trackingRepository.discardExpiredAlightingReminders()
        testScheduler.runCurrent()
        assertTrue(vm.uiState.value.userMessages.isEmpty())
    }

    @Test
    fun confirmedDeletionTargetsExactTypeAndIdWithoutRemovingGroups() = runTest(main.dispatcher) {
        val stop = fav("same", "325", "科技园")
        val keep = stop.copy(id = "keep")
        val station = FavoriteStation("same", "051", "深圳", "科技园", "s1")
        val route = TransitGroup("same", "回家")
        val groups = listOf(FavoriteGroup("group", "通勤"))
        val repo = FakeFavoritesRepository(initialFavorites = listOf(stop, keep),
            initialStations = listOf(station), initialRoutes = listOf(route), initialGroups = groups)
        fakeRepository = HomeFakes(shanghai, repo)
        val vm = createViewModel()
        testScheduler.runCurrent()
        vm.onEvent(BusHomeEvent.DeleteFavorite(FavoriteItem.stationKey("same")))
        testScheduler.runCurrent()
        assertTrue(repo.favoriteStations.value.isEmpty())
        assertEquals(listOf(stop, keep), repo.favorites.value)
        assertEquals(listOf(route), repo.routes.value)
        vm.onEvent(BusHomeEvent.DeleteFavorite(FavoriteItem.stopKey("same")))
        testScheduler.runCurrent()
        assertEquals(listOf(keep), repo.favorites.value)
        assertEquals(listOf(route), repo.routes.value)
        vm.onEvent(BusHomeEvent.DeleteFavorite(FavoriteItem.routeKey("same")))
        testScheduler.runCurrent()
        assertTrue(repo.routes.value.isEmpty())
        assertEquals(listOf(keep), repo.favorites.value)
        assertEquals(groups, repo.favoriteGroups.value)
        // 已经删掉或未知的 key 安全忽略，不能误删剩余的同名收藏。
        vm.onEvent(BusHomeEvent.DeleteFavorite(FavoriteItem.stopKey("same")))
        vm.onEvent(BusHomeEvent.DeleteFavorite("unknown"))
        testScheduler.runCurrent()
        assertEquals(listOf(keep), repo.favorites.value)
    }

    private fun createViewModel(
        enableAutoPolling: Boolean = false,
        elapsedRealtimeMillis: (() -> Long)? = null,
        announcer: FakeAnnouncer = FakeAnnouncer(),
        realtimeOverride: RealtimeRepository? = null
    ): BusHomeViewModel {
        val f = fakeRepository
        return if (elapsedRealtimeMillis == null) {
            BusHomeViewModel(
                settings = f.settings,
                favorites = f.favoritesRepo,
                realtime = realtimeOverride ?: f.realtime,
                trackingController = trackingController,
                trackingRepository = trackingRepository,
                transitCodeLauncher = transitCodeLauncher,
                enableAutoPolling = enableAutoPolling,
                announcer = announcer
            )
        } else {
            BusHomeViewModel(
                settings = f.settings,
                favorites = f.favoritesRepo,
                realtime = realtimeOverride ?: f.realtime,
                trackingController = trackingController,
                trackingRepository = trackingRepository,
                transitCodeLauncher = transitCodeLauncher,
                enableAutoPolling = enableAutoPolling,
                elapsedRealtimeMillis = elapsedRealtimeMillis,
                announcer = announcer
            )
        }
    }

    @Test
    fun testInitialState_loadsSelectedCityAndObservesRepository() = runTest(main.dispatcher) {
        val viewModel = createViewModel()
        testScheduler.runCurrent()

        assertEquals("上海", viewModel.uiState.value.currentCity.cityName)
        assertEquals("034", viewModel.uiState.value.currentCity.cityId)
    }

    @Test
    fun testFavorites_observesRepositoryChanges() = runTest(main.dispatcher) {
        val fav = FavoriteStationLine(
            id = "fav_1",
            cityId = "034",
            cityName = "上海",
            lineId = "l1",
            lineName = "49路",
            direction = 0,
            startStop = "A",
            endStop = "B",
            targetStopId = "s1",
            targetStopName = "人民广场",
            targetOrder = 2,
            source = DataSourceType.CUSTOM
        )

        val viewModel = createViewModel()
        testScheduler.runCurrent()

        fakeRepository.toggleFavorite(fav)
        testScheduler.runCurrent()

        assertEquals(1, viewModel.uiState.value.favorites.size)
        assertEquals("人民广场", viewModel.uiState.value.favorites.first().targetStopName)
    }

    @Test
    fun testStartupSelectsFirstCitySupportedByConfiguredApi() = runTest(main.dispatcher) {
        fakeRepository.supportedCitiesResult = Result.success(
            listOf(TransitCity(cityId = "HK", cityName = "香港", pinyin = "xianggang", province = "香港"))
        )

        val viewModel = createViewModel()
        testScheduler.runCurrent()

        assertEquals("香港", fakeRepository.settings.selectedCity.value.cityName)
        assertEquals("香港", viewModel.uiState.value.currentCity.cityName)
    }

    @Test
    fun testTransitCodeButtonVisibility_followsSetting() = runTest(main.dispatcher) {
        val viewModel = createViewModel()
        testScheduler.runCurrent()
        // 默认显示
        assertTrue(viewModel.uiState.value.showTransitCodeButton)

        fakeRepository.settings.setShowTransitCodeButton(false)
        testScheduler.runCurrent()
        assertFalse(viewModel.uiState.value.showTransitCodeButton)

        fakeRepository.settings.setShowTransitCodeButton(true)
        testScheduler.runCurrent()
        assertTrue(viewModel.uiState.value.showTransitCodeButton)
    }

    /**
     * 回归：当前 API 不变时互切城市，「本城全部线路」仍必须跟着切。
     * selectedCity 收集器因 currentCity 已先行更新而跳过，所以 selectCity 会显式按新城市重拉。
     */

    @Test
    fun testStopTracking_callsControllerAndActiveTrackingBecomesInactive() = runTest(main.dispatcher) {
        val viewModel = createViewModel()
        testScheduler.runCurrent()
        trackingController.start(
            TrackingTarget.SingleLine(
                cityId = "034",
                lineId = "line_71",
                lineName = "71路",
                targetStopId = "stop_5",
                targetStopName = "人民广场",
                targetOrder = 5,
                totalStops = 20
            )
        )
        testScheduler.runCurrent()
        assertTrue(viewModel.uiState.value.activeTracking.isActive)
        assertEquals("line_71", viewModel.uiState.value.activeTracking.lineId)

        viewModel.stopTracking(assertNotNull(trackingRepository.session.value).sessionId)
        testScheduler.runCurrent()

        assertEquals(1, trackingController.stopCount)
        assertFalse(trackingRepository.legState.value.isActive)
        assertFalse(viewModel.uiState.value.activeTracking.isActive)
    }

    @Test
    fun testPollingLifecycle_pauseResumeAndExplicitControl() = runTest(main.dispatcher) {
        val vmWithAutoPolling = createViewModel(enableAutoPolling = true)
        assertTrue(vmWithAutoPolling.isPollingActive)

        vmWithAutoPolling.pausePolling()
        assertFalse(vmWithAutoPolling.isPollingActive)

        vmWithAutoPolling.resumePolling()
        assertTrue(vmWithAutoPolling.isPollingActive)

        vmWithAutoPolling.setPollingActive(false)
        assertFalse(vmWithAutoPolling.isPollingActive)

        vmWithAutoPolling.setPollingActive(true)
        assertTrue(vmWithAutoPolling.isPollingActive)

        vmWithAutoPolling.pausePolling()
    }

    @Test
    fun testPollingLifecycle_disabledByDefaultInTest() = runTest(main.dispatcher) {
        val viewModel = createViewModel()
        assertFalse(viewModel.isPollingActive)

        viewModel.setPollingActive(true)
        assertTrue(viewModel.isPollingActive)

        viewModel.pausePolling()
        assertFalse(viewModel.isPollingActive)
    }

    /** 没授权时就算系统总开关也关着，先说的是权限（否则用户被指去开一个不该先开的开关） */

    /** 回到前台时，上次失败的原因被用户补上了，就静默重试一次（用户多半刚从系统设置里开了定位） */

    /** 原因没变就不重试：不然每次从搜索页返回都空转 4.5 秒定位、再打一次附近站 */

    /** 没有失败过就不重试：每次回前台都定位一次会白烧电 */

    private fun fav(id: String, line: String, stop: String) = FavoriteStationLine(
        id = id,
        cityId = "034",
        cityName = "上海",
        lineId = "l_$id",
        lineName = line,
        startStop = "白石洲",
        endStop = "科技园",
        targetStopId = "s_$id",
        targetStopName = stop,
        targetOrder = 5
    )

    @Test
    fun testFavorites_stopsAndRoutesInOneList_groupChipsFilter() = runTest(main.dispatcher) {
        val route = TransitGroup(
            id = "r1",
            name = "家 → 公司",
            legs = listOf(
                TransitLeg(legIndex = 0, fromStopName = "家", toStopName = "换乘站", candidateLines = listOf(CandidateLine(cityId = "034", lineId = "a", lineName = "325"))),
                TransitLeg(legIndex = 1, fromStopName = "换乘站", toStopName = "公司", candidateLines = listOf(CandidateLine(cityId = "034", lineId = "b", lineName = "19")))
            )
        )
        val work = FavoriteGroup(id = "g_work", name = "上班")
        val repo = FakeFavoritesRepository(
            initialFavorites = listOf(fav("f1", "325", "科技园站"), fav("f2", "M194", "深大北门")),
            initialRoutes = listOf(route),
            initialGroups = listOf(work)
        )
        repo.setGroup(FavoriteItem.stopKey("f2"), "g_work")
        repo.setGroup(FavoriteItem.routeKey("r1"), "g_work")
        fakeRepository = HomeFakes(shanghai, repo)

        val viewModel = createViewModel()
        testScheduler.runCurrent()

        val rows = viewModel.uiState.value.favoriteRows
        assertEquals(listOf("stop_f1", "stop_f2", "route_r1"), rows.map { it.key })
        val first = rows[0] as FavoriteRowUi.Stop
        assertEquals("科技园站上车", first.boardText)
        assertEquals("→ 科技园", first.direction)
        val routeRow = rows[2] as FavoriteRowUi.Route
        assertEquals("家 → 公司", routeRow.title)
        assertEquals("325 › 19 · 换乘 1 次", routeRow.linesText)

        viewModel.onEvent(BusHomeEvent.SelectGroup("g_work"))
        assertEquals(listOf("stop_f2", "route_r1"), viewModel.uiState.value.favoriteRows.map { it.key })

        // 分组被删了：回到「全部」
        repo.deleteGroup("g_work")
        testScheduler.runCurrent()
        assertNull(viewModel.uiState.value.selectedGroupId)
        assertEquals(3, viewModel.uiState.value.favoriteRows.size)
    }

    @Test
    fun testFavorites_groupColorChange_updatesRows() = runTest(main.dispatcher) {
        val repo = FakeFavoritesRepository(
            initialFavorites = listOf(fav("f1", "325", "科技园站"), fav("f2", "M194", "深大北门")),
            initialGroups = listOf(FavoriteGroup(id = "g_work", name = "上班"))
        )
        repo.setGroup(FavoriteItem.stopKey("f2"), "g_work")
        fakeRepository = HomeFakes(shanghai, repo)

        val viewModel = createViewModel()
        testScheduler.runCurrent()
        assertEquals(listOf<GroupColor?>(null, null), viewModel.uiState.value.favoriteRows.map { it.groupColor })

        // 编辑页给分组设了颜色：首页卡片跟着有色条
        repo.setGroupColor("g_work", GroupColor.Preset.GREEN)
        testScheduler.runCurrent()
        assertEquals(listOf(null, GroupColor.Preset.GREEN), viewModel.uiState.value.favoriteRows.map { it.groupColor })
        assertEquals(GroupColor.Preset.GREEN, viewModel.uiState.value.favoriteGroups.single().color)
    }

    @Test
    fun testTransitCode_preferredProviderOpensDirectly() = runTest(main.dispatcher) {
        fakeRepository.settings.setPreferredTransitCodeProvider(TransitCodeProvider.ALIPAY)
        val viewModel = createViewModel()
        testScheduler.runCurrent()

        viewModel.onEvent(BusHomeEvent.TransitCodeClicked)

        assertEquals(listOf(TransitCodeProvider.ALIPAY), transitCodeLauncher.opened)
        assertFalse(viewModel.uiState.value.isTransitCodeSheetOpen)
    }

    @Test
    fun testTransitCode_askAlways_opensChooser_andRemembersChoice() = runTest(main.dispatcher) {
        val viewModel = createViewModel()
        testScheduler.runCurrent()

        viewModel.onEvent(BusHomeEvent.TransitCodeClicked)
        assertTrue(viewModel.uiState.value.isTransitCodeSheetOpen)
        assertTrue(transitCodeLauncher.opened.isEmpty())

        viewModel.onEvent(BusHomeEvent.TransitCodeChosen(TransitCodeProvider.UNIONPAY, saveAsDefault = true))
        testScheduler.runCurrent()

        assertFalse(viewModel.uiState.value.isTransitCodeSheetOpen)
        assertEquals(listOf(TransitCodeProvider.UNIONPAY), transitCodeLauncher.opened)
        assertEquals(TransitCodeProvider.UNIONPAY, fakeRepository.settings.preferredTransitCodeProvider.value)
    }

    @Test
    fun testTransitCode_chooseWithoutRemember_keepsAskAlways() = runTest(main.dispatcher) {
        val viewModel = createViewModel()
        testScheduler.runCurrent()

        viewModel.onEvent(BusHomeEvent.TransitCodeClicked)
        viewModel.onEvent(BusHomeEvent.TransitCodeChosen(TransitCodeProvider.ALIPAY, saveAsDefault = false))
        testScheduler.runCurrent()

        assertEquals(listOf(TransitCodeProvider.ALIPAY), transitCodeLauncher.opened)
        assertEquals(TransitCodeProvider.ASK_ALWAYS, fakeRepository.settings.preferredTransitCodeProvider.value)
    }

    @Test
    fun testTrackingCard_singleLine_endedByStopTracking() = runTest(main.dispatcher) {
        val viewModel = createViewModel()
        testScheduler.runCurrent()
        assertTrue(viewModel.uiState.value.trackingCards.isEmpty())

        trackingController.start(
            TrackingTarget.SingleLine(
                cityId = "034",
                lineId = "line_71",
                lineName = "71路",
                targetStopId = "stop_5",
                targetStopName = "人民广场",
                targetOrder = 5,
                totalStops = 20,
                source = DataSourceType.KMB
            )
        )
        testScheduler.runCurrent()

        val card = viewModel.uiState.value.trackingCards.single()
        assertEquals("追踪 71路 · 人民广场", card.title)
        // 长辈版「读给我听」：还没选到车时读「正在查车」
        assertEquals("71路，正在查车", card.spoken)
        assertEquals(card.sessionId, card.open.trackingSessionId)
        assertEquals("line_71", card.open.lineId)
        assertEquals(5, card.open.targetOrder)

        assertEquals(DataSourceType.KMB, card.open.source)

        viewModel.onEvent(BusHomeEvent.StopTracking(card.sessionId))
        testScheduler.runCurrent()
        assertEquals(1, trackingController.stopCount)
        assertTrue(viewModel.uiState.value.trackingCards.isEmpty())
        assertNull(trackingRepository.groupSession.value)
    }

    @Test
    fun onboardCardWhileSignalIsLost_hidesOldEtaButStillOpensAndStopsThisRide() = runTest(main.dispatcher) {
        val vm = createViewModel()
        testScheduler.runCurrent()
        trackingController.start(TrackingTarget.SingleLine(cityId = "034", lineId = "L", lineName = "71路",
            targetStopName = "人民广场", targetOrder = 5, pinnedBusId = "mine", pinnedPlate = "沪A12345"))
        val ride = assertNotNull(trackingRepository.session.value)
        fun update(failed: Boolean, missing: Int, stopped: Boolean = false) {
            trackingRepository.update(ride.sessionId, ride.generation) { it.copy(refreshFailed = failed,
                alightingBusPosition = AlightingBusPosition("文化路", isStopped = stopped),
                state = it.state.copy(currentBusId = "mine", stopsRemaining = 2, etaSeconds = 240, missingBusPolls = missing)) }
            testScheduler.runCurrent()
        }
        for ((failed, missing) in listOf(true to 0, false to 1)) {
            update(failed, missing)
            val card = vm.uiState.value.trackingCards.single()
            assertEquals("暂无车辆位置", card.arrival.big)
            assertNull(card.vehiclePosition)
            assertEquals("车牌/车号：沪A12345", card.vehiclePlate)
            assertEquals(ride.sessionId, card.open.trackingSessionId)
            assertTrue(card.title.contains("人民广场"))
        }
        update(false, 0)
        val card = vm.uiState.value.trackingCards.single()
        assertEquals("4 分钟", card.arrival.big)
        assertEquals("下一站：文化路", card.vehiclePosition)
        update(false, 0, stopped = true)
        assertEquals("停靠：文化路", vm.uiState.value.trackingCards.single().vehiclePosition)
        vm.onEvent(BusHomeEvent.StopTracking(card.sessionId))
        testScheduler.runCurrent()
        assertTrue(vm.uiState.value.trackingCards.isEmpty())
    }

    @Test
    fun onboardCardsUseOnlyTheirOwnPublicVehicleNumber() = runTest(main.dispatcher) {
        val vm = createViewModel()
        testScheduler.runCurrent()
        val target = TrackingTarget.SingleLine(cityId = "034", lineId = "L", lineName = "71路",
            targetStopName = "人民广场", targetOrder = 5)
        val targets = listOf(
            target.copy(pinnedBusId = "internal-a", pinnedPlate = "沪A12345"),
            target.copy(pinnedBusId = "internal-b", pinnedPlate = "  K102  "),
            target.copy(pinnedBusId = "internal-c", pinnedPlate = "0123456789abcdef0123456789abcdef"),
            target.copy(pinnedBusId = "internal-d", pinnedPlate = "沪A54321", isOnboard = false)
        )
        targets.forEach { trackingController.start(it) }
        testScheduler.runCurrent()

        assertEquals(listOf("车牌/车号：沪A12345", "车牌/车号：K102", null, null),
            vm.uiState.value.trackingCards.map { it.vehiclePlate })
    }

    @Test
    fun testTrackingCards_twoLines_stopOnlyTheOne() = runTest(main.dispatcher) {
        val viewModel = createViewModel()
        testScheduler.runCurrent()

        fun target(lineId: String, lineName: String, order: Int) = TrackingTarget.SingleLine(
            cityId = "034",
            lineId = lineId,
            lineName = lineName,
            targetStopId = "stop_$order",
            targetStopName = "人民广场",
            targetOrder = order,
            totalStops = 20
        )
        trackingController.start(target("line_71", "71路", 5))
        trackingController.start(target("line_59", "59路", 9))
        testScheduler.runCurrent()

        // 两项同时追：两张卡，各写自己的线路、各点进自己的线路页
        val cards = viewModel.uiState.value.trackingCards
        assertEquals(listOf("追踪 71路 · 人民广场", "追踪 59路 · 人民广场"), cards.map { it.title })
        assertEquals(listOf("line_71", "line_59"), cards.map { it.open.lineId })

        // 结束第一张：只停那一项，第二项还在
        viewModel.onEvent(BusHomeEvent.StopTracking(cards[0].sessionId))
        testScheduler.runCurrent()

        assertEquals(1, trackingController.stopCount)
        assertEquals(listOf("line_59"), viewModel.uiState.value.trackingCards.map { it.open.lineId })
        assertEquals(1, trackingRepository.sessions.value.size)
    }

    @Test
    fun testReadAloud_speaksCardSentence() = runTest(main.dispatcher) {
        val announcer = FakeAnnouncer()
        val viewModel = createViewModel(announcer = announcer)
        testScheduler.runCurrent()

        viewModel.onEvent(BusHomeEvent.ReadAloud("325路，开往科技园，还有 2 站，大约 4 分钟到科技园站"))
        viewModel.onEvent(BusHomeEvent.ReadAloud(" "))
        testScheduler.runCurrent()

        assertEquals(listOf("325路，开往科技园，还有 2 站，大约 4 分钟到科技园站"), announcer.spoken)
        assertTrue(viewModel.uiState.value.userMessages.none { it.text == TTS_UNAVAILABLE_MESSAGE })
    }

    @Test
    fun testReadAloud_ttsUnavailable_addsMessage() = runTest(main.dispatcher) {
        val announcer = FakeAnnouncer(isAvailable = false)
        val viewModel = createViewModel(announcer = announcer)
        testScheduler.runCurrent()

        viewModel.onEvent(BusHomeEvent.ReadAloud("325路，到站了"))
        testScheduler.runCurrent()

        assertTrue(announcer.spoken.isEmpty())
        assertEquals(TTS_UNAVAILABLE_MESSAGE, viewModel.uiState.value.userMessages.last().text)
    }

    @Test
    fun testFavoritesCurrentCityOnly_filtersStopsStationsAndRoutesAndPersists() = runTest(main.dispatcher) {
        val shStop = FavoriteStationLine(
            id = "sh_1",
            cityId = "034",
            cityName = "上海",
            lineId = "l1",
            lineName = "49",
            startStop = "汉口路",
            endStop = "上海体育馆",
            targetStopId = "s1",
            targetStopName = "人民广场",
            targetOrder = 2
        )
        val bjStop = FavoriteStationLine(
            id = "bj_1",
            cityId = "001",
            cityName = "北京",
            lineId = "l2",
            lineName = "1路",
            startStop = "老山",
            endStop = "四惠",
            targetStopId = "s2",
            targetStopName = "天安门西",
            targetOrder = 3
        )
        val shCrossSourceStop = FavoriteStationLine(
            id = "sh_mg",
            cityId = "310000",
            cityName = "上海市",
            lineId = "l3",
            lineName = "71",
            startStop = "延安东路",
            endStop = "申昆路",
            targetStopId = "s3",
            targetStopName = "静安寺",
            targetOrder = 4,
            source = DataSourceType.KMB,
            adcode = "310000"
        )
        val bjRoute = TransitGroup(
            id = "r_bj",
            name = "北京上班",
            legs = listOf(
                TransitLeg(
                    legIndex = 0,
                    fromStopName = "西单",
                    toStopName = "国贸",
                    candidateLines = listOf(CandidateLine(cityId = "001", cityName = "北京", lineId = "l2", lineName = "1路"))
                )
            )
        )
        fakeRepository.favoritesRepo.toggleFavorite(shStop)
        fakeRepository.favoritesRepo.toggleFavorite(bjStop)
        fakeRepository.favoritesRepo.toggleFavorite(shCrossSourceStop)
        fakeRepository.favoritesRepo.saveRoute(bjRoute)

        val viewModel = createViewModel()
        testScheduler.runCurrent()

        assertTrue(viewModel.uiState.value.hasOtherCityFavorites)
        assertFalse(viewModel.uiState.value.favoritesCurrentCityOnly)
        assertEquals(4, viewModel.uiState.value.favoriteRows.size)

        viewModel.onEvent(BusHomeEvent.SetFavoritesCurrentCityOnly(true))
        testScheduler.runCurrent()

        assertTrue(fakeRepository.settings.favoritesCurrentCityOnly.value)
        assertTrue(viewModel.uiState.value.favoritesCurrentCityOnly)
        assertEquals(
            setOf(FavoriteItem.stopKey("sh_1"), FavoriteItem.stopKey("sh_mg")),
            viewModel.uiState.value.favoriteRows.map { it.key }.toSet()
        )

        viewModel.onEvent(BusHomeEvent.SetFavoritesCurrentCityOnly(false))
        testScheduler.runCurrent()

        assertFalse(fakeRepository.settings.favoritesCurrentCityOnly.value)
        assertEquals(4, viewModel.uiState.value.favoriteRows.size)
    }

    @Test
    fun testToggleFavoritesExpanded_flipsSessionState() = runTest(main.dispatcher) {
        val viewModel = createViewModel()
        testScheduler.runCurrent()

        assertFalse(viewModel.uiState.value.isFavoritesExpanded)
        viewModel.onEvent(BusHomeEvent.ToggleFavoritesExpanded)
        assertTrue(viewModel.uiState.value.isFavoritesExpanded)
        viewModel.onEvent(BusHomeEvent.ToggleFavoritesExpanded)
        assertFalse(viewModel.uiState.value.isFavoritesExpanded)
    }
    @Test
    fun noSourceLoadsNoRegionLinesFavoritesOrNearbyEvenAfterRefreshAndPolling() = runTest(main.dispatcher) {
        fakeRepository.settings.setCustomSource(CustomSourceConfig(setupCompleted = true))
        val vm = createViewModel(enableAutoPolling = true)
        testScheduler.runCurrent()
        vm.onEvent(BusHomeEvent.Refresh)
        vm.setPollingActive(true)
        testScheduler.advanceTimeBy(BusHomeViewModel.POLLING_INTERVAL_MS * 2)
        testScheduler.runCurrent()
        assertFalse(vm.uiState.value.sourceConfigured)
        assertEquals("当前无数据源", vm.uiState.value.sourceName)
        assertEquals("", vm.uiState.value.currentCity.cityId)
        assertFalse(vm.uiState.value.isBusy)
        assertEquals(0, fakeRepository.realtime.supportedCitiesCallCount)
        assertEquals(0, fakeRepository.realtime.favoritesRealtimeCallCount)
        assertTrue(fakeRepository.realtime.listAllLinesCalls.isEmpty())
        assertTrue(fakeRepository.realtime.nearbyStopsCalls.isEmpty())
        vm.pausePolling()
    }

    @Test
    fun addingSourceLoadsRegionFromApiAndDoesNotQueryCoordinates() = runTest(main.dispatcher) {
        fakeRepository.settings.setCustomSource(CustomSourceConfig(setupCompleted = true))
        val hk = TransitCity("HK", "香港")
        fakeRepository.supportedCitiesResult = Result.success(listOf(hk))
        fakeRepository.realtime.listAllLinesResult = Result.success(listOf(BusLineSummary(
            name = "1A", lineNo = "1A", directions = listOf(BusLineDirection(lineId = "kmb:1A", name = "1A", startStop = "A", endStop = "B", source = DataSourceType.CUSTOM)))))
        val vm = createViewModel()
        testScheduler.runCurrent()
        fakeRepository.settings.setCustomSource(CustomSourceConfig(provider = TransitApiProvider.KMB_LWB))
        testScheduler.runCurrent()
        assertTrue(vm.uiState.value.sourceConfigured)
        assertEquals(hk, vm.uiState.value.currentCity)
        assertEquals(listOf("1A"), vm.uiState.value.cityLines.map { it.lineName })
        assertEquals(listOf(hk), fakeRepository.realtime.listAllLinesCalls)
        assertTrue(fakeRepository.realtime.nearbyStopsCalls.isEmpty())
    }

    @Test
    fun removingSourceClearsFetchedDataAndDoesNotRefreshAgain() = runTest(main.dispatcher) {
        fakeRepository.realtime.listAllLinesResult = Result.success(listOf(BusLineSummary(
            name = "1A", lineNo = "1A", directions = listOf(BusLineDirection(lineId = "L1", name = "1A", startStop = "A", endStop = "B")))))
        fakeRepository.realtime.favoritesRealtimeResult = Result.success(mapOf("old" to NearbyStop("s1", "旧站")))
        val vm = createViewModel()
        testScheduler.runCurrent()
        assertTrue(vm.uiState.value.cityLines.isNotEmpty())
        val count = fakeRepository.realtime.favoritesRealtimeCallCount
        fakeRepository.settings.setCustomSource(CustomSourceConfig(setupCompleted = true))
        testScheduler.runCurrent()
        vm.refresh()
        testScheduler.runCurrent()
        assertTrue(vm.uiState.value.cityLines.isEmpty())
        assertTrue(vm.uiState.value.favoritesRealtime.isEmpty())
        assertFalse(vm.uiState.value.sourceConfigured)
        assertEquals(count, fakeRepository.realtime.favoritesRealtimeCallCount)
    }

    @Test
    fun failedRegionRequestShowsErrorAndNeverFallsBackToSavedCity() = runTest(main.dispatcher) {
        fakeRepository.supportedCitiesResult = Result.failure(IllegalStateException("unavailable"))
        val vm = createViewModel()
        testScheduler.runCurrent()
        assertNotNull(vm.uiState.value.sourceError)
        assertEquals("", vm.uiState.value.currentCity.cityId)
        assertFalse(vm.uiState.value.isBusy)
        assertTrue(fakeRepository.realtime.listAllLinesCalls.isEmpty())
        assertTrue(fakeRepository.realtime.nearbyStopsCalls.isEmpty())
    }

    @Test
    fun emptyRegionCatalogShowsErrorAndRetryRecovers() = runTest(main.dispatcher) {
        fakeRepository.supportedCitiesResult = Result.success(emptyList())
        val vm = createViewModel()
        testScheduler.runCurrent()
        assertNotNull(vm.uiState.value.sourceError)
        val region = TransitCity("api-region", "API 服务地区")
        fakeRepository.supportedCitiesResult = Result.success(listOf(region))
        vm.refresh()
        testScheduler.runCurrent()
        assertEquals(region, vm.uiState.value.currentCity)
        assertNull(vm.uiState.value.sourceError)
    }

    @Test
    fun lateResultFromRemovedSourceCannotRestoreOldData() = runTest(main.dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val delayed = object : RealtimeRepository by fakeRepository.realtime {
            override suspend fun listAllLines(city: TransitCity): Result<List<BusLineSummary>> {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { gate.await() }
                return Result.success(listOf(BusLineSummary(name = "old", lineNo = "old", directions = listOf(BusLineDirection("old", "old", startStop = "A", endStop = "B")))))
            }
        }
        val vm = createViewModel(realtimeOverride = delayed)
        testScheduler.runCurrent()
        assertTrue(vm.uiState.value.isBusy)
        fakeRepository.settings.setCustomSource(CustomSourceConfig(setupCompleted = true))
        testScheduler.runCurrent()
        gate.complete(Unit)
        testScheduler.runCurrent()
        assertFalse(vm.uiState.value.sourceConfigured)
        assertTrue(vm.uiState.value.cityLines.isEmpty())
        assertTrue(vm.uiState.value.favoritesRealtime.isEmpty())
        assertFalse(vm.uiState.value.isBusy)
    }

}
