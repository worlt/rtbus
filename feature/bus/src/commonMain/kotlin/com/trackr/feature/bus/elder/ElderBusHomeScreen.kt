package com.trackr.feature.bus.elder

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import com.trackr.feature.bus.home.rememberShowHomeBackToTop

import com.trackr.feature.bus.home.HomeBackToTopButton

import kotlinx.coroutines.launch

import androidx.compose.runtime.rememberCoroutineScope

import androidx.compose.foundation.lazy.rememberLazyListState

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.trackr.feature.bus.home.cityLinesSection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.trackr.core.designsystem.resources.Res
import com.trackr.core.designsystem.resources.action_delete
import com.trackr.core.designsystem.resources.ic_chevron_right
import com.trackr.core.designsystem.resources.ic_person
import com.trackr.core.designsystem.resources.ic_search
import com.trackr.core.designsystem.theme.TrackrTheme
import com.trackr.feature.bus.home.BusHomeEvent
import com.trackr.feature.bus.home.BusHomeMapper
import com.trackr.feature.bus.home.BusHomeUiState
import com.trackr.feature.bus.home.visibleFavorites
import com.trackr.feature.bus.home.FavoriteDeleteConfirmation
import com.trackr.feature.bus.home.FavoritesTitle
import com.trackr.feature.bus.home.FavoriteRowUi
import com.trackr.feature.bus.home.StationStatus
import com.trackr.feature.bus.home.TrackingCardUi
import com.trackr.feature.bus.resources.Res as BusRes
import com.trackr.feature.bus.resources.bus_elder_favorites_empty
import com.trackr.feature.bus.resources.bus_elder_favorites_title
import com.trackr.feature.bus.resources.bus_elder_keep_tracking
import com.trackr.feature.bus.resources.bus_elder_read_aloud
import com.trackr.feature.bus.resources.bus_station_loading
import com.trackr.feature.bus.resources.bus_station_not_found
import com.trackr.feature.bus.resources.bus_elder_search_hint
import com.trackr.feature.bus.resources.bus_elder_stop_tracking
import com.trackr.feature.bus.resources.bus_elder_stop_tracking_confirm
import com.trackr.feature.bus.resources.bus_home_settings
import com.trackr.ui.components.arrival.ArrivalUi
import com.trackr.ui.components.arrival.arrivalToneColor
import com.trackr.ui.components.elder.ElderArrival
import com.trackr.ui.components.elder.ElderButton
import com.trackr.ui.components.elder.ElderButtonHeight
import com.trackr.ui.components.elder.ElderConfirmDialog
import com.trackr.ui.components.elder.ElderLineBadge
import com.trackr.ui.components.elder.ShowTransitCodeButton
import com.trackr.ui.components.message.HostMessage
import com.trackr.ui.components.message.UserMessageHost
import com.trackr.ui.components.transitcode.TransitCodeChooserSheet
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.vectorResource

/** 测试用的 tag */
internal object ElderBusHomeTags {
    const val LIST = "elder_home_list"
    const val CITY = "elder_home_city"
    const val SETTINGS = "elder_home_settings"
    const val SEARCH = "elder_home_search"
    const val TRACKING = "elder_home_tracking"
    const val STOP_TRACKING = "elder_home_stop_tracking"
    const val TRACKING_READ_ALOUD = "elder_home_tracking_read_aloud"
    fun readAloud(key: String) = "elder_home_read_$key"
    fun favorite(key: String) = "elder_home_fav_$key"
}

