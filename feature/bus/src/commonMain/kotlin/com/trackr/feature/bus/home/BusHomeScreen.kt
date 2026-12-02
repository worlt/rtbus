package com.trackr.feature.bus.home

import com.trackr.core.model.UiMode

import androidx.compose.runtime.getValue
import kotlinx.coroutines.launch

import androidx.compose.runtime.rememberCoroutineScope

import androidx.compose.foundation.lazy.rememberLazyListState

import androidx.compose.foundation.layout.Column

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import com.trackr.ui.components.common.CollapsingTitleBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import com.trackr.ui.bottombar.LocalBottomBarHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.trackr.ui.components.message.HostMessage
import com.trackr.ui.components.message.UserMessageHost
import com.trackr.core.designsystem.resources.Res
import com.trackr.core.designsystem.resources.ic_search
import com.trackr.core.designsystem.theme.TrackrTheme
import com.trackr.feature.bus.resources.Res as BusRes
import com.trackr.feature.bus.resources.bus_home_search_hint
import com.trackr.ui.components.transitcode.TransitCodeChooserSheet
import com.trackr.ui.components.transitcode.TransitCodeFab
import com.trackr.ui.components.transitcode.rememberTransitCodeFabState
import com.trackr.ui.bottombar.LocalShowBottomBar
import com.trackr.ui.bottombar.LocalBottomBarCollapseOffset
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource

/** 测试用的 tag */
internal object BusHomeTags {
    const val TOP_BAR = "bus_home_top_bar"
    const val LIST = "bus_home_list"
    const val CITY_TITLE = "bus_home_city"
    const val SEARCH = "bus_home_search"
    const val TRACKING_CARD = "bus_home_tracking"
    const val STOP_TRACKING = "bus_home_stop_tracking"
    const val EDIT_FAVORITES = "bus_home_edit_favorites"
    const val FAVORITES_CITY_FILTER_TRIGGER = "bus_home_fav_city_filter"
    const val FAVORITES_CITY_FILTER_ALL = "bus_home_fav_city_all"
    const val FAVORITES_CITY_FILTER_CURRENT = "bus_home_fav_city_current"
    const val FAVORITES_EXPAND_TOGGLE = "bus_home_fav_expand_toggle"
    const val FAVORITES_SHOW_ALL_CITIES = "bus_home_fav_show_all_cities"
    const val NEARBY_HEADER = "bus_home_nearby_header"
    fun favoriteRow(key: String) = "bus_home_fav_$key"
    fun groupChip(id: String?) = "bus_home_group_${id ?: "all"}"

    /** 分组 chip 前的色点（分组设了颜色才有） */
    fun groupChipDot(id: String) = "bus_home_group_dot_$id"

