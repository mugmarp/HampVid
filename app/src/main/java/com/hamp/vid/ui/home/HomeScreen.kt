package com.hamp.vid.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.R
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.ui.components.HampVidCategoryChip
import com.hamp.vid.ui.components.VideoCard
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
    reselectToken: Long = 0L,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val progressById = remember(history) { history.associate { it.videoId to it.progress } }
    val displayVideos = state.videos
    val displayShorts = state.shorts
    val isShortsCategory = state.selectedCategory == "Shorts"
    val pullToRefreshState = rememberPullToRefreshState()
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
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
    val errorSnackbarController = com.hamp.vid.ui.components.rememberErrorSnackbarController(snackbarHostState)
    LaunchedEffect(state.refreshError, state.refreshErrorDetail) {
        val detail = state.refreshErrorDetail
        val msg = state.refreshError
        if (detail != null || msg != null) {
            val mapped = detail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                rawMessage = msg,
                context = com.hamp.vid.domain.ErrorContext.HOME_FEED
            )
            viewModel.clearRefreshError()
            errorSnackbarController.show(mapped)
        }
    }
    com.hamp.vid.ui.components.ErrorDetailsSheetHost(errorSnackbarController)

    var topBarHeightPx by remember { mutableStateOf(0) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val topBarHeightDp = with(density) { topBarHeightPx.toDp() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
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
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = topBarHeightDp)
                )
            },
            modifier = Modifier
                .fillMaxSize()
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
                val videoRows = remember(displayVideos, columnCount) {
                    if (columnCount > 1) displayVideos.chunked(columnCount) else emptyList()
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
                    contentPadding = PaddingValues(top = topBarHeightDp, bottom = 24.dp)
                ) {
                        item(key = "category_chips") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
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

                        if (state.selectedCategory == "All" && !state.isLoading && state.error == null) {
                            item(key = "discovery_mix_banner") {
                                val bannerText = when {
                                    state.isPersonalized && state.feedMode == com.hamp.vid.data.FeedMode.FOR_YOU ->
                                        "For You · Based on your watching, likes & subscriptions"
                                    state.isPersonalized && state.feedMode == com.hamp.vid.data.FeedMode.BALANCED ->
                                        "Balanced · Your interests mixed with fresh topics"
                                    state.feedMode == com.hamp.vid.data.FeedMode.EXPLORE ->
                                        "Explore · Broad discovery mix"
                                    state.isDiscoveryMix -> stringResource(R.string.home_discovery_banner)
                                    else -> null
                                }
                                if (bannerText != null) {
                                    Text(
                                        text = bannerText,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 4.dp)
                                            .testTag("home_feed_mode_banner")
                                    )
                                }
                            }
                        }

                        when {
                            state.isLoading -> {
                                item(key = "loading_state") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 28.dp, vertical = 48.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                        Text(
                                            text = stringResource(R.string.home_loading_videos),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            state.error != null || state.errorDetail != null -> {
                                item(key = "error_state") {
                                    val mappedError = remember(state.error, state.errorDetail) {
                                        state.errorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                                            rawMessage = state.error,
                                            context = com.hamp.vid.domain.ErrorContext.HOME_FEED
                                        )
                                    }
                                    com.hamp.vid.ui.components.FriendlyErrorCard(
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
                                            .padding(horizontal = 28.dp, vertical = 44.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.VideocamOff,
                                            contentDescription = null,
                                            tint = HampVidSemantic.colors.foregroundMuted,
                                            modifier = Modifier.size(36.dp)
                                        )
                                        Text(
                                            text = "No Shorts right now",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                        Text(
                                            text = "Pull to refresh to check for new short videos.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }

                            isShortsCategory -> {
                                item(key = "shorts_tab_header") {
                                    ShortsSectionHeader(title = "Shorts")
                                }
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

                            displayVideos.isEmpty() && displayShorts.isEmpty() -> {
                                item(key = "empty_state") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 28.dp, vertical = 44.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.VideocamOff,
                                            contentDescription = null,
                                            tint = HampVidSemantic.colors.foregroundMuted,
                                            modifier = Modifier.size(36.dp)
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
                                    }
                                }
                            }

                            columnCount > 1 -> {
                                val headRows = videoRows.take(1)
                                val tailRows = videoRows.drop(1)
                                items(headRows, key = { row -> row.joinToString("_") { it.id } }) { row ->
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
                                                onClick = { onOpenVideo(video) },
                                                onSaveOffline = onSaveOfflineVideo?.let { handler -> { handler(video) } },
                                                onMoreClick = onMoreVideo?.let { handler -> { handler(video) } },
                                                roundedThumbnail = true,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        repeat(columnCount - row.size) {
                                            Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                                if (state.selectedCategory == "All" && shelfShortRows.isNotEmpty()) {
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
                                        Spacer(modifier = Modifier.padding(bottom = 14.dp))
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
                                                onClick = { onOpenVideo(video) },
                                                onSaveOffline = onSaveOfflineVideo?.let { handler -> { handler(video) } },
                                                onMoreClick = onMoreVideo?.let { handler -> { handler(video) } },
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
                                val headVideos = displayVideos.take(1)
                                val tailVideos = displayVideos.drop(1)
                                items(headVideos, key = { it.id }) { video ->
                                    VideoCard(
                                        video = video,
                                        progress = progressById[video.id],
                                        onClick = { onOpenVideo(video) },
                                        onSaveOffline = onSaveOfflineVideo?.let { handler -> { handler(video) } },
                                        onMoreClick = onMoreVideo?.let { handler -> { handler(video) } }
                                    )
                                }
                                if (state.selectedCategory == "All" && shelfShortRows.isNotEmpty()) {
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
                                        Spacer(modifier = Modifier.padding(bottom = 14.dp))
                                    }
                                }
                                items(tailVideos, key = { it.id }) { video ->
                                    VideoCard(
                                        video = video,
                                        progress = progressById[video.id],
                                        onClick = { onOpenVideo(video) },
                                        onSaveOffline = onSaveOfflineVideo?.let { handler -> { handler(video) } },
                                        onMoreClick = onMoreVideo?.let { handler -> { handler(video) } }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        com.hamp.vid.ui.components.HampVidTopBarSurface(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onGloballyPositioned { coords ->
                    val h = coords.size.height
                    if (h > 0 && h != topBarHeightPx) topBarHeightPx = h
                }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.testTag("home_logo")
                )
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
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp)
        )
    }
}
