package com.hamp.vid.ui.library

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import androidx.compose.material3.Surface
import com.hamp.vid.data.db.LocalVideoMetadata
import com.hamp.vid.data.db.PlaylistModel
import com.hamp.vid.data.download.OfflineDownloadItem
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.ui.components.HampVidCategoryChip
import com.hamp.vid.ui.theme.HampVidColors
import com.hamp.vid.ui.theme.HampVidSemantic
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onOpenVideo: (
        videoId: String,
        title: String?,
        channel: String?,
        thumbnail: String?,
        localUri: String?,
        playlistId: String?,
        startIndex: Int,
        queueOfflineDownloads: Boolean
    ) -> Unit,
    reselectToken: Long = 0L,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val history by viewModel.history.collectAsStateWithLifecycle()
    val likedIds by viewModel.likedVideoIds.collectAsStateWithLifecycle()
    val savedIds by viewModel.savedVideoIds.collectAsStateWithLifecycle()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val catalog by viewModel.videoCatalog.collectAsStateWithLifecycle()
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
    val storageUsedMB by viewModel.storageUsedMB.collectAsStateWithLifecycle()
    val selectedPlaylist by viewModel.selectedPlaylist.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val pullToRefreshState = rememberPullToRefreshState()
    val listState = rememberLazyListState()

    var playlistToDelete by remember { mutableStateOf<PlaylistModel?>(null) }
    var downloadToDelete by remember { mutableStateOf<OfflineDownloadItem?>(null) }
    var confirmClearOffline by remember { mutableStateOf(false) }
    var pendingResumeItemId by rememberSaveable { mutableStateOf<Int?>(null) }
    var pendingSaveItemId by rememberSaveable { mutableStateOf<Int?>(null) }
    val currentDownloads by androidx.compose.runtime.rememberUpdatedState(downloads)
    val saveToDeviceLauncher = rememberLauncherForActivityResult(
        contract = remember { SaveToDeviceContract() }
    ) { targetUri ->
        val saveId = pendingSaveItemId
        pendingSaveItemId = null
        if (targetUri != null && saveId != null) {
            currentDownloads.firstOrNull { it.id == saveId }?.let { item ->
                viewModel.saveDownloadToUri(context, item, targetUri)
            }
        }
    }

    fun launchSaveToDevice(item: OfflineDownloadItem) {
        val suggestedName = viewModel.suggestedExportName(item)
        val mime = item.mimeType ?: if (suggestedName.endsWith(".m4a")) "audio/mp4" else "video/mp4"
        pendingSaveItemId = item.id
        saveToDeviceLauncher.launch(mime to suggestedName)
    }

    var askedNotifPermission by rememberSaveable { mutableStateOf(false) }
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        val pendingId = pendingResumeItemId
        pendingResumeItemId = null
        if (pendingId != null) {
            currentDownloads.firstOrNull { it.id == pendingId }?.let { item ->
                viewModel.resumeOrRetryDownload(item)
            }
        }
    }

    fun resumeDownloadWithNotificationCheck(item: OfflineDownloadItem) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !askedNotifPermission &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotifPermission = true
            pendingResumeItemId = item.id
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.resumeOrRetryDownload(item)
        }
    }

    BackHandler(enabled = selectedPlaylist != null) {
        viewModel.selectPlaylist(null)
    }

    var lastScrollKey by rememberSaveable { mutableStateOf("${state.activeTab.key}:${selectedPlaylist?.id.orEmpty()}") }
    LaunchedEffect(state.activeTab, selectedPlaylist?.id) {
        val currentKey = "${state.activeTab.key}:${selectedPlaylist?.id.orEmpty()}"
        if (currentKey != lastScrollKey) {
            lastScrollKey = currentKey
            listState.scrollToItem(0)
        }
    }
    LaunchedEffect(reselectToken) {
        if (reselectToken > 0L) {
            if (selectedPlaylist != null) {
                viewModel.selectPlaylist(null)
            } else if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                listState.animateScrollToItem(0)
            } else if (authState.hasYouTubeScope && state.activeTab == LibraryTab.PLAYLISTS) {
                viewModel.syncYouTubeLibrary()
            } else if (state.activeTab == LibraryTab.OFFLINE) {
                viewModel.refreshOfflineDownloads()
            }
        }
    }
    LaunchedEffect(state.snackbarMessage) {
        val msg = state.snackbarMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearSnackbar()
        }
    }

    val historyEntityById = remember(history) { history.associateBy { it.videoId } }
    val historyById = remember(history) {
        history.associate { it.videoId to LocalVideoMetadata(it.title, it.channel, it.thumbnail) }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                if (selectedPlaylist != null) {
                    IconButton(
                        onClick = { viewModel.selectPlaylist(null) },
                        modifier = Modifier.testTag("library_playlist_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to playlists",
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Text(
                        text = selectedPlaylist!!.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp)
                    )
                    val isSystemLiked = selectedPlaylist?.remoteId ==
                        com.hamp.vid.data.account.YouTubeAccountApi.LIKED_VIDEOS_PLAYLIST_ID
                    if (!isSystemLiked) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = { selectedPlaylist?.let { viewModel.openEditPlaylist(it) } },
                                modifier = Modifier.testTag("library_edit_playlist_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = "Edit playlist",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { playlistToDelete = selectedPlaylist },
                                modifier = Modifier.testTag("library_delete_playlist_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteOutline,
                                    contentDescription = "Delete playlist",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Library",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (authState.hasYouTubeScope) {
                            IconButton(
                                onClick = { viewModel.syncYouTubeLibrary() },
                                enabled = !authState.isSyncing,
                                modifier = Modifier.testTag("library_sync_youtube_button")
                            ) {
                                if (authState.isSyncing) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(
                                        imageVector = Icons.Outlined.Sync,
                                        contentDescription = "Sync YouTube playlists",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = { viewModel.openCreatePlaylist() },
                            modifier = Modifier.testTag("library_create_playlist_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AddCircleOutline,
                                contentDescription = "Create playlist",
                                tint = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)

            if (selectedPlaylist == null) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(LibraryTab.entries, key = { it.key }) { tab ->
                        HampVidCategoryChip(
                            label = tab.label,
                            selected = state.activeTab == tab,
                            onClick = { viewModel.selectTab(tab) },
                            testTag = "library_tab_${tab.key}"
                        )
                    }
                }
            }

            val activePlaylist = selectedPlaylist
            val canPullSyncYouTube = authState.hasYouTubeScope && (
                (activePlaylist != null && activePlaylist.isSyncedWithYouTube) ||
                    (activePlaylist == null && state.activeTab == LibraryTab.PLAYLISTS)
                )
            val canPullOffline = activePlaylist == null && state.activeTab == LibraryTab.OFFLINE
            val pullRefreshEnabled = canPullSyncYouTube || canPullOffline
            val isPullRefreshing = if (canPullOffline) state.isRefreshingOffline else authState.isSyncing
            val onPullRefresh: () -> Unit = {
                if (canPullOffline) {
                    viewModel.refreshOfflineDownloads()
                } else {
                    viewModel.syncYouTubeLibrary()
                }
            }

            val listContent: @Composable () -> Unit = {
                BoxWithConstraints(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    val isTwoColumn = maxWidth >= 840.dp
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = if (isTwoColumn) 1040.dp else 720.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                    if (activePlaylist != null) {
                        if (!activePlaylist.isSyncedWithYouTube && authState.hasYouTubeScope) {
                            item(key = "playlist_upload_banner") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 10.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surface)
                                        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.CloudUpload,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Device-only playlist",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onBackground
                                        )
                                        Text(
                                            text = "Upload to sync with your YouTube account.",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = HampVidSemantic.colors.foregroundMuted
                                        )
                                    }
                                    TextButton(
                                        onClick = { viewModel.pushPlaylistToYouTube(activePlaylist.id) },
                                        enabled = state.promotingPlaylistId == null,
                                        modifier = Modifier.testTag("library_upload_playlist_button")
                                    ) {
                                        if (state.promotingPlaylistId == activePlaylist.id) {
                                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                        } else {
                                            Text("Upload")
                                        }
                                    }
                                }
                            }
                        }
                        if (activePlaylist.videoIds.isEmpty()) {
                            item(key = "playlist_empty") {
                                LibraryEmptyState(
                                    icon = Icons.AutoMirrored.Outlined.List,
                                    title = "This playlist is empty",
                                    detail = "Open a video, choose Playlist, and add it here."
                                )
                            }
                        } else {
                            item(key = "playlist_play_all") {
                                val firstId = activePlaylist.videoIds.first()
                                val firstMeta = catalog[firstId] ?: historyById[firstId]
                                Button(
                                    onClick = {
                                        onOpenVideo(
                                            firstId,
                                            firstMeta?.title,
                                            firstMeta?.channel,
                                            firstMeta?.thumbnail,
                                            null,
                                            activePlaylist.id,
                                            0,
                                            false
                                        )
                                    },
                                    shape = RoundedCornerShape(20.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 10.dp)
                                        .testTag("library_playlist_play_all_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Play all (${activePlaylist.videoIds.size})")
                                }
                            }
                            if (isTwoColumn) {
                                val indexedIds = activePlaylist.videoIds.withIndex().toList()
                                val playlistVideoRows = indexedIds.chunked(2)
                                items(playlistVideoRows, key = { it.first().value }) { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                                    ) {
                                        pair.forEach { (idx, vid) ->
                                            val meta = catalog[vid] ?: historyById[vid]
                                            Box(modifier = Modifier.weight(1f)) {
                                                LocalVideoRow(
                                                    videoId = vid,
                                                    metadata = meta,
                                                    progress = historyEntityById[vid]?.progress,
                                                    lastWatchedAt = historyEntityById[vid]?.lastWatchedAt,
                                                    onOpen = {
                                                        onOpenVideo(
                                                            vid,
                                                            meta?.title,
                                                            meta?.channel,
                                                            meta?.thumbnail,
                                                            null,
                                                            activePlaylist.id,
                                                            idx,
                                                            false
                                                        )
                                                    },
                                                    onRemove = { viewModel.removeVideoFromPlaylist(activePlaylist.id, vid) }
                                                )
                                            }
                                        }
                                        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            } else {
                                items(
                                    count = activePlaylist.videoIds.size,
                                    key = { idx -> activePlaylist.videoIds[idx] }
                                ) { idx ->
                                    val vid = activePlaylist.videoIds[idx]
                                    val meta = catalog[vid] ?: historyById[vid]
                                    LocalVideoRow(
                                        videoId = vid,
                                        metadata = meta,
                                        progress = historyEntityById[vid]?.progress,
                                        lastWatchedAt = historyEntityById[vid]?.lastWatchedAt,
                                        onOpen = {
                                            onOpenVideo(
                                                vid,
                                                meta?.title,
                                                meta?.channel,
                                                meta?.thumbnail,
                                                null,
                                                activePlaylist.id,
                                                idx,
                                                false
                                            )
                                        },
                                        onRemove = { viewModel.removeVideoFromPlaylist(activePlaylist.id, vid) }
                                    )
                                }
                            }
                        }
                    } else {
                        when (state.activeTab) {
                            LibraryTab.OFFLINE -> {
                                if (downloads.isEmpty()) {
                                    item(key = "offline_empty") {
                                        LibraryEmptyState(
                                            icon = Icons.Outlined.CloudDownload,
                                            title = "No offline media yet",
                                            detail = "Download videos or audio from the player screen to watch them without an internet connection."
                                        )
                                    }
                                } else {
                                    item(key = "storage_card") {
                                        OfflineStorageCard(
                                            storageUsedMB = storageUsedMB,
                                            completedCount = downloads.count { it.status == "completed" },
                                            resumableCount = downloads.count {
                                                it.status in setOf("paused", "failed", "needs-source", "waiting-network")
                                            },
                                            onResumeAll = { viewModel.resumeAllDownloads() },
                                            onClearAll = { confirmClearOffline = true }
                                        )
                                    }
                                    val downloadRows = if (isTwoColumn) downloads.chunked(2) else emptyList()
                                    if (isTwoColumn) {
                                        items(downloadRows, key = { it.first().fileName }) { pair ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(16.dp)
                                            ) {
                                                pair.forEach { item ->
                                                    Box(modifier = Modifier.weight(1f)) {
                                                        OfflineDownloadRow(
                                                            item = item,
                                                            onOpen = {
                                                                if (item.status == "completed" && item.uri != null) {
                                                                    onOpenVideo(
                                                                        item.videoId,
                                                                        item.title,
                                                                        item.channel,
                                                                        item.thumbnail,
                                                                        item.uri,
                                                                        null,
                                                                        0,
                                                                        true
                                                                    )
                                                                }
                                                            },
                                                            onPause = { viewModel.pauseDownload(item) },
                                                            onResumeOrRetry = { resumeDownloadWithNotificationCheck(item) },
                                                            onSaveToDevice = { launchSaveToDevice(item) },
                                                            onExport = { viewModel.exportDownload(context, item) },
                                                            onDelete = { downloadToDelete = item }
                                                        )
                                                    }
                                                }
                                                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                            }
                                        }
                                    } else {
                                        items(downloads, key = { it.fileName }) { item ->
                                            OfflineDownloadRow(
                                                item = item,
                                                onOpen = {
                                                    if (item.status == "completed" && item.uri != null) {
                                                        onOpenVideo(
                                                            item.videoId,
                                                            item.title,
                                                            item.channel,
                                                            item.thumbnail,
                                                            item.uri,
                                                            null,
                                                            0,
                                                            true
                                                        )
                                                    }
                                                },
                                                onPause = { viewModel.pauseDownload(item) },
                                                onResumeOrRetry = { resumeDownloadWithNotificationCheck(item) },
                                                onSaveToDevice = { launchSaveToDevice(item) },
                                                onExport = { viewModel.exportDownload(context, item) },
                                                onDelete = { downloadToDelete = item }
                                            )
                                        }
                                    }
                                }
                            }

                            LibraryTab.PLAYLISTS -> {
                                if (playlists.isEmpty()) {
                                    item(key = "playlists_empty") {
                                        LibraryEmptyState(
                                            icon = Icons.AutoMirrored.Outlined.List,
                                            title = "No local playlists yet",
                                            detail = "Create a HampVid playlist to organize videos on this device."
                                        )
                                    }
                                } else if (isTwoColumn) {
                                    val playlistRows = playlists.chunked(2)
                                    items(playlistRows, key = { it.first().id }) { pair ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                                        ) {
                                            pair.forEach { pl ->
                                                Box(modifier = Modifier.weight(1f)) {
                                                    PlaylistListRow(
                                                        playlist = pl,
                                                        onClick = { viewModel.selectPlaylist(pl.id) }
                                                    )
                                                }
                                            }
                                            if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                } else {
                                    items(playlists, key = { it.id }) { pl ->
                                        PlaylistListRow(
                                            playlist = pl,
                                            onClick = { viewModel.selectPlaylist(pl.id) }
                                        )
                                    }
                                }

                                item(key = "new_playlist_cta") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .clickable(role = Role.Button) { viewModel.openCreatePlaylist() }
                                            .padding(vertical = 12.dp)
                                            .testTag("library_new_playlist_row"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Add,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = "New playlist",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }

                            LibraryTab.HISTORY, LibraryTab.SAVED, LibraryTab.LIKED -> {
                                val ids = when (state.activeTab) {
                                    LibraryTab.HISTORY -> history.map { it.videoId }
                                    LibraryTab.LIKED -> likedIds
                                    else -> savedIds
                                }
                                if (ids.isEmpty()) {
                                    item(key = "list_empty") {
                                        LibraryEmptyState(
                                            icon = when (state.activeTab) {
                                                LibraryTab.HISTORY -> Icons.Outlined.History
                                                LibraryTab.LIKED -> Icons.Outlined.FavoriteBorder
                                                else -> Icons.Outlined.BookmarkBorder
                                            },
                                            title = when (state.activeTab) {
                                                LibraryTab.HISTORY -> "No watch history yet"
                                                LibraryTab.LIKED -> "No liked videos yet"
                                                else -> "No saved videos yet"
                                            },
                                            detail = if (state.activeTab == LibraryTab.HISTORY) {
                                                "Videos you open will appear here."
                                            } else {
                                                "Use the Like or Save action on a video to keep it in this library."
                                            }
                                        )
                                    }
                                } else if (isTwoColumn) {
                                    val videoRows = ids.chunked(2)
                                    items(videoRows, key = { it.first() }) { pair ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                                        ) {
                                            pair.forEach { vid ->
                                                val meta = catalog[vid] ?: historyById[vid]
                                                Box(modifier = Modifier.weight(1f)) {
                                                    LocalVideoRow(
                                                        videoId = vid,
                                                        metadata = meta,
                                                        progress = historyEntityById[vid]?.progress,
                                                        lastWatchedAt = historyEntityById[vid]?.lastWatchedAt,
                                                        onOpen = {
                                                            onOpenVideo(
                                                                vid,
                                                                meta?.title,
                                                                meta?.channel,
                                                                meta?.thumbnail,
                                                                null,
                                                                null,
                                                                0,
                                                                false
                                                            )
                                                        },
                                                        onRemove = when (state.activeTab) {
                                                            LibraryTab.HISTORY -> null
                                                            LibraryTab.LIKED -> ({ viewModel.removeLike(vid) })
                                                            else -> ({ viewModel.removeSave(vid) })
                                                        }
                                                    )
                                                }
                                            }
                                            if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                        }
                                    }
                                } else {
                                    items(ids, key = { it }) { vid ->
                                        val meta = catalog[vid] ?: historyById[vid]
                                        LocalVideoRow(
                                            videoId = vid,
                                            metadata = meta,
                                            progress = historyEntityById[vid]?.progress,
                                            lastWatchedAt = historyEntityById[vid]?.lastWatchedAt,
                                            onOpen = {
                                                onOpenVideo(
                                                    vid,
                                                    meta?.title,
                                                    meta?.channel,
                                                    meta?.thumbnail,
                                                    null,
                                                    null,
                                                    0,
                                                    false
                                                )
                                            },
                                            onRemove = when (state.activeTab) {
                                                LibraryTab.HISTORY -> null
                                                LibraryTab.LIKED -> ({ viewModel.removeLike(vid) })
                                                else -> ({ viewModel.removeSave(vid) })
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }

            if (pullRefreshEnabled) {
                PullToRefreshBox(
                    isRefreshing = isPullRefreshing,
                    onRefresh = onPullRefresh,
                    state = pullToRefreshState,
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = pullToRefreshState,
                            isRefreshing = isPullRefreshing,
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.align(Alignment.TopCenter)
                        )
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("library_pull_to_refresh")
                ) {
                    listContent()
                }
            } else {
                listContent()
            }
        }
    }

    if (state.createDialogOpen) {
        AlertDialog(
            onDismissRequest = { viewModel.closeCreatePlaylist() },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Column {
                    Text("New playlist", style = MaterialTheme.typography.titleLarge)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (state.syncToYouTube && authState.hasYouTubeScope) {
                            "Creates a private playlist on your YouTube account."
                        } else {
                            "Stored on this device; not synced to YouTube."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = state.playlistNameInput,
                        onValueChange = { if (it.length <= 60) viewModel.updatePlaylistNameInput(it) },
                        placeholder = { Text("Playlist name", color = HampVidSemantic.colors.foregroundMuted) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.background,
                            unfocusedContainerColor = MaterialTheme.colorScheme.background,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("playlist_name_input")
                    )
                    if (authState.hasYouTubeScope) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Sync to YouTube account",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Switch(
                                checked = state.syncToYouTube,
                                onCheckedChange = { viewModel.updateSyncToYouTube(it) },
                                modifier = Modifier.testTag("playlist_sync_toggle")
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.submitCreatePlaylist() },
                    enabled = state.playlistNameInput.trim().isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.testTag("playlist_create_confirm_button")
                ) {
                    Text("Create playlist")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.closeCreatePlaylist() }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    state.editingPlaylist?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!state.isSavingPlaylistEdit) viewModel.closeEditPlaylist() },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Column {
                    Text("Edit playlist", style = MaterialTheme.typography.titleLarge)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (target.isSyncedWithYouTube) {
                            "Updates name and privacy on your YouTube account."
                        } else {
                            "Updates this device-only playlist."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = state.editPlaylistNameInput,
                        onValueChange = { if (it.length <= 60) viewModel.updateEditPlaylistNameInput(it) },
                        placeholder = { Text("Playlist name", color = HampVidSemantic.colors.foregroundMuted) },
                        singleLine = true,
                        enabled = !state.isSavingPlaylistEdit,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = MaterialTheme.colorScheme.background,
                            unfocusedContainerColor = MaterialTheme.colorScheme.background,
                            focusedBorderColor = MaterialTheme.colorScheme.primary,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("playlist_edit_name_input")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Private playlist",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            Text(
                                text = if (state.editPlaylistIsPrivate) "Only you can view" else "Unlisted (link only)",
                                style = MaterialTheme.typography.labelSmall,
                                color = HampVidSemantic.colors.foregroundMuted
                            )
                        }
                        Switch(
                            checked = state.editPlaylistIsPrivate,
                            onCheckedChange = { viewModel.updateEditPlaylistIsPrivate(it) },
                            enabled = !state.isSavingPlaylistEdit,
                            modifier = Modifier.testTag("playlist_edit_private_toggle")
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.submitEditPlaylist() },
                    enabled = state.editPlaylistNameInput.trim().isNotEmpty() && !state.isSavingPlaylistEdit,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                    modifier = Modifier.testTag("playlist_edit_save_button")
                ) {
                    if (state.isSavingPlaylistEdit) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    } else {
                        Text("Save")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { viewModel.closeEditPlaylist() },
                    enabled = !state.isSavingPlaylistEdit
                ) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        )
    }

    playlistToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { playlistToDelete = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Delete playlist?") },
            text = {
                Text(
                    if (target.isSyncedWithYouTube) {
                        "This removes \"${target.name}\" from your YouTube account and this device."
                    } else {
                        "This removes the local playlist \"${target.name}\" only. It does not delete your watch history."
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deletePlaylist(target.id)
                        playlistToDelete = null
                    }
                ) {
                    Text("Delete", color = HampVidSemantic.colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { playlistToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    downloadToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { downloadToDelete = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Delete download") },
            text = { Text("Remove \"${target.title}\" from your device?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.removeDownload(target)
                        downloadToDelete = null
                    }
                ) {
                    Text("Delete", color = HampVidSemantic.colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { downloadToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (confirmClearOffline) {
        AlertDialog(
            onDismissRequest = { confirmClearOffline = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Clear all offline media") },
            text = { Text("Remove all downloaded videos and audio from this device?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearAllDownloads()
                        confirmClearOffline = false
                    }
                ) {
                    Text("Delete all", color = HampVidSemantic.colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearOffline = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun LocalVideoRow(
    videoId: String,
    metadata: LocalVideoMetadata?,
    progress: Float? = null,
    lastWatchedAt: Long? = null,
    onOpen: () -> Unit,
    onRemove: (() -> Unit)?
) {
    val safeProgress = progress?.takeIf { it > 0f }?.coerceIn(0f, 1f)
    val badgeLabel = safeProgress?.let { p ->
        when {
            p >= 0.9f -> "Watched"
            p >= 0.05f -> "${(p * 100f).toInt()}%"
            else -> null
        }
    }
    val relativeWatched = remember(lastWatchedAt) {
        lastWatchedAt?.let { MediaSelection.formatRelativeWatched(it) }.orEmpty()
    }
    val subtitle = listOfNotNull(
        metadata?.channel?.takeIf { it.isNotBlank() },
        relativeWatched.takeIf { it.isNotBlank() }
    ).joinToString(" · ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(vertical = 10.dp)
            .testTag("library_video_row_$videoId"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .width(112.dp)
                .height(63.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center
        ) {
            if (!metadata?.thumbnail.isNullOrBlank()) {
                AsyncImage(
                    model = metadata.thumbnail,
                    contentDescription = metadata.title.ifBlank { "Video thumbnail" },
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Movie,
                    contentDescription = null,
                    tint = HampVidSemantic.colors.foregroundMuted
                )
            }
            if (badgeLabel != null) {
                Surface(
                    color = HampVidColors.PlayerBadgeScrim,
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(horizontal = 5.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = badgeLabel,
                        color = HampVidColors.PlayerOverlayForeground,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
            if (safeProgress != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(HampVidColors.PlayerOverlayForeground.copy(alpha = 0.24f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(safeProgress)
                            .height(3.dp)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = metadata?.title?.takeIf { it.isNotBlank() } ?: "Video $videoId",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = HampVidSemantic.colors.foregroundMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (onRemove != null) {
            IconButton(
                onClick = onRemove,
                modifier = Modifier.testTag("library_remove_video_$videoId")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Cancel,
                    contentDescription = "Remove video",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
}

@Composable
private fun OfflineStorageCard(
    storageUsedMB: Double?,
    completedCount: Int,
    resumableCount: Int,
    onResumeAll: () -> Unit,
    onClearAll: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Memory,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Local Offline Storage",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
            Text(
                text = if (storageUsedMB == null) "…" else String.format(Locale.US, "%.1f MB", storageUsedMB),
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (completedCount == 1) "1 file ready offline" else "$completedCount files ready offline",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = HampVidSemantic.colors.foregroundMuted
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (resumableCount > 0) {
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(role = Role.Button, onClick = onResumeAll)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                            .testTag("offline_resume_all_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (resumableCount == 1) "Resume (1)" else "Resume all ($resumableCount)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClick = onClearAll)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("offline_clear_all_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Clear all",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun OfflineDownloadRow(
    item: OfflineDownloadItem,
    onOpen: () -> Unit,
    onPause: () -> Unit,
    onResumeOrRetry: () -> Unit,
    onSaveToDevice: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    val isComplete = item.status == "completed"
    val isActive = item.status in setOf(
        "downloading", "queued", "processing", "retrying", "waiting-network", "needs-source", "publishing"
    )
    val isFailed = item.status == "failed"
    val ext = item.fileName.substringAfterLast('.', "").uppercase()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = isComplete, role = Role.Button, onClick = onOpen)
            .padding(vertical = 10.dp)
            .testTag("offline_download_row_${item.fileName}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .width(104.dp)
                .height(58.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(MaterialTheme.colorScheme.surface),
            contentAlignment = Alignment.Center
        ) {
            if (item.thumbnail.isNotBlank()) {
                AsyncImage(
                    model = item.thumbnail,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.Movie,
                    contentDescription = null,
                    tint = HampVidSemantic.colors.foregroundMuted
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = buildString {
                    append(item.channel.ifBlank { "YouTube" })
                    item.fileSizeFormatted?.let { append(" · $it") }
                    if (ext.isNotBlank()) append(" · $ext")
                },
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = HampVidSemantic.colors.foregroundMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (isActive) {
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { item.progress.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.outlineVariant
                )
            }
            val statusLabel = when (item.status) {
                "processing" -> "Preparing offline file…"
                "paused" -> "Paused"
                "retrying" -> "Waiting to retry…"
                "waiting-network" -> "Waiting for network…"
                "needs-source" -> "Media link needs refresh"
                "failed" -> "Download failed"
                "completed" -> "Ready offline"
                else -> "Downloading ${Math.round(item.progress * 100)}%"
            }
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = item.error?.takeIf { !isComplete && it.isNotBlank() } ?: statusLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = when {
                    isComplete -> HampVidSemantic.colors.successAlt
                    isFailed -> MaterialTheme.colorScheme.primary
                    else -> HampVidSemantic.colors.foregroundMuted
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (isActive && item.status != "processing" && item.status != "needs-source" && item.status != "publishing") {
                IconButton(
                    onClick = onPause,
                    modifier = Modifier.testTag("download_pause_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Pause,
                        contentDescription = "Pause download",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (item.status in setOf("paused", "needs-source", "failed", "waiting-network")) {
                IconButton(
                    onClick = onResumeOrRetry,
                    modifier = Modifier.testTag("download_resume_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = if (isFailed) "Retry download" else "Resume download",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (isComplete && item.uri != null) {
                IconButton(
                    onClick = onSaveToDevice,
                    modifier = Modifier.testTag("download_save_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SaveAlt,
                        contentDescription = "Save to device",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onExport,
                    modifier = Modifier.testTag("download_export_${item.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Share,
                        contentDescription = "Export downloaded file",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("download_delete_${item.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Delete offline download",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
}

@Composable
private fun PlaylistListRow(
    playlist: com.hamp.vid.data.db.PlaylistModel,
    onClick: () -> Unit
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onClick)
                .padding(vertical = 12.dp)
                .testTag("library_playlist_${playlist.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (playlist.isSyncedWithYouTube) Icons.Filled.CloudDone else Icons.Filled.Lock,
                    contentDescription = if (playlist.isSyncedWithYouTube) "Synced with YouTube" else "Local playlist",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val badgeText = if (playlist.isSyncedWithYouTube) {
                    "Synced with YouTube"
                } else {
                    "Private to this device"
                }
                val countLabel = if (playlist.videoIds.size == 1) "1 video" else "${playlist.videoIds.size} videos"
                Text(
                    text = "$countLabel · $badgeText",
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = HampVidSemantic.colors.foregroundMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = HampVidSemantic.colors.foregroundMuted
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 0.5.dp)
    }
}

@Composable
private fun LibraryEmptyState(
    icon: ImageVector,
    title: String,
    detail: String
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 68.dp, start = 28.dp, end = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = HampVidSemantic.colors.foregroundMuted,
            modifier = Modifier.size(44.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

private class SaveToDeviceContract : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = input.first
            putExtra(Intent.EXTRA_TITLE, input.second)
        }

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
}