    /** 卡片左边的分组色条，[cardTag] 是那张卡的 testTag */
    fun accentStripe(cardTag: String) = "${cardTag}_accent"
    fun nearbyStop(key: String) = "bus_home_nearby_$key"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BusHomeScreen(
    state: BusHomeUiState,
    onEvent: (BusHomeEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    val fabState = rememberTransitCodeFabState()
    val listState = rememberLazyListState()
    val showBackToTop by rememberShowHomeBackToTop(listState)
    val scope = rememberCoroutineScope()
    // 底栏（页签）收起时，「乘车码」跟着一起往下走；底栏是根布局画的，这里只读它滑下去的距离
    val showBottomBar = LocalShowBottomBar.current
    val bottomBarCollapseOffset = LocalBottomBarCollapseOffset.current
    val topBarScrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = modifier
            .nestedScroll(fabState.nestedScrollConnection),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            BusHomeTopBar(

                scrollBehavior = topBarScrollBehavior
            )
        },
        floatingActionButton = {
            Column(
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .padding(bottom = LocalBottomBarHeight.current)
                    .offset { IntOffset(0, bottomBarCollapseOffset().roundToInt()) }
            ) {
                if (showBackToTop) {
                    HomeBackToTopButton(onClick = {
                        showBottomBar()
                        scope.launch {
                            listState.animateScrollToItem(0)
                            topBarScrollBehavior.state.heightOffset = 0f
                            topBarScrollBehavior.state.contentOffset = 0f
                        }
                    })
                }
                if (state.showTransitCodeButton) {
                    TransitCodeFab(
                        expanded = fabState.expanded,
                        onClick = { onEvent(BusHomeEvent.TransitCodeClicked) }
                    )
                }
            }
        },
        // 一次性消息：一条一条显示，显示完回报
        snackbarHost = {
            UserMessageHost(
                message = state.userMessages.firstOrNull()?.let { HostMessage(key = it.id, text = it.text) },
                onResult = { key, _ -> onEvent(BusHomeEvent.MessageShown(key as Long)) },
                modifier = Modifier.padding(bottom = LocalBottomBarHeight.current)
            )
        }
    ) { innerPadding ->
        val pullState = rememberPullToRefreshState()
        val layoutDirection = LocalLayoutDirection.current
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = { onEvent(BusHomeEvent.Refresh) },
            state = pullState,
            modifier = Modifier.fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding())
                .consumeWindowInsets(innerPadding),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = state.isRefreshing,
                    modifier = Modifier.align(Alignment.TopCenter)
                )
            }
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    // 先让大标题展开，剩余下拉手势再交给外层刷新。
                    .nestedScroll(topBarScrollBehavior.nestedScrollConnection)
                    .testTag(BusHomeTags.LIST),
                contentPadding = PaddingValues(
                    start = innerPadding.calculateStartPadding(layoutDirection),
                    end = innerPadding.calculateEndPadding(layoutDirection),
                    top = 12.dp,
                    // 留出底栏和悬浮按钮的高度，最后一个站不被挡住（按钮关掉了就不用留）
                    bottom = innerPadding.calculateBottomPadding() + LocalBottomBarHeight.current +
                        when {
                            state.showTransitCodeButton && showBackToTop -> FAB_CLEARANCE + 68.dp
                            state.showTransitCodeButton || showBackToTop -> FAB_CLEARANCE
                            else -> 0.dp
                        }
                ),
                verticalArrangement = Arrangement.spacedBy(TrackrTheme.dimens.spaceS)
            ) {
                item(key = "source", contentType = "source") {
                    DataSourceStatus(state, onEvent)
                }
                if (state.sourceConfigured) {
                // 同时追多项时一项一张卡（一起等的每条线也各一张），各自点进自己的线路页
                state.trackingCards.forEach { card ->
                    item(key = card.key, contentType = "tracking") {
                        TrackingCard(
                            card = card,
                            onOpen = { onEvent(BusHomeEvent.OpenLine(card.open)) },
                            onStop = { onEvent(BusHomeEvent.StopTracking(card.sessionId, card.watchLineId)) }
                        )
                    }
                }

                item(key = "search", contentType = "search") {
                    SearchEntry(onClick = { onEvent(BusHomeEvent.OpenSearch) })
                }

                favoritesSection(state = state, onEvent = onEvent)

                cityLinesSection(state = state, onEvent = onEvent)

                }
            }
        }
    }

    if (state.isTransitCodeSheetOpen) {
        TransitCodeChooserSheet(
            onDismiss = { onEvent(BusHomeEvent.TransitCodeSheetDismissed) },
            onSelect = { provider, save -> onEvent(BusHomeEvent.TransitCodeChosen(provider, save)) }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BusHomeTopBar(
    scrollBehavior: TopAppBarScrollBehavior
) {
    CollapsingTitleBar(
        modifier = Modifier.testTag(BusHomeTags.TOP_BAR),
        scrollBehavior = scrollBehavior,
        title = { Text("公交", fontWeight = FontWeight.Bold) },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface,
            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
        )
    )
}

@Composable
private fun SearchEntry(onClick: () -> Unit) {
    val dimens = TrackrTheme.dimens
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = dimens.screenPadding)
            .testTag(BusHomeTags.SEARCH)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = dimens.spaceL, vertical = dimens.spaceM),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = vectorResource(Res.drawable.ic_search),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(dimens.spaceS))
            Text(
                text = stringResource(BusRes.string.bus_home_search_hint),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 区块标题（「收藏」「附近」），右边可以放一个文字按钮 */
@Composable
internal fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = TrackrTheme.dimens.screenPadding + 4.dp, end = TrackrTheme.dimens.spaceXs, top = TrackrTheme.dimens.spaceM),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        if (trailing != null) {
            Box(modifier = Modifier.align(Alignment.CenterEnd)) { trailing() }
        }
    }
}

/** 悬浮按钮的高度 + 间距 */
private val FAB_CLEARANCE = 72.dp

/** 无源、加载失败与已配置状态都有可见的编辑入口。 */
@Composable
internal fun DataSourceStatus(state: BusHomeUiState, onEvent: (BusHomeEvent) -> Unit) {
    val actionModifier = if (TrackrTheme.uiMode == UiMode.Elder) Modifier.sizeIn(minWidth = 64.dp, minHeight = 64.dp) else Modifier
    Column(
        modifier = Modifier.fillMaxWidth().padding(TrackrTheme.dimens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = state.sourceName,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.testTag("data_source_status")
        )
        if (!state.sourceConfigured) {
            Text("添加公交 API 后即可查看线路与实时到站。", style = MaterialTheme.typography.bodyMedium)
        }
        state.sourceError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Row {
            TextButton(onClick = { onEvent(BusHomeEvent.OpenDataSource) }, modifier = actionModifier) {
                Text(if (state.sourceConfigured) "管理数据源" else "添加数据源")
            }
            if (state.sourceError != null) {
                TextButton(onClick = { onEvent(BusHomeEvent.Refresh) }, modifier = actionModifier) { Text("重试") }
            }
        }
    }
}
