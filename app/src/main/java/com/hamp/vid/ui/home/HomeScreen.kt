package com.hamp.vid.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.R
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.ui.components.ErrorDetailsSheetHost
import com.hamp.vid.ui.components.FriendlyErrorCard
import com.hamp.vid.ui.components.HampVidCategoryChip
import com.hamp.vid.ui.components.HampVidTopBarSurface
import com.hamp.vid.ui.components.VideoCard
import com.hamp.vid.ui.components.rememberErrorSnackbarController
import com.hamp.vid.ui.theme.HampVidSemantic

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onOpenVideo: (LiveVideo) -> Unit,
    onOpenShort: (shorts: List<LiveVideo>, index: Int) -> Unit = { shorts, index ->
        shorts.getOrNull(index)?.let(onOpenVideo)
    },
    onSaveOfflineVideo: ((LiveVideo) -> Unit)? = null,
    onMoreVideo: ((LiveVideo) -> Unit)? = null,
    onOpenSearch: () -> Unit,
    onOpenChannel: (String, String, String) -> Unit = { _, _, _ -> },
    externalSnackbarHostState: SnackbarHostState? = null,
    reselectToken: Long = 0L,
    onRevealBottomNav: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedVideoIds.collectAsStateWithLifecycle()
    val progressById = remember(history) { history.associate { it.videoId to it.progress } }
    val continueWatchingItems = remember(history) {
        history
            .filter { it.progress in 0.05f..0.89f && it.videoId.isNotBlank() }
            .distinctBy { it.videoId }
            .take(8)
    }

    val displayVideos = state.videos
    val displayShorts = state.shorts
    val isShortsCategory = state.selectedCategory == "Shorts"
    val showFeedModePill = state.selectedCategory == "All" || isShortsCategory
    val pullToRefreshState = rememberPullToRefreshState()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val atFeedEdge by remember {
        derivedStateOf {
            val atTop = listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
            val atBottom = listState.layoutInfo.totalItemsCount > 0 && !listState.canScrollForward
            atTop || atBottom
        }
    }
    val showBackToTop by remember {
        derivedStateOf { listState.firstVisibleItemIndex >= 4 }
    }
    LaunchedEffect(atFeedEdge) {
        if (atFeedEdge) onRevealBottomNav()
    }
    val localSnackbarHostState = remember { SnackbarHostState() }
    val activeSnackbarHostState = externalSnackbarHostState ?: localSnackbarHostState
    var showFeedModeSheet by remember { mutableStateOf(false) }
    var wasRefreshing by remember { mutableStateOf(false) }
    var lastScrolledCategory by rememberSaveable { mutableStateOf(state.selectedCategory) }

    LaunchedEffect(state.selectedCategory) {
        if (state.selectedCategory != lastScrolledCategory) {
            lastScrolledCategory = state.selectedCategory
            listState.scrollToItem(0)
        }
    }
    LaunchedEffect(reselectToken) {
        if (reselectToken > 0L && (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)) {
            listState.animateScrollToItem(0)
        }
    }
    LaunchedEffect(state.isRefreshing, state.refreshError) {
        if (wasRefreshing && !state.isRefreshing && state.refreshError == null) {
            listState.animateScrollToItem(0)
        }
        wasRefreshing = state.isRefreshing
    }

    val errorSnackbarController = rememberErrorSnackbarController(activeSnackbarHostState)
    LaunchedEffect(state.refreshError, state.refreshErrorDetail) {
        val detail = state.refreshErrorDetail
        val msg = state.refreshError
        if (detail != null || msg != null) {
            val mapped = detail ?: AppErrorMapper.fromMessage(
                rawMessage = msg,
                context = ErrorContext.HOME_FEED
            )
            viewModel.clearRefreshError()
            errorSnackbarController.show(mapped)
        }
    }
    ErrorDetailsSheetHost(errorSnackbarController)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Pinned top header with brand mark, interactive feed-mode pill, and search.
            HampVidTopBarSurface(
                borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(role = Role.Button) {
                                    onRevealBottomNav()
                                    if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                                        scope.launch { listState.animateScrollToItem(0) }
                                    }
                                }
                                .padding(horizontal = 2.dp, vertical = 4.dp)
                                .testTag("home_logo")
                        ) {
                            HampBrandMark(size = 26)
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            if (showFeedModePill) {
                                FeedModePill(
                                    feedMode = state.feedMode,
                                    isPersonalized = state.isPersonalized,
                                    onClick = { showFeedModeSheet = true }
                                )
                            }
                            IconButton(
                                onClick = onOpenSearch,
                                modifier = Modifier.testTag("home_search_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Search,
                                    contentDescription = stringResource(R.string.cd_search_videos),
                                    tint = MaterialTheme.colorScheme.onBackground
                                )
                            }
                        }
                    }

                    // Sticky pill category rail stays accessible while scrolling.
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(viewModel.categories, key = { it }) { category ->
                            HampVidCategoryChip(
                                label = category,
                                selected = state.selectedCategory == category,
                                onClick = { viewModel.selectCategory(category) },
                                testTag = "home_category_${category.lowercase()}"
                            )
                        }
                    }
                }
            }

            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = { viewModel.refresh() },
                state = pullToRefreshState,
                indicator = {
                    PullToRefreshDefaults.Indicator(
                        state = pullToRefreshState,
                        isRefreshing = state.isRefreshing,
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("home_pull_to_refresh")
            ) {
                BoxWithConstraints(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val columnCount = when {
                        maxWidth >= 1200.dp -> 3
                        maxWidth >= 840.dp -> 2
                        else -> 1
                    }
                    val shortsColumnCount = when {
                        maxWidth >= 1200.dp -> 4
                        maxWidth >= 840.dp -> 3
                        else -> 2
                    }
                    val isAllCategory = state.selectedCategory == "All"
                    val heroVideo = if (isAllCategory && columnCount == 1) displayVideos.firstOrNull() else null
                    val feedVideos = if (heroVideo != null) displayVideos.drop(1) else displayVideos
                    val videoRows = remember(feedVideos, columnCount) {
                        if (columnCount > 1) feedVideos.chunked(columnCount) else emptyList()
                    }
                    val shelfShorts = remember(displayShorts, shortsColumnCount) {
                        displayShorts.take(shortsColumnCount * 2).mapIndexed { idx, v -> idx to v }
                    }
                    val shelfShortRows = remember(shelfShorts, shortsColumnCount) {
                        shelfShorts.chunked(shortsColumnCount)
                    }
                    val allShortRows = remember(displayShorts, shortsColumnCount) {
                        displayShorts.mapIndexed { idx, v -> idx to v }.chunked(shortsColumnCount)
                    }

                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = if (columnCount > 1) 1280.dp else 720.dp),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp)
                    ) {
                        when {
                            state.isLoading -> {
                                item(key = "loading_skeleton") {
                                    HomeFeedSkeleton(isShortsTab = isShortsCategory)
                                }
                            }

                            state.error != null || state.errorDetail != null -> {
                                item(key = "error_state") {
                                    val mappedError = remember(state.error, state.errorDetail) {
                                        state.errorDetail ?: AppErrorMapper.fromMessage(
                                            rawMessage = state.error,
                                            context = ErrorContext.HOME_FEED
                                        )
                                    }
                                    FriendlyErrorCard(
                                        error = mappedError,
                                        onRetry = { viewModel.retry() },
                                        testTagPrefix = "home_error",
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 28.dp)
                                    )
                                }
                            }

                            isShortsCategory && displayShorts.isEmpty() -> {
                                item(key = "shorts_empty_state") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 28.dp, vertical = 48.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.VideocamOff,
                                            contentDescription = null,
                                            tint = HampVidSemantic.colors.foregroundMuted,
                                            modifier = Modifier.size(40.dp)
                                        )
                                        Text(
                                            text = "No Shorts right now",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                        Text(
                                            text = "Try refreshing or switch feed mode to explore more clips.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )
                                        Button(
                                            onClick = { viewModel.refresh() },
                                            modifier = Modifier.testTag("home_shorts_retry_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Refresh,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Refresh")
                                        }
                                    }
                                }
                            }

                            isShortsCategory -> {
                                items(
                                    items = allShortRows,
                                    key = { row -> "shorts_all_" + row.joinToString("_") { it.second.id } }
                                ) { row ->
                                    ShortsGridRow(
                                        shortsRow = row,
                                        columnCount = shortsColumnCount,
                                        onOpenShort = { idx -> onOpenShort(displayShorts, idx) },
                                        onMoreShort = onMoreVideo
                                    )
                                }
                            }

                            state.selectedCategory == "Subscriptions" && displayVideos.isEmpty() && displayShorts.isEmpty() -> {
                                item(key = "subscriptions_empty_state") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 28.dp, vertical = 48.dp)
                                            .testTag("home_subscriptions_empty_state"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.VideocamOff,
                                            contentDescription = null,
                                            tint = HampVidSemantic.colors.foregroundMuted,
                                            modifier = Modifier.size(40.dp)
                                        )
                                        Text(
                                            text = "No subscriptions yet",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                        Text(
                                            text = "Subscribe to channels from any video or channel page to see their latest uploads here.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )
                                        Button(
                                            onClick = { viewModel.selectCategory("All") },
                                            modifier = Modifier.testTag("home_subscriptions_explore_button")
                                        ) {
                                            Text("Explore videos")
                                        }
                                    }
                                }
                            }

                            displayVideos.isEmpty() && displayShorts.isEmpty() -> {
                                item(key = "empty_state") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 28.dp, vertical = 48.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.VideocamOff,
                                            contentDescription = null,
                                            tint = HampVidSemantic.colors.foregroundMuted,
                                            modifier = Modifier.size(40.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.home_empty_title),
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                        Text(
                                            text = stringResource(R.string.home_empty_detail),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )
                                        Button(
                                            onClick = { viewModel.refresh() },
                                            modifier = Modifier.testTag("home_empty_retry_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Refresh,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Refresh")
                                        }
                                    }
                                }
                            }

                            columnCount > 1 -> {
                                if (isAllCategory && continueWatchingItems.isNotEmpty()) {
                                    item(key = "home_continue_watching") {
                                        ContinueWatchingShelf(
                                            items = continueWatchingItems,
                                            onOpenItem = onOpenVideo,
                                            onMoreItem = onMoreVideo
                                        )
                                    }
                                }
                                val headRows = videoRows.take(1)
                                val tailRows = videoRows.drop(1)
                                items(headRows, key = { row -> row.joinToString("_") { it.id } }) { row ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        row.forEach { video ->
                                            VideoCard(
                                                video = video,
                                                progress = progressById[video.id],
                                                isDownloaded = video.id in downloadedIds,
                                                onClick = { onOpenVideo(video) },
                                                onMoreClick = onMoreVideo?.let { handler -> { handler(video) } },
                                                onChannelClick = if (video.channel.isNotBlank() || video.channelId.isNotBlank()) {
                                                    { onOpenChannel(video.channelId, video.channel, video.channelAvatar) }
                                                } else null,
                                                roundedThumbnail = true,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        repeat(columnCount - row.size) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                                if (isAllCategory && shelfShortRows.isNotEmpty()) {
                                    item(key = "home_shorts_shelf_header") {
                                        ShortsSectionHeader(
                                            title = "Shorts",
                                            onSeeAll = { viewModel.selectCategory("Shorts") }
                                        )
                                    }
                                    items(
                                        items = shelfShortRows,
                                        key = { row -> "shorts_shelf_" + row.joinToString("_") { it.second.id } }
                                    ) { row ->
                                        ShortsGridRow(
                                            shortsRow = row,
                                            columnCount = shortsColumnCount,
                                            onOpenShort = { idx -> onOpenShort(displayShorts, idx) },
                                            onMoreShort = onMoreVideo
                                        )
                                    }
                                    item(key = "home_shorts_shelf_spacer") {
                                        Spacer(modifier = Modifier.padding(bottom = 12.dp))
                                    }
                                }
                                items(tailRows, key = { row -> row.joinToString("_") { it.id } }) { row ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                                    ) {
                                        row.forEach { video ->
                                            VideoCard(
                                                video = video,
                                                progress = progressById[video.id],
                                                isDownloaded = video.id in downloadedIds,
                                                onClick = { onOpenVideo(video) },
                                                onMoreClick = onMoreVideo?.let { handler -> { handler(video) } },
                                                onChannelClick = if (video.channel.isNotBlank() || video.channelId.isNotBlank()) {
                                                    { onOpenChannel(video.channelId, video.channel, video.channelAvatar) }
                                                } else null,
                                                roundedThumbnail = true,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        repeat(columnCount - row.size) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }

                            else -> {
                                if (heroVideo != null) {
                                    item(key = "hero_${heroVideo.id}") {
                                        HomeHeroCard(
                                            video = heroVideo,
                                            progress = progressById[heroVideo.id],
                                            isDownloaded = heroVideo.id in downloadedIds,
                                            onClick = { onOpenVideo(heroVideo) },
                                            onMoreClick = onMoreVideo?.let { handler -> { handler(heroVideo) } },
                                            onChannelClick = if (heroVideo.channel.isNotBlank() || heroVideo.channelId.isNotBlank()) {
                                                { onOpenChannel(heroVideo.channelId, heroVideo.channel, heroVideo.channelAvatar) }
                                            } else null
                                        )
                                    }
                                }
                                if (isAllCategory && continueWatchingItems.isNotEmpty()) {
                                    item(key = "home_continue_watching") {
                                        ContinueWatchingShelf(
                                            items = continueWatchingItems,
                                            onOpenItem = onOpenVideo,
                                            onMoreItem = onMoreVideo
                                        )
                                    }
                                }
                                if (isAllCategory && displayShorts.isNotEmpty()) {
                                    item(key = "home_shorts_shelf_header") {
                                        ShortsSectionHeader(
                                            title = "Shorts",
                                            onSeeAll = { viewModel.selectCategory("Shorts") }
                                        )
                                    }
                                    item(key = "home_shorts_peek_carousel") {
                                        ShortsPeekRow(
                                            shorts = displayShorts.take(10),
                                            onOpenShort = { idx -> onOpenShort(displayShorts, idx) },
                                            onMoreShort = onMoreVideo
                                        )
                                    }
                                    item(key = "home_shorts_shelf_divider") {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                            thickness = 0.5.dp,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                        )
                                    }
                                }
                                items(feedVideos, key = { it.id }) { video ->
                                    VideoCard(
                                        video = video,
                                        progress = progressById[video.id],
                                        isDownloaded = video.id in downloadedIds,
                                        onClick = { onOpenVideo(video) },
                                        onMoreClick = onMoreVideo?.let { handler -> { handler(video) } },
                                        onChannelClick = if (video.channel.isNotBlank() || video.channelId.isNotBlank()) {
                                            { onOpenChannel(video.channelId, video.channel, video.channelAvatar) }
                                        } else null,
                                        roundedThumbnail = true,
                                        horizontalInset = 14.dp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = showBackToTop,
            enter = fadeIn() + scaleIn(initialScale = 0.9f),
            exit = fadeOut() + scaleOut(targetScale = 0.9f),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 16.dp, bottom = 16.dp)
        ) {
            Surface(
                onClick = {
                    onRevealBottomNav()
                    scope.launch { listState.animateScrollToItem(0) }
                },
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                tonalElevation = 4.dp,
                shadowElevation = 6.dp,
                border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("home_scroll_to_top_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowUp,
                        contentDescription = "Back to top",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Top",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        if (externalSnackbarHostState == null) {
            SnackbarHost(
                hostState = localSnackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
            )
        }
    }

    if (showFeedModeSheet) {
        FeedModePickerSheet(
            currentMode = state.feedMode,
            onSelectMode = { mode -> viewModel.setFeedMode(mode) },
            onDismiss = { showFeedModeSheet = false }
        )
    }
}
