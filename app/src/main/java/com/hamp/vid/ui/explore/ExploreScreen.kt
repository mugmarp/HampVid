package com.hamp.vid.ui.explore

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hamp.vid.R
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.ui.components.HampVidCategoryChip
import com.hamp.vid.ui.components.VideoCard
import com.hamp.vid.ui.theme.HampVidColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreScreen(
    viewModel: ExploreViewModel,
    onOpenVideo: (LiveVideo) -> Unit,
    reselectToken: Long = 0L,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val progressById = remember(history) { history.associate { it.videoId to it.progress } }
    val focusManager = LocalFocusManager.current
    val normalizedQuery = state.query.trim()
    val isSearching = normalizedQuery.length >= 2
    val pullToRefreshState = rememberPullToRefreshState()
    val trendingListState = rememberLazyListState()
    val searchListState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    var wasRefreshing by remember { mutableStateOf(false) }

    LaunchedEffect(reselectToken) {
        if (reselectToken > 0L) {
            if (isSearching) {
                if (searchListState.firstVisibleItemIndex == 0 && searchListState.firstVisibleItemScrollOffset == 0) {
                    viewModel.refreshSearch()
                } else {
                    searchListState.animateScrollToItem(0)
                }
            } else {
                if (trendingListState.firstVisibleItemIndex == 0 && trendingListState.firstVisibleItemScrollOffset == 0) {
                    viewModel.refreshTrending()
                } else {
                    trendingListState.animateScrollToItem(0)
                }
            }
        }
    }
    LaunchedEffect(state.trendingRefreshing, state.trendingRefreshError) {
        if (wasRefreshing && !state.trendingRefreshing && state.trendingRefreshError == null) {
            trendingListState.animateScrollToItem(0)
        }
        wasRefreshing = state.trendingRefreshing
    }
    LaunchedEffect(state.trendingRefreshError) {
        val msg = state.trendingRefreshError
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearTrendingRefreshError()
        }
    }
    LaunchedEffect(state.searchRefreshError) {
        val msg = state.searchRefreshError
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSearchRefreshError()
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
    Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = { viewModel.updateQuery(it) },
                placeholder = {
                    Text(
                        text = stringResource(R.string.explore_search_placeholder),
                        color = HampVidColors.ForegroundMuted
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = stringResource(R.string.cd_search_videos),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingIcon = {
                    if (state.query.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.updateQuery("") },
                            modifier = Modifier.testTag("explore_clear_search_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.cd_clear_search),
                                tint = HampVidColors.ForegroundMuted
                            )
                        }
                    }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        focusManager.clearFocus()
                        viewModel.submitSearchNow()
                    }
                ),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                    focusedTextColor = MaterialTheme.colorScheme.onBackground,
                    unfocusedTextColor = MaterialTheme.colorScheme.onBackground,
                    cursorColor = MaterialTheme.colorScheme.primary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 840.dp)
                    .testTag("explore_search_input")
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)

        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            val columnCount = when {
                maxWidth >= 1200.dp -> 3
                maxWidth >= 840.dp -> 2
                else -> 1
            }

            if (isSearching) {
                val visibleResults = if (state.resultsQuery == normalizedQuery) state.results else emptyList()
                val resultRows = remember(visibleResults, columnCount) {
                    if (columnCount > 1) visibleResults.chunked(columnCount) else emptyList()
                }
                PullToRefreshBox(
                    isRefreshing = state.searchRefreshing,
                    onRefresh = { viewModel.refreshSearch() },
                    state = pullToRefreshState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = pullToRefreshState,
                            isRefreshing = state.searchRefreshing,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("explore_search_pull_to_refresh")
                ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                LazyColumn(
                    state = searchListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = if (columnCount > 1) 1280.dp else 720.dp),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
                ) {
                    item(key = "search_category_chips") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(viewModel.categories, key = { it }) { category ->
                                HampVidCategoryChip(
                                    label = category,
                                    selected = normalizedQuery.equals(category, ignoreCase = true),
                                    onClick = {
                                        focusManager.clearFocus()
                                        viewModel.searchCategoryNow(category)
                                    },
                                    testTag = "explore_search_category_${category.lowercase()}"
                                )
                            }
                        }
                    }
                    when {
                        state.searchLoading -> {
                            item(key = "search_loading") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 36.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                    Text(
                                        text = stringResource(R.string.explore_searching),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        state.searchError != null -> {
                            item(key = "search_error") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 24.dp, vertical = 36.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CloudOff,
                                        contentDescription = null,
                                        tint = HampVidColors.ForegroundMuted,
                                        modifier = Modifier.size(34.dp)
                                    )
                                    Text(
                                        text = state.searchError.orEmpty(),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                    Button(
                                        onClick = { viewModel.retrySearch() },
                                        shape = RoundedCornerShape(18.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                        modifier = Modifier.testTag("explore_retry_search_button")
                                    ) {
                                        Text(stringResource(R.string.action_try_again), style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }

                        visibleResults.isEmpty() -> {
                            item(key = "search_empty") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 80.dp, start = 24.dp, end = 24.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Search,
                                        contentDescription = null,
                                        tint = HampVidColors.ForegroundMuted,
                                        modifier = Modifier.size(42.dp)
                                    )
                                    Text(
                                        text = "No results for \"$normalizedQuery\"",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }

                        columnCount > 1 -> {
                            items(resultRows, key = { row -> row.first().id }) { row ->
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
                            items(visibleResults, key = { it.id }) { video ->
                                VideoCard(
                                    video = video,
                                    progress = progressById[video.id],
                                    onClick = { onOpenVideo(video) }
                                )
                            }
                        }
                    }
                }
                }
                }
            } else {
                val trendingRows = remember(state.trendingVideos, columnCount) {
                    if (columnCount > 1) state.trendingVideos.chunked(columnCount) else emptyList()
                }
                PullToRefreshBox(
                    isRefreshing = state.trendingRefreshing,
                    onRefresh = { viewModel.refreshTrending() },
                    state = pullToRefreshState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = pullToRefreshState,
                            isRefreshing = state.trendingRefreshing,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("explore_pull_to_refresh")
                ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                LazyColumn(
                    state = trendingListState,
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = if (columnCount > 1) 1280.dp else 720.dp),
                    contentPadding = PaddingValues(top = 20.dp, bottom = 24.dp)
                ) {
                    item(key = "browse_categories") {
                        Column(modifier = Modifier.padding(bottom = 14.dp)) {
                            Text(
                                text = stringResource(R.string.explore_browse_categories),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.padding(horizontal = 14.dp)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(viewModel.categories, key = { it }) { category ->
                                    HampVidCategoryChip(
                                        label = category,
                                        selected = false,
                                        onClick = {
                                            focusManager.clearFocus()
                                            viewModel.searchCategoryNow(category)
                                        },
                                        testTag = "explore_category_${category.lowercase()}"
                                    )
                                }
                            }
                        }
                    }

                    item(key = "discover_heading") {
                        Text(
                            text = stringResource(R.string.explore_discover_videos),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }

                    when {
                        state.trendingLoading -> {
                            item(key = "trending_loading") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 32.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                    Text(
                                        text = stringResource(R.string.explore_loading_recommendations),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        state.trendingError != null -> {
                            item(key = "trending_error") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 24.dp, vertical = 32.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CloudOff,
                                        contentDescription = null,
                                        tint = HampVidColors.ForegroundMuted,
                                        modifier = Modifier.size(34.dp)
                                    )
                                    Text(
                                        text = state.trendingError.orEmpty(),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        textAlign = TextAlign.Center
                                    )
                                    Button(
                                        onClick = { viewModel.retryTrending() },
                                        shape = RoundedCornerShape(18.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                        modifier = Modifier.testTag("explore_retry_trending_button")
                                    ) {
                                        Text(stringResource(R.string.action_try_again), style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }

                        state.trendingVideos.isEmpty() -> {
                            item(key = "trending_empty") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 60.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = stringResource(R.string.explore_no_recommendations),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        columnCount > 1 -> {
                            items(trendingRows, key = { row -> row.first().id }) { row ->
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
                            items(state.trendingVideos, key = { it.id }) { video ->
                                VideoCard(
                                    video = video,
                                    progress = progressById[video.id],
                                    onClick = { onOpenVideo(video) }
                                )
                            }
                        }
                    }
                }
                }
                }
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
