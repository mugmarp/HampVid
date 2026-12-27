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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import com.hamp.vid.domain.DownloadHubFilter
import com.hamp.vid.domain.DownloadHubSort
import com.hamp.vid.domain.DownloadsHubLogic
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.domain.MediaSelection
import com.hamp.vid.ui.components.HampVidCategoryChip
import com.hamp.vid.ui.components.SaveVideoToPlaylistSheet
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
    var downloadToDeleteId by rememberSaveable { mutableStateOf<Int?>(null) }
    var downloadToRenameId by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirmClearQueue by rememberSaveable { mutableStateOf(false) }
    var confirmClearOffline by rememberSaveable { mutableStateOf(false) }
    var pendingResumeItemId by rememberSaveable { mutableStateOf<Int?>(null) }
    var userPullPending by remember { mutableStateOf(false) }
    var pendingResumeAll by rememberSaveable { mutableStateOf(false) }
    var pendingSaveItemId by rememberSaveable { mutableStateOf<Int?>(null) }
    var historyOptionsVideoId by rememberSaveable { mutableStateOf<String?>(null) }
    var playlistPickerVideoId by rememberSaveable { mutableStateOf<String?>(null) }
    val downloadToDelete = remember(downloads, downloadToDeleteId) {
        downloadToDeleteId?.let { id -> downloads.firstOrNull { it.id == id } }
    }
    val downloadToRename = remember(downloads, downloadToRenameId) {
        downloadToRenameId?.let { id -> downloads.firstOrNull { it.id == id } }
    }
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
        val shouldResumeAll = pendingResumeAll
        pendingResumeItemId = null
        pendingResumeAll = false
        if (shouldResumeAll) {
            viewModel.resumeAllDownloads()
        } else if (pendingId != null) {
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

    fun resumeAllWithNotificationCheck() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !askedNotifPermission &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotifPermission = true
            pendingResumeAll = true
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.resumeAllDownloads()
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
    val errorSnackbarController = com.hamp.vid.ui.components.rememberErrorSnackbarController(snackbarHostState)
    LaunchedEffect(state.snackbarMessage, state.snackbarError) {
        val err = state.snackbarError
        val msg = state.snackbarMessage
        if (err != null) {
            viewModel.clearSnackbar()
            errorSnackbarController.show(err)
        } else if (msg != null) {
            viewModel.clearSnackbar()
            snackbarHostState.showSnackbar(msg)
        }
    }
    com.hamp.vid.ui.components.ErrorDetailsSheetHost(errorSnackbarController)

    val historyEntityById = remember(history) { history.associateBy { it.videoId } }
    val historyById = remember(history) {
        history.associate { it.videoId to LocalVideoMetadata(it.title, it.channel, it.thumbnail) }
    }
    val hubSummary = remember(downloads) { DownloadsHubLogic.summarize(downloads) }
    val filteredDownloads = remember(downloads, state.downloadsFilter, state.downloadsSort, state.downloadsSearchQuery) {
        DownloadsHubLogic.filterAndSort(
            items = downloads,
            filter = state.downloadsFilter,
            sort = state.downloadsSort,
            query = state.downloadsSearchQuery
        )
    }
    val offlineDateSections = remember(filteredDownloads, state.downloadsSort) {
        if (state.downloadsSort == DownloadHubSort.NEWEST) {
            LibraryFilterHelpers.groupByDateBucket(
                items = filteredDownloads,
                timestampSelector = { it.downloadedAt }
            )
        } else {
            emptyList()
        }
    }
    val filteredHistory = remember(history, catalog, state.historySearchQuery, state.historyFilter) {
        LibraryFilterHelpers.filterHistory(
            history = history,
            catalog = catalog,
            query = state.historySearchQuery,
            filter = state.historyFilter
        )
    }
    val historyDateSections = remember(filteredHistory) {
        LibraryFilterHelpers.groupByDateBucket(
            items = filteredHistory,
            timestampSelector = { it.lastWatchedAt }
        )
    }
    val savedIdSet = remember(savedIds) { savedIds.toSet() }
    val recentIds = remember(history, savedIds, likedIds) {
        (history.map { it.videoId } + savedIds + likedIds).distinct().take(24)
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
            com.hamp.vid.ui.components.HampVidTopBarSurface {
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
                            text = selectedPlaylist?.name.orEmpty(),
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
                                    if (authState.isSyncing && !userPullPending) {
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
            }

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
            val backendRefreshing = if (canPullOffline) state.isRefreshingOffline else authState.isSyncing
            var sawBackendRefreshing by remember { mutableStateOf(false) }
            androidx.compose.runtime.LaunchedEffect(userPullPending, backendRefreshing) {
                if (!userPullPending) {
                    sawBackendRefreshing = false
                } else if (backendRefreshing) {
                    sawBackendRefreshing = true
                } else if (sawBackendRefreshing) {
                    userPullPending = false
                    sawBackendRefreshing = false
                } else {
                    kotlinx.coroutines.delay(600L)
                    userPullPending = false
                }
            }
            val isPullRefreshing = userPullPending && backendRefreshing
            val onPullRefresh: () -> Unit = {
                userPullPending = true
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
                                        DownloadsHubHeaderCard(
                                            summary = hubSummary,
                                            storageUsedMB = storageUsedMB,
                                            onResumeAll = { resumeAllWithNotificationCheck() },
                                            onPauseAll = { viewModel.pauseAllDownloads() },
                                            onClearQueue = { confirmClearQueue = true },
                                            onClearAll = { confirmClearOffline = true }
                                        )
                                    }
                                    item(key = "downloads_search_filter") {
                                        DownloadsSearchAndFilterBar(
                                            items = downloads,
                                            query = state.downloadsSearchQuery,
                                            activeFilter = state.downloadsFilter,
                                            activeSort = state.downloadsSort,
                                            onQueryChange = { viewModel.setDownloadsSearchQuery(it) },
                                            onFilterChange = { viewModel.setDownloadsFilter(it) },
                                            onSortChange = { viewModel.setDownloadsSort(it) }
                                        )
                                    }
                                    if (filteredDownloads.isEmpty()) {
                                        val canReset = state.downloadsFilter != DownloadHubFilter.ALL || state.downloadsSearchQuery.isNotBlank()
                                        item(key = "downloads_filtered_empty") {
                                            LibraryEmptyState(
                                                icon = Icons.Outlined.CloudDownload,
                                                title = "No matching downloads",
                                                detail = "Try clearing your search or choosing a different filter.",
                                                actionLabel = if (canReset) "Reset filters" else null,
                                                onAction = if (canReset) {
                                                    {
                                                        viewModel.setDownloadsFilter(DownloadHubFilter.ALL)
                                                        viewModel.setDownloadsSearchQuery("")
                                                    }
                                                } else {
                                                    null
                                                },
                                                actionTestTag = "downloads_reset_filters_button"
                                            )
                                        }
                                    } else if (state.downloadsSort == DownloadHubSort.NEWEST && offlineDateSections.isNotEmpty()) {
                                        offlineDateSections.forEach { section ->
                                            item(key = "offline_date_${section.key}") {
                                                LibraryDateHeader(
                                                    label = section.label,
                                                    summary = LibraryFilterHelpers.formatOfflineDateSummary(section.items)
                                                )
                                            }
                                            if (isTwoColumn) {
                                                val downloadRows = section.items.chunked(2)
                                                items(downloadRows, key = { "od_${section.key}_" + it.joinToString("|") { d -> d.fileName } }) { pair ->
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                    ) {
                                                        pair.forEach { item ->
                                                            Box(modifier = Modifier.weight(1f)) {
                                                                DownloadHubCard(
                                                                    item = item,
                                                                    onOpenOffline = {
                                                                        if (item.status == "completed" && item.uri != null) {
                                                                            onOpenVideo(
                                                                                item.videoId,
                                                                                item.effectiveTitle,
                                                                                item.channel,
                                                                                item.thumbnail,
                                                                                item.uri,
                                                                                null,
                                                                                0,
                                                                                true
                                                                            )
                                                                        }
                                                                    },
                                                                    onOpenSourceOnline = {
                                                                        onOpenVideo(
                                                                            item.videoId,
                                                                            item.effectiveTitle,
                                                                            item.channel,
                                                                            item.thumbnail,
                                                                            null,
                                                                            null,
                                                                            0,
                                                                            false
                                                                        )
                                                                    },
                                                                    onPause = { viewModel.pauseDownload(item) },
                                                                    onResumeOrRetry = { resumeDownloadWithNotificationCheck(item) },
                                                                    onRename = { downloadToRenameId = item.id },
                                                                    onSaveToDevice = { launchSaveToDevice(item) },
                                                                    onExport = { viewModel.exportDownload(context, item) },
                                                                    onDelete = { downloadToDeleteId = item.id }
                                                                )
                                                            }
                                                        }
                                                        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            } else {
                                                items(section.items, key = { "od_${section.key}_${it.fileName}" }) { item ->
                                                    DownloadHubCard(
                                                        item = item,
                                                        onOpenOffline = {
                                                            if (item.status == "completed" && item.uri != null) {
                                                                onOpenVideo(
                                                                    item.videoId,
                                                                    item.effectiveTitle,
                                                                    item.channel,
                                                                    item.thumbnail,
                                                                    item.uri,
                                                                    null,
                                                                    0,
                                                                    true
                                                                )
                                                            }
                                                        },
                                                        onOpenSourceOnline = {
                                                            onOpenVideo(
                                                                item.videoId,
                                                                item.effectiveTitle,
                                                                item.channel,
                                                                item.thumbnail,
                                                                null,
                                                                null,
                                                                0,
                                                                false
                                                            )
                                                        },
                                                        onPause = { viewModel.pauseDownload(item) },
                                                        onResumeOrRetry = { resumeDownloadWithNotificationCheck(item) },
                                                        onRename = { downloadToRenameId = item.id },
                                                        onSaveToDevice = { launchSaveToDevice(item) },
                                                        onExport = { viewModel.exportDownload(context, item) },
                                                        onDelete = { downloadToDeleteId = item.id }
                                                    )
                                                }
                                            }
                                        }
                                    } else if (isTwoColumn) {
                                        val downloadRows = filteredDownloads.chunked(2)
                                        items(downloadRows, key = { it.joinToString("|") { d -> d.fileName } }) { pair ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                                            ) {
                                                pair.forEach { item ->
                                                    Box(modifier = Modifier.weight(1f)) {
                                                        DownloadHubCard(
                                                            item = item,
                                                            onOpenOffline = {
                                                                if (item.status == "completed" && item.uri != null) {
                                                                    onOpenVideo(
                                                                        item.videoId,
                                                                        item.effectiveTitle,
                                                                        item.channel,
                                                                        item.thumbnail,
                                                                        item.uri,
                                                                        null,
                                                                        0,
                                                                        true
                                                                    )
                                                                }
                                                            },
                                                            onOpenSourceOnline = {
                                                                onOpenVideo(
                                                                    item.videoId,
                                                                    item.effectiveTitle,
                                                                    item.channel,
                                                                    item.thumbnail,
                                                                    null,
                                                                    null,
                                                                    0,
                                                                    false
                                                                )
                                                            },
                                                            onPause = { viewModel.pauseDownload(item) },
                                                            onResumeOrRetry = { resumeDownloadWithNotificationCheck(item) },
                                                            onRename = { downloadToRenameId = item.id },
                                                            onSaveToDevice = { launchSaveToDevice(item) },
                                                            onExport = { viewModel.exportDownload(context, item) },
                                                            onDelete = { downloadToDeleteId = item.id }
                                                        )
                                                    }
                                                }
                                                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                            }
                                        }
                                    } else {
                                        items(filteredDownloads, key = { it.fileName }) { item ->
                                            DownloadHubCard(
                                                item = item,
                                                onOpenOffline = {
                                                    if (item.status == "completed" && item.uri != null) {
                                                        onOpenVideo(
                                                            item.videoId,
                                                            item.effectiveTitle,
                                                            item.channel,
                                                            item.thumbnail,
                                                            item.uri,
                                                            null,
                                                            0,
                                                            true
                                                        )
                                                    }
                                                },
                                                onOpenSourceOnline = {
                                                    onOpenVideo(
                                                        item.videoId,
                                                        item.effectiveTitle,
                                                        item.channel,
                                                        item.thumbnail,
                                                        null,
                                                        null,
                                                        0,
                                                        false
                                                    )
                                                },
                                                onPause = { viewModel.pauseDownload(item) },
                                                onResumeOrRetry = { resumeDownloadWithNotificationCheck(item) },
                                                onRename = { downloadToRenameId = item.id },
                                                onSaveToDevice = { launchSaveToDevice(item) },
                                                onExport = { viewModel.exportDownload(context, item) },
                                                onDelete = { downloadToDeleteId = item.id }
                                            )
                                        }
                                    }
                                }
                            }

                            LibraryTab.PLAYLISTS -> {
                                if (authState.hasYouTubeScope && history.isNotEmpty()) {
                                    item(key = "signed_in_history_strip") {
                                        HistoryHorizontalStrip(
                                            items = history,
                                            catalog = catalog,
                                            onViewAll = { viewModel.selectTab(LibraryTab.HISTORY) },
                                            onOpenVideo = { entry, meta ->
                                                onOpenVideo(
                                                    entry.videoId,
                                                    meta?.title ?: entry.title,
                                                    meta?.channel ?: entry.channel,
                                                    meta?.thumbnail ?: entry.thumbnail,
                                                    null,
                                                    null,
                                                    0,
                                                    false
                                                )
                                            }
                                        )
                                    }
                                    item(key = "playlists_subtab_row") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(bottom = 8.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            PlaylistsSubTab.entries.forEach { subTab ->
                                                HampVidCategoryChip(
                                                    label = subTab.label,
                                                    selected = state.playlistsSubTab == subTab,
                                                    onClick = { viewModel.setPlaylistsSubTab(subTab) },
                                                    testTag = "library_playlists_subtab_${subTab.key}"
                                                )
                                            }
                                        }
                                    }
                                }

                                val showRecents = authState.hasYouTubeScope && state.playlistsSubTab == PlaylistsSubTab.RECENTS
                                if (showRecents) {
                                    if (recentIds.isEmpty()) {
                                        item(key = "recents_empty") {
                                            LibraryEmptyState(
                                                icon = Icons.Outlined.History,
                                                title = "No recent videos yet",
                                                detail = "Videos you watch, save, or like will show up here."
                                            )
                                        }
                                    } else {
                                        items(recentIds, key = { "recent_$it" }) { vid ->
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
                                                onRemove = null,
                                                onMoreClick = { historyOptionsVideoId = vid }
                                            )
                                        }
                                    }
                                } else {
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
                                                    val cover = pl.videoIds.firstNotNullOfOrNull { vid ->
                                                        catalog[vid]?.thumbnail?.takeIf { it.isNotBlank() }
                                                            ?: historyById[vid]?.thumbnail?.takeIf { it.isNotBlank() }
                                                    }
                                                    Box(modifier = Modifier.weight(1f)) {
                                                        PlaylistListRow(
                                                            playlist = pl,
                                                            coverThumbnail = cover,
                                                            onClick = { viewModel.selectPlaylist(pl.id) }
                                                        )
                                                    }
                                                }
                                                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                            }
                                        }
                                    } else {
                                        items(playlists, key = { it.id }) { pl ->
                                            val cover = pl.videoIds.firstNotNullOfOrNull { vid ->
                                                catalog[vid]?.thumbnail?.takeIf { it.isNotBlank() }
                                                    ?: historyById[vid]?.thumbnail?.takeIf { it.isNotBlank() }
                                            }
                                            PlaylistListRow(
                                                playlist = pl,
                                                coverThumbnail = cover,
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
                            }

                            LibraryTab.HISTORY -> {
                                if (history.isEmpty()) {
                                    item(key = "history_empty") {
                                        LibraryEmptyState(
                                            icon = Icons.Outlined.History,
                                            title = "No watch history yet",
                                            detail = "Videos you open will appear here."
                                        )
                                    }
                                } else {
                                    item(key = "history_search_filter") {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(bottom = 6.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedTextField(
                                                value = state.historySearchQuery,
                                                onValueChange = { viewModel.setHistorySearchQuery(it) },
                                                placeholder = {
                                                    Text(
                                                        text = "Search watch history…",
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = HampVidSemantic.colors.foregroundMuted
                                                    )
                                                },
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = Icons.Filled.Search,
                                                        contentDescription = null,
                                                        tint = HampVidSemantic.colors.foregroundMuted,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                },
                                                trailingIcon = {
                                                    if (state.historySearchQuery.isNotEmpty()) {
                                                        IconButton(
                                                            onClick = { viewModel.setHistorySearchQuery("") },
                                                            modifier = Modifier.testTag("history_search_clear")
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Filled.Close,
                                                                contentDescription = "Clear search",
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                        }
                                                    }
                                                },
                                                singleLine = true,
                                                shape = RoundedCornerShape(12.dp),
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                                                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                                                    unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("history_search_input")
                                            )
                                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                items(HistoryFilterChip.entries, key = { it.key }) { chip ->
                                                    HampVidCategoryChip(
                                                        label = chip.label,
                                                        selected = state.historyFilter == chip,
                                                        onClick = { viewModel.setHistoryFilter(chip) },
                                                        testTag = "history_filter_${chip.key}"
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (historyDateSections.isEmpty()) {
                                        item(key = "history_filtered_empty") {
                                            LibraryEmptyState(
                                                icon = Icons.Outlined.History,
                                                title = "No matching history",
                                                detail = "Try clearing your search or picking another filter.",
                                                actionLabel = "Reset filters",
                                                onAction = {
                                                    viewModel.setHistorySearchQuery("")
                                                    viewModel.setHistoryFilter(HistoryFilterChip.ALL)
                                                },
                                                actionTestTag = "history_reset_filters_button"
                                            )
                                        }
                                    } else {
                                        historyDateSections.forEach { section ->
                                            item(key = "history_date_${section.key}") {
                                                LibraryDateHeader(label = section.label)
                                            }
                                            if (isTwoColumn) {
                                                val videoRows = section.items.chunked(2)
                                                items(videoRows, key = { "hd_${section.key}_" + it.first().videoId }) { pair ->
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                                                    ) {
                                                        pair.forEach { entry ->
                                                            val meta = catalog[entry.videoId] ?: historyById[entry.videoId]
                                                            Box(modifier = Modifier.weight(1f)) {
                                                                LocalVideoRow(
                                                                    videoId = entry.videoId,
                                                                    metadata = meta,
                                                                    progress = entry.progress,
                                                                    lastWatchedAt = entry.lastWatchedAt,
                                                                    onOpen = {
                                                                        onOpenVideo(
                                                                            entry.videoId,
                                                                            meta?.title,
                                                                            meta?.channel,
                                                                            meta?.thumbnail,
                                                                            null,
                                                                            null,
                                                                            0,
                                                                            false
                                                                        )
                                                                    },
                                                                    onRemove = null,
                                                                    onMoreClick = { historyOptionsVideoId = entry.videoId }
                                                                )
                                                            }
                                                        }
                                                        if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            } else {
                                                items(section.items, key = { "h_${section.key}_${it.videoId}" }) { entry ->
                                                    val meta = catalog[entry.videoId] ?: historyById[entry.videoId]
                                                    LocalVideoRow(
                                                        videoId = entry.videoId,
                                                        metadata = meta,
                                                        progress = entry.progress,
                                                        lastWatchedAt = entry.lastWatchedAt,
                                                        onOpen = {
                                                            onOpenVideo(
                                                                entry.videoId,
                                                                meta?.title,
                                                                meta?.channel,
                                                                meta?.thumbnail,
                                                                null,
                                                                null,
                                                                0,
                                                                false
                                                            )
                                                        },
                                                        onRemove = null,
                                                        onMoreClick = { historyOptionsVideoId = entry.videoId }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            LibraryTab.SAVED, LibraryTab.LIKED -> {
                                val ids = if (state.activeTab == LibraryTab.LIKED) likedIds else savedIds
                                if (ids.isEmpty()) {
                                    item(key = "list_empty") {
                                        LibraryEmptyState(
                                            icon = if (state.activeTab == LibraryTab.LIKED) {
                                                Icons.Outlined.FavoriteBorder
                                            } else {
                                                Icons.Outlined.BookmarkBorder
                                            },
                                            title = if (state.activeTab == LibraryTab.LIKED) {
                                                "No liked videos yet"
                                            } else {
                                                "No saved videos yet"
                                            },
                                            detail = "Use the Like or Save action on a video to keep it in this library."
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
                                                        onRemove = if (state.activeTab == LibraryTab.LIKED) {
                                                            null
                                                        } else {
                                                            ({ viewModel.removeSave(vid) })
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
                                            onRemove = if (state.activeTab == LibraryTab.LIKED) {
                                                null
                                            } else {
                                                ({ viewModel.removeSave(vid) })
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

    downloadToRename?.let { target ->
        RenameDownloadDialog(
            item = target,
            onDismiss = { downloadToRenameId = null },
            onConfirm = { newTitle ->
                viewModel.renameDownloadTitle(target, newTitle)
                downloadToRenameId = null
            }
        )
    }

    downloadToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { downloadToDeleteId = null },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text(if (target.status == "completed") "Delete download" else "Cancel download") },
            text = { Text("Remove \"${target.effectiveTitle}\" from your device?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.removeDownload(target)
                        downloadToDeleteId = null
                    }
                ) {
                    Text(if (target.status == "completed") "Delete" else "Remove", color = HampVidSemantic.colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { downloadToDeleteId = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (confirmClearQueue) {
        AlertDialog(
            onDismissRequest = { confirmClearQueue = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Clear download queue?") },
            text = { Text("Stop and remove queued, paused, and failed transfers. Completed offline files will be kept.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.clearQueueDownloads()
                        confirmClearQueue = false
                    },
                    modifier = Modifier.testTag("confirm_clear_queue_button")
                ) {
                    Text("Clear queue", color = HampVidSemantic.colors.destructive)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearQueue = false }) {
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

    historyOptionsVideoId?.let { vid ->
        val meta = catalog[vid] ?: historyById[vid]
        val title = meta?.title?.takeIf { it.isNotBlank() } ?: "Video $vid"
        val channel = meta?.channel.orEmpty()
        val thumbnail = meta?.thumbnail.orEmpty()
        HistoryItemOptionsSheet(
            videoId = vid,
            title = title,
            channel = channel,
            thumbnail = thumbnail,
            isSaved = vid in savedIdSet,
            onDismiss = { historyOptionsVideoId = null },
            onPlayNow = {
                onOpenVideo(vid, title, channel, thumbnail, null, null, 0, false)
            },
            onToggleSave = { viewModel.toggleSaveVideo(vid, meta) },
            onSaveToPlaylist = { playlistPickerVideoId = vid },
            onRemoveFromHistory = { viewModel.removeHistoryItem(vid) }
        )
    }

    playlistPickerVideoId?.let { vid ->
        val meta = catalog[vid] ?: historyById[vid]
        val title = meta?.title?.takeIf { it.isNotBlank() } ?: "Video $vid"
        val channel = meta?.channel.orEmpty()
        val thumbnail = meta?.thumbnail.orEmpty()
        val liveVideo = LiveVideo(
            id = vid,
            title = title,
            description = "",
            channel = channel,
            channelId = "",
            publishedAt = "",
            thumbnail = thumbnail,
            watchUrl = "https://www.youtube.com/watch?v=$vid"
        )
        SaveVideoToPlaylistSheet(
            video = liveVideo,
            isSaved = vid in savedIdSet,
            playlists = playlists,
            onDismiss = { playlistPickerVideoId = null },
            onToggleSave = { viewModel.toggleSaveVideo(vid, meta) },
            onTogglePlaylist = { playlistId, playlistName, currentlyAdded ->
                viewModel.toggleVideoInPlaylist(playlistId, playlistName, vid, meta, currentlyAdded)
            },
            onOpenPlaylists = {
                playlistPickerVideoId = null
                viewModel.selectTab(LibraryTab.PLAYLISTS)
            }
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
