package com.hamp.vid.ui.channel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.hamp.vid.data.AppErrorMapper
import com.hamp.vid.domain.ChannelProfile
import com.hamp.vid.domain.ChannelTab
import com.hamp.vid.domain.ErrorContext
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.ui.components.FriendlyErrorCard
import com.hamp.vid.ui.components.VideoCard
import com.hamp.vid.ui.components.mutedAvatarColor
import com.hamp.vid.ui.theme.HampVidColors
import com.hamp.vid.ui.theme.HampVidSemantic

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChannelScreen(
    viewModel: ChannelViewModel,
    onBack: () -> Unit,
    onOpenVideo: (LiveVideo) -> Unit,
    onOpenShort: (LiveVideo, Int, List<LiveVideo>) -> Unit,
    onSaveOfflineVideo: (LiveVideo) -> Unit = {},
    onMoreVideo: (LiveVideo) -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val isSubscribed by viewModel.isSubscribed.collectAsStateWithLifecycle()
    val downloadedIds by viewModel.downloadedVideoIds.collectAsStateWithLifecycle()
    var descriptionExpanded by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(state.actionError) {
        val message = state.actionError ?: return@LaunchedEffect
        viewModel.clearActionError()
        snackbarHostState.showSnackbar(message)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.profile.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("channel_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    navigationIconContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        }
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isWide = maxWidth >= 600.dp
                val columnCount = when (state.selectedTab) {
                    ChannelTab.VIDEOS -> if (isWide) 2 else 1
                    ChannelTab.SHORTS -> if (isWide) 3 else 2
                }

                val bottomNavInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columnCount),
                    contentPadding = PaddingValues(bottom = 28.dp + bottomNavInset),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("channel_feed_grid")
                ) {
                    item(span = { GridItemSpan(maxLineSpan) }, key = "channel_header") {
                        ChannelHeaderSection(
                            profile = state.profile,
                            isSubscribed = isSubscribed,
                            descriptionExpanded = descriptionExpanded,
                            onToggleDescription = { descriptionExpanded = !descriptionExpanded },
                            onToggleSubscribe = { viewModel.toggleSubscribe() }
                        )
                    }

                    item(span = { GridItemSpan(maxLineSpan) }, key = "channel_tabs") {
                        PrimaryTabRow(
                            selectedTabIndex = state.selectedTab.ordinal,
                            containerColor = MaterialTheme.colorScheme.background,
                            contentColor = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 8.dp)
                        ) {
                            ChannelTab.entries.forEach { tab ->
                                val selected = state.selectedTab == tab
                                Tab(
                                    selected = selected,
                                    onClick = { viewModel.selectTab(tab) },
                                    text = {
                                        Text(
                                            text = tab.label,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1
                                        )
                                    },
                                    modifier = Modifier.testTag("channel_tab_${tab.name.lowercase()}")
                                )
                            }
                        }
                    }

                    when (state.selectedTab) {
                        ChannelTab.VIDEOS -> {
                            when {
                                state.isLoading && state.videos.isEmpty() -> {
                                    item(span = { GridItemSpan(maxLineSpan) }, key = "videos_loading") {
                                        ChannelLoadingBlock()
                                    }
                                }
                                state.error != null && state.videos.isEmpty() -> {
                                    item(span = { GridItemSpan(maxLineSpan) }, key = "videos_error") {
                                        val err = state.errorDetail ?: AppErrorMapper.fromMessage(
                                            rawMessage = state.error.orEmpty(),
                                            context = ErrorContext.HOME_FEED
                                        )
                                        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp)) {
                                            FriendlyErrorCard(
                                                error = err,
                                                onRetry = viewModel::retry,
                                                testTagPrefix = "channel_videos_error"
                                            )
                                        }
                                    }
                                }
                                state.videos.isEmpty() -> {
                                    item(span = { GridItemSpan(maxLineSpan) }, key = "videos_empty") {
                                        ChannelEmptyState(label = "No videos found for this channel.")
                                    }
                                }
                                else -> {
                                    items(state.videos, key = { "v_${it.id}" }) { video ->
                                        VideoCard(
                                            video = video,
                                            isDownloaded = video.id in downloadedIds,
                                            onClick = { onOpenVideo(video) },
                                            onSaveOffline = { onSaveOfflineVideo(video) },
                                            onMoreClick = { onMoreVideo(video) },
                                            roundedThumbnail = true,
                                            horizontalInset = if (isWide) 8.dp else 14.dp,
                                            modifier = Modifier.padding(
                                                horizontal = if (isWide) 6.dp else 0.dp
                                            )
                                        )
                                    }
                                }
                            }
                        }

                        ChannelTab.SHORTS -> {
                            when {
                                state.isShortsLoading && state.shorts.isEmpty() -> {
                                    item(span = { GridItemSpan(maxLineSpan) }, key = "shorts_loading") {
                                        ChannelLoadingBlock()
                                    }
                                }
                                state.shortsError != null && state.shorts.isEmpty() -> {
                                    item(span = { GridItemSpan(maxLineSpan) }, key = "shorts_error") {
                                        val err = AppErrorMapper.fromMessage(
                                            rawMessage = state.shortsError.orEmpty(),
                                            context = ErrorContext.HOME_FEED
                                        )
                                        Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp)) {
                                            FriendlyErrorCard(
                                                error = err,
                                                onRetry = viewModel::retry,
                                                testTagPrefix = "channel_shorts_error"
                                            )
                                        }
                                    }
                                }
                                state.shorts.isEmpty() -> {
                                    item(span = { GridItemSpan(maxLineSpan) }, key = "shorts_empty") {
                                        ChannelEmptyState(label = "No Shorts found for this channel.")
                                    }
                                }
                                else -> {
                                    itemsIndexed(
                                        items = state.shorts,
                                        key = { _, item -> "s_${item.id}" }
                                    ) { index, short ->
                                        ChannelShortCard(
                                            video = short,
                                            onClick = { onOpenShort(short, index, state.shorts) },
                                            modifier = Modifier.padding(
                                                start = if (index % columnCount == 0) 14.dp else 5.dp,
                                                end = if (index % columnCount == columnCount - 1) 14.dp else 5.dp,
                                                top = 5.dp,
                                                bottom = 5.dp
                                            )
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
}

@Composable
private fun ChannelHeaderSection(
    profile: ChannelProfile,
    isSubscribed: Boolean,
    descriptionExpanded: Boolean,
    onToggleDescription: () -> Unit,
    onToggleSubscribe: () -> Unit
) {
    val initials = remember(profile.title) {
        profile.title.trim().take(2).uppercase().ifEmpty { "CH" }
    }
    val avatarBg = remember(profile.title) { mutedAvatarColor(profile.title) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
    ) {
        if (profile.bannerUrl.isNotBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .height(108.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                AsyncImage(
                    model = profile.bannerUrl,
                    contentDescription = "${profile.title} banner",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(avatarBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = initials,
                    color = HampVidColors.PlayerOverlayForeground,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (profile.avatarUrl.isNotBlank()) {
                    AsyncImage(
                        model = profile.avatarUrl,
                        contentDescription = profile.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = profile.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (profile.subscriberText.isNotBlank()) {
                    Text(
                        text = profile.subscriberText,
                        style = MaterialTheme.typography.bodySmall,
                        color = HampVidSemantic.colors.foregroundMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(22.dp))
                    .background(
                        if (isSubscribed) MaterialTheme.colorScheme.surface
                        else MaterialTheme.colorScheme.primary
                    )
                    .border(
                        width = if (isSubscribed) 0.75.dp else 1.dp,
                        color = if (isSubscribed) MaterialTheme.colorScheme.outlineVariant
                        else MaterialTheme.colorScheme.primary,
                        shape = RoundedCornerShape(22.dp)
                    )
                    .clickable(role = Role.Button, onClick = onToggleSubscribe)
                    .padding(horizontal = 16.dp, vertical = 9.dp)
                    .testTag("channel_subscribe_button"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isSubscribed) "Subscribed" else "Subscribe",
                    color = if (isSubscribed) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onPrimary,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }

        if (profile.description.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = profile.description,
                style = MaterialTheme.typography.bodySmall,
                color = HampVidSemantic.colors.foregroundMuted,
                maxLines = if (descriptionExpanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onToggleDescription)
                    .padding(vertical = 4.dp)
                    .testTag("channel_description_text")
            )
        }
    }
}

@Composable
private fun ChannelShortCard(
    video: LiveVideo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val viewsLabel = remember(video.views) { MediaSelection.formatViewCount(video.views) }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(9f / 14f)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("channel_short_card_${video.id}")
    ) {
        if (video.thumbnail.isNotBlank()) {
            AsyncImage(
                model = video.thumbnail,
                contentDescription = video.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Outlined.PlayArrow,
                contentDescription = null,
                tint = HampVidSemantic.colors.foregroundMuted,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(32.dp)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.78f)
                        )
                    )
                )
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (!viewsLabel.isNullOrBlank()) {
                Text(
                    text = viewsLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.78f),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ChannelLoadingBlock() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp)
            .testTag("channel_loading"),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(
            color = MaterialTheme.colorScheme.primary,
            strokeWidth = 3.dp
        )
    }
}

@Composable
private fun ChannelEmptyState(label: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 48.dp)
            .testTag("channel_empty_state"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.size(56.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Outlined.VideoLibrary,
                    contentDescription = null,
                    tint = HampVidSemantic.colors.foregroundMuted,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = HampVidSemantic.colors.foregroundMuted
        )
    }
}