/** 长辈版数据源首页：大搜索框、收藏、追踪提醒与 API 线路；底部保留乘车码入口。 */
@Composable
fun ElderBusHomeScreen(
    state: BusHomeUiState,
    onEvent: (BusHomeEvent) -> Unit,
    modifier: Modifier = Modifier
) {
    // 长辈版没有分组 chips：总是列全部收藏。标准版选过分组时（ViewModel 是同一个）按「全部」重算，不改标准版的选择
    val favorites = remember(state.favoriteRows, state.selectedGroupId, state.favoriteItems, state.favoritesRealtime) {
        if (state.selectedGroupId == null) state.favoriteRows else BusHomeMapper.favoriteRows(state.copy(selectedGroupId = null))
    }
    // 要结束哪一张追踪卡（长辈版多一步确认）；存 key，转屏重建后还在
    var confirmStopKey by rememberSaveable { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val showBackToTop by rememberShowHomeBackToTop(listState)
    val scope = rememberCoroutineScope()

    Scaffold(
        modifier = modifier,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            ElderHomeTopBar(

                onSettingsClick = { onEvent(BusHomeEvent.OpenSettings) }
            )
        },
        bottomBar = { ShowTransitCodeButton(onClick = { onEvent(BusHomeEvent.TransitCodeClicked) }) },
        floatingActionButton = {
            if (showBackToTop) {
                HomeBackToTopButton(onClick = { scope.launch { listState.animateScrollToItem(0) } }, modifier = Modifier.size(ElderButtonHeight))
            }
        }
    ) { innerPadding ->
        val dimens = TrackrTheme.dimens
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag(ElderBusHomeTags.LIST),
            contentPadding = PaddingValues(
                start = dimens.screenPadding,
                end = dimens.screenPadding,
                top = innerPadding.calculateTopPadding(),
                bottom = innerPadding.calculateBottomPadding() + dimens.spaceL + if (showBackToTop) 72.dp else 0.dp
            ),
            verticalArrangement = Arrangement.spacedBy(dimens.spaceM)
        ) {
            item(key = "source", contentType = "source") {
                com.trackr.feature.bus.home.DataSourceStatus(state, onEvent)
            }
            if (state.sourceConfigured) {
            item(key = "search", contentType = "search") {
                ElderSearchEntry(onClick = { onEvent(BusHomeEvent.OpenSearch) })
            }

            // 同时追多项时一项一张卡，各自点进自己的线路页
            state.trackingCards.forEach { card ->
                item(key = card.key, contentType = "tracking") {
                    ElderTrackingCard(
                        card = card,
                        onOpen = { onEvent(BusHomeEvent.OpenLine(card.open)) },
                        onReadAloud = { onEvent(BusHomeEvent.ReadAloud(card.spoken)) },
                        onStop = { confirmStopKey = card.key }
                    )
                }
            }

            elderFavorites(rows = favorites, expanded = state.isFavoritesExpanded, onEvent = onEvent)

            cityLinesSection(state, onEvent)
            }
        }
    }

    val confirmStop = confirmStopKey?.let { key -> state.trackingCards.firstOrNull { it.key == key } }
    confirmStop?.let { card ->
        ElderConfirmDialog(
            text = stringResource(BusRes.string.bus_elder_stop_tracking_confirm),
            confirmText = stringResource(BusRes.string.bus_elder_stop_tracking),
            dismissText = stringResource(BusRes.string.bus_elder_keep_tracking),
            onConfirm = {
                confirmStopKey = null
                onEvent(BusHomeEvent.StopTracking(card.sessionId, card.watchLineId))
            },
            onDismiss = { confirmStopKey = null }
        )
    }

    // 一次性消息：长辈版不用会自己消失的提示条，点「知道了」才算显示过（UserMessageHost 按长辈主题选常驻提示）
    UserMessageHost(
        message = state.userMessages.firstOrNull()?.let { HostMessage(key = it.id, text = it.elderText ?: it.text) },
        onResult = { key, _ -> onEvent(BusHomeEvent.MessageShown(key as Long)) }
    )

    if (state.isTransitCodeSheetOpen) {
        TransitCodeChooserSheet(
            onDismiss = { onEvent(BusHomeEvent.TransitCodeSheetDismissed) },
            onSelect = { provider, save -> onEvent(BusHomeEvent.TransitCodeChosen(provider, save)) }
        )
    }
}

