package com.hamp.vid.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.NorthWest
import androidx.compose.material.icons.outlined.Search
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import com.hamp.vid.ui.theme.HampVidSemantic

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    onOpenVideo: (LiveVideo) -> Unit,
    onSaveOfflineVideo: ((LiveVideo) -> Unit)? = null,
    onMoreVideo: ((LiveVideo) -> Unit)? = null,
    onOpenChannel: (String, String, String) -> Unit = { _, _, _ -> },
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val progressById = remember(history) { history.associate { it.videoId to it.progress } }
    val focusManager = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val pullToRefreshState = rememberPullToRefreshState()
    val normalizedQuery = state.query.trim()
    val isSearching = normalizedQuery.length >= 2
    var lastScrolledQuery by rememberSaveable { mutableStateOf(state.resultsQuery) }

    LaunchedEffect(Unit) {
        if (state.query.isBlank()) {
            focusRequester.requestFocus()
        }
    }
    LaunchedEffect(state.resultsQuery) {
        if (state.resultsQuery.isNotBlank() && state.resultsQuery != lastScrolledQuery) {
            lastScrolledQuery = state.resultsQuery
            listState.scrollToItem(0)
        }
    }
    val errorSnackbarController = com.hamp.vid.ui.components.rememberErrorSnackbarController(snackbarHostState)
    LaunchedEffect(state.refreshError, state.refreshErrorDetail) {
        val detail = state.refreshErrorDetail
        val msg = state.refreshError
        if (detail != null || msg != null) {
            val mapped = detail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                rawMessage = msg,
                context = com.hamp.vid.domain.ErrorContext.SEARCH
            )
            viewModel.clearRefreshError()
            errorSnackbarController.show(mapped)
        }
    }
    com.hamp.vid.ui.components.ErrorDetailsSheetHost(errorSnackbarController)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            com.hamp.vid.ui.components.HampVidTopBarSurface {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = 4.dp, end = 14.dp, top = 8.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("search_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = { viewModel.updateQuery(it) },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.search_placeholder),
                                color = HampVidSemantic.colors.foregroundMuted
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        },
                        trailingIcon = {
                            if (state.query.isNotEmpty()) {
                                IconButton(
                                    onClick = { viewModel.updateQuery("") },
                                    modifier = Modifier.testTag("search_clear_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.cd_clear_search),
                                        tint = HampVidSemantic.colors.foregroundMuted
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
                            .weight(1f)
                            .focusRequester(focusRequester)
                            .testTag("search_input")
                    )
                }
            }

            if (isSearching && state.showSearchSuggestions && state.suggestions.isNotEmpty() && state.resultsQuery != normalizedQuery) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .testTag("search_suggestions_list")
                ) {
                    val visibleSuggestions = state.suggestions.take(8)
                    visibleSuggestions.forEachIndexed { idx, suggestion ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(role = Role.Button) {
                                    focusManager.clearFocus()
                                    viewModel.selectSuggestion(suggestion)
                                }
                                .padding(start = 16.dp, end = 4.dp)
                                .testTag("search_suggestion_row_$idx"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Search,
                                contentDescription = null,
                                tint = HampVidSemantic.colors.foregroundMuted,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = suggestion,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { viewModel.fillQueryWithSuggestion(suggestion) },
                                modifier = Modifier.testTag("search_suggestion_fill_$idx")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.NorthWest,
                                    contentDescription = "Fill search with $suggestion",
                                    tint = HampVidSemantic.colors.foregroundMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        if (idx < visibleSuggestions.lastIndex) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
                }
            }

            if (!isSearching) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.search_quick_topics),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        viewModel.quickTopics.forEach { topic ->
                            HampVidCategoryChip(
                                label = topic,
                                selected = false,
                                onClick = {
                                    focusManager.clearFocus()
                                    viewModel.searchTopicNow(topic)
                                },
                                testTag = "search_topic_${topic.lowercase()}"
                            )
                        }
                    }
                }
            } else {
                val visibleResults = if (state.resultsQuery == normalizedQuery) state.results else emptyList()
                BoxWithConstraints(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val columnCount = when {
                        maxWidth >= 1200.dp -> 3
                        maxWidth >= 840.dp -> 2
                        else -> 1
                    }
                    val resultRows = remember(visibleResults, columnCount) {
                        if (columnCount > 1) visibleResults.chunked(columnCount) else emptyList()
                    }
                    PullToRefreshBox(
                        isRefreshing = state.isRefreshing,
                        onRefresh = { viewModel.refreshSearch() },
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
                            .fillMaxSize()
                            .testTag("search_pull_to_refresh")
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = if (columnCount > 1) 1280.dp else 720.dp)
                                .align(Alignment.TopCenter),
                            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
                        ) {
                            when {
                                state.isLoading -> {
                                    item(key = "loading") {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 48.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                                            Text(
                                                text = stringResource(R.string.search_loading),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                state.error != null || state.errorDetail != null -> {
                                    item(key = "error") {
                                        val mappedError = remember(state.error, state.errorDetail) {
                                            state.errorDetail ?: com.hamp.vid.data.AppErrorMapper.fromMessage(
                                                rawMessage = state.error,
                                                context = com.hamp.vid.domain.ErrorContext.SEARCH
                                            )
                                        }
                                        com.hamp.vid.ui.components.FriendlyErrorCard(
                                            error = mappedError,
                                            onRetry = { viewModel.retrySearch() },
                                            testTagPrefix = "search_error",
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 28.dp)
                                        )
                                    }
                                }

                                visibleResults.isEmpty() -> {
                                    item(key = "empty") {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 64.dp, start = 24.dp, end = 24.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Search,
                                                contentDescription = null,
                                                tint = HampVidSemantic.colors.foregroundMuted,
                                                modifier = Modifier.size(38.dp)
                                            )
                                            Text(
                                                text = stringResource(R.string.search_empty_title),
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onBackground
                                            )
                                            Text(
                                                text = stringResource(R.string.search_empty_detail),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }
                                }

                                columnCount > 1 -> {
                                    items(resultRows, key = { row -> row.joinToString("_") { it.id } }) { row ->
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
                                    items(visibleResults, key = { it.id }) { video ->
                                        VideoCard(
                                            video = video,
                                            progress = progressById[video.id],
                                            onClick = { onOpenVideo(video) },
                                            onMoreClick = onMoreVideo?.let { handler -> { handler(video) } },
                                            onChannelClick = if (video.channel.isNotBlank() || video.channelId.isNotBlank()) {
                                                { onOpenChannel(video.channelId, video.channel, video.channelAvatar) }
                                            } else null
                                        )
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
