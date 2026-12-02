package com.trackr.feature.bus.home

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.asAndroidBitmap
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import com.trackr.core.designsystem.theme.TrackrTheme
import com.trackr.core.domain.tracking.TrackingEngine
import com.trackr.core.model.AlightingBusPosition
import com.trackr.core.model.BusLineDirection
import com.trackr.core.model.FavoriteGroup
import com.trackr.core.model.FavoriteItem
import com.trackr.core.model.FavoriteStation
import com.trackr.core.model.GroupColor
import com.trackr.core.model.FavoriteStationLine
import com.trackr.core.model.LiveBus
import com.trackr.core.model.NearbyStop
import com.trackr.core.model.NearbyStopLineStatus
import com.trackr.core.model.TrackingLegParams
import com.trackr.core.model.TrackingSession
import com.trackr.core.model.TrackingSessionState
import com.trackr.core.model.TrackingTarget
import com.trackr.core.model.TransitGroup
import com.trackr.core.model.TransitCity
import com.trackr.core.model.WatchLine
import com.trackr.core.model.WatchedLine
import com.trackr.ui.components.transitcode.TRANSIT_CODE_FAB_TAG
import com.trackr.ui.bottombar.LocalShowBottomBar
import com.trackr.ui.bottombar.LocalBottomBarHeight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BusHomeScreenTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val events = mutableListOf<BusHomeEvent>()

    private val shenzhen = TransitCity(cityId = "051", cityName = "深圳", province = "广东")

    private val fav = FavoriteStationLine(
        id = "f1",
        cityId = "051",
        cityName = "深圳",
        lineId = "l325",
        lineName = "325",
        startStop = "白石洲",
        endStop = "科技园",
        targetStopId = "s1",
        targetStopName = "科技园站",
        targetOrder = 5
    )

    private fun watchSession(lineCount: Int): TrackingSession {
        val lines = (1..lineCount).map { i -> WatchLine(lineId = "w$i", lineName = "L$i", stopOrder = 5) }
        val watched = lines.mapIndexed { i, line ->
            WatchedLine(line = line, busId = "b$i", stopsRemaining = i + 1, etaSeconds = (i + 1) * 120, hasData = true)
        }
        val target = TrackingTarget.WatchTogether(cityId = "051", stopId = "s1", stopName = "科技园站", lines = lines)
        return TrackingSession(
            sessionId = "x",
            generation = 1,
            target = target,
            leg = TrackingLegParams(cityId = "051", lineId = "w1", lineName = "L1"),
            state = TrackingSessionState(isActive = true, cityId = "051", lineId = "w1", lineName = "L1", targetOrder = 5),
            watchedLines = watched
        )
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun longPressFavoriteAsksBeforeDeletingAndCancelKeepsIt() {
        setContent(stateOf())
        val key = FavoriteItem.stopKey(fav.id)
        composeTestRule.onNodeWithTag(BusHomeTags.favoriteRow(key)).performTouchInput { longClick() }
        composeTestRule.onNodeWithText("删除这条收藏？").assertIsDisplayed()
        assertTrue(events.isEmpty())
        composeTestRule.onNodeWithText("取消").performClick()
        composeTestRule.onNodeWithText("删除这条收藏？").assertDoesNotExist()
        assertTrue(events.isEmpty())
        composeTestRule.onNodeWithTag(BusHomeTags.favoriteRow(key)).performClick()
        assertTrue(events.single() is BusHomeEvent.OpenLine)
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun confirmingLongPressDeletesOnlyTheSelectedKeyForEveryFavoriteKind() {
        val items = listOf(
            FavoriteItem.Stop(fav, null, 0),
            FavoriteItem.Station(FavoriteStation("f1", "051", "深圳", "科技园站", "s1"), null, 1),
            FavoriteItem.Route(TransitGroup("f1", "回家路线"), null, 2)
        )
        val holder = mutableStateOf(BusHomeMapper.derive(BusHomeUiState(sourceConfigured = true),
            stateOf(withFavorites = false).copy(favoriteItems = items)))
        composeTestRule.setContent {
            TrackrTheme {
                BusHomeScreen(state = holder.value, onEvent = { event ->
                    events += event
                    if (event is BusHomeEvent.DeleteFavorite) {
                        holder.value = BusHomeMapper.derive(holder.value,
                            holder.value.copy(favoriteItems = holder.value.favoriteItems.filterNot { it.key == event.key }))
                    }
                })
            }
        }
        items.forEachIndexed { index, item ->
            val tag = BusHomeTags.favoriteRow(item.key)
            composeTestRule.onNodeWithTag(BusHomeTags.LIST).performScrollToNode(hasTestTag(tag))
            composeTestRule.onNodeWithTag(tag).performTouchInput { longClick() }
            composeTestRule.onNodeWithText("删除这条收藏？").assertIsDisplayed()
            assertEquals(index, events.size)
            composeTestRule.onNodeWithText("删除", substring = false).performClick()
            assertEquals(BusHomeEvent.DeleteFavorite(item.key), events.last())
            composeTestRule.onNodeWithTag(tag).assertDoesNotExist()
            assertEquals(items.drop(index + 1).map { it.key }, holder.value.favoriteItems.map { it.key })
        }
    }

    private fun stateOf(
        session: TrackingSession? = null,
        withFavorites: Boolean = true,
        groups: List<FavoriteGroup> = emptyList(),
        nearbyLineName: String = "19",
        favGroupId: String? = null
    ): BusHomeUiState {
        val nearby = NearbyStop(
            stopId = "n1",
            name = "高新园站",
            distanceMeters = 120,
            lines = listOf(
                NearbyStopLineStatus(
                    line = BusLineDirection(lineId = "l19", name = nearbyLineName, startStop = "西丽", endStop = "蛇口港"),
                    targetOrder = 6,
                    targetStopId = "n1",
                    targetStopName = "高新园站",
                    approachingBuses = listOf(LiveBus(busId = "b", plateOrFleetNo = "", order = 2, etaSeconds = 540))
                )
            )
        )
        val raw = BusHomeUiState(sourceConfigured = true, sourceName = "测试 API",
            currentCity = shenzhen,
            favorites = if (withFavorites) listOf(fav) else emptyList(),
            favoriteItems = if (withFavorites) listOf(FavoriteItem.Stop(fav, groupId = favGroupId, sortOrder = 0)) else emptyList(),
            favoriteGroups = groups,
            trackingSessions = listOfNotNull(session),
            nearbyStops = listOf(nearby)
        )
        return BusHomeMapper.derive(BusHomeUiState(sourceConfigured = true), raw)
    }

    @Test
    fun alightingCardShowsPlateAndVehiclePositionAlongsideEta() {
        val started = checkNotNull(TrackingEngine.begin("ride", 1, TrackingTarget.SingleLine(
            cityId = "051", lineId = "l325", lineName = "325",
            targetOrder = 5, targetStopName = "科技园站", pinnedBusId = "mine", pinnedPlate = "粤B12345"
        ), 0L))
        val ride = started.copy(
            state = started.state.copy(currentBusId = "mine", stopsRemaining = 2, etaSeconds = 240),
            alightingBusPosition = AlightingBusPosition("文化路", isStopped = false)
        )
        setContent(stateOf(session = ride))

        composeTestRule.onNodeWithText("4 分钟").assertIsDisplayed()
        composeTestRule.onNodeWithText("车牌/车号：粤B12345").assertIsDisplayed()
        composeTestRule.onNodeWithText("下一站：文化路").assertIsDisplayed()
    }

    private fun setContent(state: BusHomeUiState) {
        composeTestRule.setContent {
            TrackrTheme {
                BusHomeScreen(state = state, onEvent = { events += it })
            }
        }
    }

    @Test
    fun transitCodeFab_tracksPlatformBarHeight_withoutFixedMaterialClearance() {
        val height = mutableStateOf(80.dp)
        composeTestRule.setContent {
            TrackrTheme {
                CompositionLocalProvider(LocalBottomBarHeight provides height.value) {
                    BusHomeScreen(state = stateOf(), onEvent = {})
                }
            }
        }
        val fab = composeTestRule.onNodeWithTag(TRANSIT_CODE_FAB_TAG)
        val materialBottom = fab.getUnclippedBoundsInRoot().bottom
        composeTestRule.runOnIdle { height.value = 49.dp }
        val nativeBottom = fab.getUnclippedBoundsInRoot().bottom
        assertEquals(31f, (nativeBottom - materialBottom).value, 0.5f)
        composeTestRule.runOnIdle { height.value = 0.dp }
        assertEquals(49f, (fab.getUnclippedBoundsInRoot().bottom - nativeBottom).value, 0.5f)
    }

    @Test
    fun standardHome_hasNoSettingsButton() {
        // 「设置」只在长辈版首页（ElderBusHomeScreen）；标准版从底部「我的」页签进
        setContent(stateOf())
        composeTestRule.onNodeWithText("设置").assertDoesNotExist()
    }

    @Test
    fun transitCodeButton_hiddenWhenTurnedOff() {
        setContent(stateOf().copy(showTransitCodeButton = false))

        composeTestRule.onNodeWithTag(TRANSIT_CODE_FAB_TAG).assertDoesNotExist()
        // 其他内容照常：城市名、收藏都在
        composeTestRule.onNodeWithText("公交").assertIsDisplayed()
        composeTestRule.onNodeWithText("科技园站上车").assertIsDisplayed()
    }

    @Test
    fun favoriteRow_showsBoardStopAndDirection_clickOpensLine_editOpensEditor() {
        setContent(stateOf())

        composeTestRule.onNodeWithText("科技园站上车").assertIsDisplayed()
        composeTestRule.onNodeWithText("→ 科技园").assertIsDisplayed()
        composeTestRule.onNodeWithTag(BusHomeTags.favoriteRow("stop_f1")).performClick()
        val open = events.last() as BusHomeEvent.OpenLine
        assertEquals("l325", open.target.lineId)
        assertEquals(5, open.target.targetOrder)

        composeTestRule.onNodeWithTag(BusHomeTags.EDIT_FAVORITES).performClick()
        assertEquals(BusHomeEvent.EditFavorites, events.last())
    }

    @Test
    fun groupChips_onlyWhenGroupsExist_andSendSelection() {
        setContent(stateOf(groups = listOf(FavoriteGroup(id = "g1", name = "上班"))))

        composeTestRule.onNodeWithText("全部").assertIsDisplayed()
        composeTestRule.onNodeWithText("上班").performClick()
        assertEquals(BusHomeEvent.SelectGroup("g1"), events.last())
    }

    @Test
    fun groupColor_stripeOnCard_dotOnChip() {
        val colored = FavoriteGroup(id = "g1", name = "上班", color = GroupColor.Preset.BLUE)
        val plain = FavoriteGroup(id = "g2", name = "回家")
        setContent(stateOf(groups = listOf(colored, plain), favGroupId = "g1"))

        val cardTag = BusHomeTags.favoriteRow("stop_f1")
        composeTestRule.onNodeWithTag(BusHomeTags.accentStripe(cardTag), useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag(BusHomeTags.groupChipDot("g1"), useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag(BusHomeTags.groupChipDot("g2"), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun groupWithoutColor_noStripe() {
        setContent(stateOf(groups = listOf(FavoriteGroup(id = "g1", name = "上班")), favGroupId = "g1"))

        val cardTag = BusHomeTags.favoriteRow("stop_f1")
        composeTestRule.onNodeWithTag(cardTag).assertIsDisplayed()
        composeTestRule.onNodeWithTag(BusHomeTags.accentStripe(cardTag), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun noFavorites_showsOneLineHint_noEditButton() {
        setContent(stateOf(withFavorites = false))

        composeTestRule.onNodeWithText("在线路页点 ☆，常坐的车会出现在这里").assertIsDisplayed()
        composeTestRule.onNodeWithTag(BusHomeTags.EDIT_FAVORITES).assertDoesNotExist()
        composeTestRule.onNodeWithText("全部").assertDoesNotExist()
    }

    @Test
    fun watchTogether_oneCardPerLine_eachOpensItsOwnLine() {
        setContent(stateOf(session = watchSession(lineCount = 3)))

        composeTestRule.onNodeWithText("追踪 L1 · 科技园站").assertIsDisplayed()
        composeTestRule.onNodeWithTag(BusHomeTags.LIST).performScrollToNode(hasText("追踪 L3 · 科技园站"))
        composeTestRule.onNodeWithText("追踪 L3 · 科技园站").assertIsDisplayed()
        composeTestRule.onNodeWithTag(BusHomeTags.LIST).performScrollToNode(hasText("追踪 L2 · 科技园站"))

        // 第二张卡点进去是 L2 的线路页
        composeTestRule.onAllNodesWithTag(BusHomeTags.TRACKING_CARD)[1].performClick()
        val opened = events.last() as BusHomeEvent.OpenLine
        assertEquals("w2", opened.target.lineId)
        assertEquals("L2", opened.target.lineName)
    }

    @Test
    fun watchTogether_stopOnlyRemovesThatLine() {
        setContent(stateOf(session = watchSession(lineCount = 3)))

        val stops = composeTestRule.onAllNodesWithTag(BusHomeTags.STOP_TRACKING)
        assertTrue(stops.fetchSemanticsNodes().isNotEmpty())
        stops[0].performClick()
        assertEquals(BusHomeEvent.StopTracking("x", "w1"), events.last())
    }

    @Test
    fun favorites_previewsThreeInOrder_andCanExpandAndCollapse() {
        val items = (1..6).map { i ->
            val stop = fav.copy(id = "f$i", lineId = "l$i", lineName = "L$i", targetStopName = "站$i")
            FavoriteItem.Stop(stop, groupId = null, sortOrder = i)
        }
        val collapsed = BusHomeMapper.derive(
            BusHomeUiState(sourceConfigured = true),
            BusHomeUiState(sourceConfigured = true, currentCity = shenzhen, favoriteItems = items)
        )
        val stateHolder = mutableStateOf(collapsed)
        composeTestRule.setContent {
            TrackrTheme {
                BusHomeScreen(state = stateHolder.value, onEvent = {
                    events += it
                    if (it == BusHomeEvent.ToggleFavoritesExpanded) stateHolder.value = collapsed.copy(isFavoritesExpanded = !stateHolder.value.isFavoritesExpanded)
                })
            }
        }

        val list = composeTestRule.onNodeWithTag(BusHomeTags.LIST)
        val toggle = composeTestRule.onNodeWithTag(BusHomeTags.FAVORITES_EXPAND_TOGGLE)
        composeTestRule.onNodeWithText("收藏（6）").assertIsDisplayed()
        list.performScrollToNode(hasText("站3上车"))
        composeTestRule.onNodeWithTag(BusHomeTags.favoriteRow(items[2].key)).assertIsDisplayed()
        composeTestRule.onNodeWithTag(BusHomeTags.favoriteRow(items[3].key)).assertDoesNotExist()
        list.performScrollToNode(hasText("收藏（6）"))
        toggle.performClick()
        list.performScrollToNode(hasText("站6上车"))
        composeTestRule.onNodeWithTag(BusHomeTags.favoriteRow(items.last().key)).assertIsDisplayed()
        list.performScrollToNode(hasText("收藏（6）"))
        toggle.performClick()
        list.performScrollToNode(hasText("站3上车"))
        composeTestRule.onNodeWithTag(BusHomeTags.favoriteRow(items[2].key)).assertIsDisplayed()
        composeTestRule.onNodeWithTag(BusHomeTags.favoriteRow(items[3].key)).assertDoesNotExist()
        assertEquals(listOf(BusHomeEvent.ToggleFavoritesExpanded, BusHomeEvent.ToggleFavoritesExpanded), events)
    }

    @Test
    fun exactlyThreeFavorites_allVisibleWithoutToggle() {
        val items = (1..3).map { FavoriteItem.Stop(fav.copy(id = "f$it"), groupId = null, sortOrder = it) }
        setContent(BusHomeMapper.derive(BusHomeUiState(sourceConfigured = true), BusHomeUiState(sourceConfigured = true, currentCity = shenzhen, favoriteItems = items)))
        items.forEach {
            val tag = BusHomeTags.favoriteRow(it.key)
            composeTestRule.onNodeWithTag(BusHomeTags.LIST).performScrollToNode(hasTestTag(tag))
            composeTestRule.onNodeWithTag(tag).assertIsDisplayed()
        }
        composeTestRule.onNodeWithTag(BusHomeTags.FAVORITES_EXPAND_TOGGLE).assertDoesNotExist()
    }

    @Test
    fun favorites_cityFilter_hiddenWhenAllInCurrentCity_shownWhenCrossCity() {
        val stateHolder = mutableStateOf(stateOf())
        composeTestRule.setContent {
            TrackrTheme {
                BusHomeScreen(state = stateHolder.value, onEvent = { events += it })
            }
        }

        // 全为本市收藏时不显示城市筛选
        assertEquals(0, composeTestRule.onAllNodesWithTag(BusHomeTags.FAVORITES_CITY_FILTER_TRIGGER).fetchSemanticsNodes().size)

        // 加入一条外地收藏后显示「全部城市 ▾」，点开选「仅本市」
        val bjFav = fav.copy(id = "f_bj", cityId = "001", cityName = "北京", lineName = "1路")
        stateHolder.value = BusHomeMapper.derive(
            BusHomeUiState(sourceConfigured = true),
            BusHomeUiState(sourceConfigured = true, sourceName = "测试 API",
                currentCity = shenzhen,
                favoriteItems = listOf(
                    FavoriteItem.Stop(fav, groupId = null, sortOrder = 0),
                    FavoriteItem.Stop(bjFav, groupId = null, sortOrder = 1)
                )
            )
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag(BusHomeTags.FAVORITES_CITY_FILTER_TRIGGER).assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag(BusHomeTags.FAVORITES_CITY_FILTER_CURRENT).performClick()
        assertEquals(listOf<BusHomeEvent>(BusHomeEvent.SetFavoritesCurrentCityOnly(true)), events)
    }

    @Test
    fun favorites_cityEmpty_showsFallbackActionToShowAllCities() {
        val bjFav = fav.copy(id = "f_bj", cityId = "001", cityName = "北京", lineName = "1路")
        val state = BusHomeMapper.derive(
            BusHomeUiState(sourceConfigured = true),
            BusHomeUiState(sourceConfigured = true, sourceName = "测试 API",
                currentCity = shenzhen,
                favoriteItems = listOf(FavoriteItem.Stop(bjFav, groupId = null, sortOrder = 0)),
                favoritesCurrentCityOnly = true
            )
        )
        setContent(state)

        composeTestRule.onNodeWithText("当前城市还没有收藏").assertIsDisplayed()
        composeTestRule.onNodeWithTag(BusHomeTags.FAVORITES_SHOW_ALL_CITIES).assertIsDisplayed().performClick()
        assertEquals(listOf<BusHomeEvent>(BusHomeEvent.SetFavoritesCurrentCityOnly(false)), events)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "zh-rCN")
    fun noSourceShowsAnExplicitEmptyStateAndDirectAddAction() {
        setContent(BusHomeUiState())
        composeTestRule.onNodeWithText("当前无数据源").assertExists()
        System.getenv("RTBUS_SCREENSHOT_DIR")?.let { dir ->
            java.io.File(dir, "home-no-source.png").apply { parentFile?.mkdirs() }.outputStream().use {
                composeTestRule.onRoot().captureToImage().asAndroidBitmap()
                    .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        composeTestRule.onNodeWithText("添加数据源").performClick()
        assertEquals(BusHomeEvent.OpenDataSource, events.last())
        composeTestRule.onNodeWithText("附近").assertDoesNotExist()
        composeTestRule.onNodeWithText("上海").assertDoesNotExist()
    }

}