/** 顶栏：公交与设置入口，不提供城市选择。 */
@Composable
private fun ElderHomeTopBar(onSettingsClick: () -> Unit) {
    val dimens = TrackrTheme.dimens
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(horizontal = dimens.spaceS, vertical = dimens.spaceXs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("公交", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = dimens.spaceS))
        Spacer(modifier = Modifier.weight(1f))
        TextButton(
            onClick = onSettingsClick,
            modifier = Modifier
                .heightIn(min = ElderButtonHeight)
                .widthIn(min = ElderButtonHeight)
                .testTag(ElderBusHomeTags.SETTINGS)
        ) {
            Icon(imageVector = vectorResource(Res.drawable.ic_person), contentDescription = null, modifier = Modifier.size(28.dp))
            Spacer(modifier = Modifier.width(dimens.spaceXs))
            Text(text = stringResource(BusRes.string.bus_home_settings), style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun ElderSearchEntry(onClick: () -> Unit) {
    val dimens = TrackrTheme.dimens
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ElderButtonHeight)
            .testTag(ElderBusHomeTags.SEARCH)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = dimens.spaceL, vertical = dimens.spaceM),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = vectorResource(Res.drawable.ic_search),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp)
            )
            Spacer(modifier = Modifier.width(dimens.spaceM))
            Text(
                text = stringResource(BusRes.string.bus_elder_search_hint),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** 正在提醒的车：标题、最先到的大字、一句说明、「读给我听」（在车上时不给）+「不用叫了」。点卡片去线路页 */
@Composable
private fun ElderTrackingCard(card: TrackingCardUi, onOpen: () -> Unit, onReadAloud: () -> Unit, onStop: () -> Unit) {
    val dimens = TrackrTheme.dimens
    Surface(
        onClick = onOpen,
        shape = MaterialTheme.shapes.large,
        color = TrackrTheme.colors.goContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(ElderBusHomeTags.TRACKING)
    ) {
        Column(
            modifier = Modifier.padding(dimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(dimens.spaceS)
        ) {
            Text(text = card.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            card.vehiclePlate?.let { plate ->
                Text(text = plate, style = MaterialTheme.typography.bodyLarge)
            }
            ElderArrival(arrival = card.arrival, detail = card.detail)
            card.vehiclePosition?.let { position ->
                Text(text = position, style = MaterialTheme.typography.bodyLarge)
            }
            if (card.spoken.isNotBlank()) {
                ElderButton(
                    text = stringResource(BusRes.string.bus_elder_read_aloud),
                    onClick = onReadAloud,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(ElderBusHomeTags.TRACKING_READ_ALOUD)
                )
            }
            ElderButton(
                text = stringResource(BusRes.string.bus_elder_stop_tracking),
                onClick = onStop,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(ElderBusHomeTags.STOP_TRACKING)
            )
        }
    }
}

@Composable
private fun ElderSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = TrackrTheme.dimens.spaceS)
    )
}

/** 「我常坐的车」：一张卡一辆车（路线也一张卡）。没收藏时一句话教怎么收藏 */
private fun LazyListScope.elderFavorites(rows: List<FavoriteRowUi>, expanded: Boolean, onEvent: (BusHomeEvent) -> Unit) {
    item(key = "fav_title", contentType = "section_title") {
        FavoritesTitle(stringResource(BusRes.string.bus_elder_favorites_title), rows.size, expanded,
            onToggle = { onEvent(BusHomeEvent.ToggleFavoritesExpanded) }, modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold))
    }
    if (rows.isEmpty()) {
        item(key = "fav_empty", contentType = "empty_hint") {
            Text(
                text = stringResource(BusRes.string.bus_elder_favorites_empty),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }
    items(
        items = rows.visibleFavorites(expanded),
        key = { it.key },
        contentType = {
            when (it) {
                is FavoriteRowUi.Stop -> "fav_stop"
                is FavoriteRowUi.Route -> "fav_route"
                is FavoriteRowUi.Station -> "fav_station"
            }
        }
    ) { row ->
        FavoriteDeleteConfirmation(row, onEvent) { onLongClick ->
            when (row) {
                is FavoriteRowUi.Stop -> ElderFavoriteStopCard(
                    row,
                    onClick = { onEvent(BusHomeEvent.OpenLine(row.open)) },
                    onLongClick = onLongClick,
                    onReadAloud = { onEvent(BusHomeEvent.ReadAloud(row.spoken)) }
                )
                is FavoriteRowUi.Route -> ElderFavoriteRouteCard(row, onClick = { onEvent(BusHomeEvent.OpenRoute(row.routeId)) }, onLongClick = onLongClick)
                is FavoriteRowUi.Station -> ElderFavoriteStationCard(
                    row,
                    onClick = { onEvent(BusHomeEvent.OpenStop(row.open)) },
                    onLongClick = onLongClick,
                    onReadAloud = { onEvent(BusHomeEvent.ReadAloud(row.spoken)) }
                )
            }
        }
    }
}

/** 一辆车：「325」「科技园站上车」「→ 科技园」+ 大字到站 +「读给我听」 */
@Composable
private fun ElderFavoriteStopCard(row: FavoriteRowUi.Stop, onClick: () -> Unit, onLongClick: () -> Unit, onReadAloud: () -> Unit) {
    val dimens = TrackrTheme.dimens
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(ElderBusHomeTags.favorite(row.key))
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick,
                onLongClickLabel = stringResource(Res.string.action_delete))
    ) {
        Column(
            modifier = Modifier.padding(dimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(dimens.spaceXs)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ElderLineBadge(name = row.lineName)
                Spacer(modifier = Modifier.width(dimens.spaceM))
                Text(text = row.boardText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Text(text = row.direction, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ElderArrival(arrival = row.arrival)
            ElderButton(
                text = stringResource(BusRes.string.bus_elder_read_aloud),
                onClick = onReadAloud,
                enabled = row.spoken.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(ElderBusHomeTags.readAloud(row.key))
            )
        }
    }
}

@Composable
private fun ElderFavoriteStationCard(row: FavoriteRowUi.Station, onClick: () -> Unit, onLongClick: () -> Unit, onReadAloud: () -> Unit) {
    val dimens = TrackrTheme.dimens
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(ElderBusHomeTags.favorite(row.key))
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick,
                onLongClickLabel = stringResource(Res.string.action_delete))
    ) {
        Column(
            modifier = Modifier.padding(dimens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(dimens.spaceS)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = row.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Icon(imageVector = vectorResource(Res.drawable.ic_chevron_right), contentDescription = null, modifier = Modifier.size(32.dp))
            }
            when (row.status) {
                StationStatus.Loading -> Text(
                    text = stringResource(BusRes.string.bus_station_loading),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                StationStatus.NotFound -> Text(
                    text = stringResource(BusRes.string.bus_station_not_found),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                StationStatus.Ready -> row.lines.forEach { line ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ElderLineBadge(name = line.lineName)
                            Spacer(modifier = Modifier.width(dimens.spaceM))
                            Text(text = line.direction, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        }
                        ElderArrivalLine(arrival = line.arrival)
                    }
                }
            }
            if (row.status == StationStatus.Ready) {
                ElderButton(
                    text = stringResource(BusRes.string.bus_elder_read_aloud),
                    onClick = onReadAloud,
                    enabled = row.spoken.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(ElderBusHomeTags.readAloud(row.key))
                )
            }
        }
    }
}

/** 收藏的路线：「家 → 公司」「325 › 19 · 换乘 1 次」，点了看路线详情（没有地图规划，Q10） */
@Composable
private fun ElderFavoriteRouteCard(row: FavoriteRowUi.Route, onClick: () -> Unit, onLongClick: () -> Unit) {
    val dimens = TrackrTheme.dimens
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ElderButtonHeight)
            .testTag(ElderBusHomeTags.favorite(row.key))
            .clip(MaterialTheme.shapes.large)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick,
                onLongClickLabel = stringResource(Res.string.action_delete))
    ) {
        Row(modifier = Modifier.padding(dimens.cardPadding), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = row.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (row.linesText.isNotBlank()) {
                    Text(text = row.linesText, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Icon(imageVector = vectorResource(Res.drawable.ic_chevron_right), contentDescription = null, modifier = Modifier.size(32.dp))
        }
    }
}

/** 附近站里一条线的到站：大字（按颜色）+ 小字，一行放不下就换行 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun ElderArrivalLine(arrival: ArrivalUi) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(TrackrTheme.dimens.spaceS),
        verticalArrangement = Arrangement.Bottom,
        itemVerticalAlignment = Alignment.Bottom
    ) {
        Text(
            text = arrival.big,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = arrivalToneColor(arrival.tone)
        )
        if (arrival.small.isNotBlank()) {
            Text(
                text = arrival.small,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
