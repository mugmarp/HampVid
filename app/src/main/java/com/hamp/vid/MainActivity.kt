package com.hamp.vid

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import com.hamp.vid.data.cloud.CloudSyncViewModel
import com.hamp.vid.data.cloud.authStateFlow
import com.hamp.vid.data.download.NativeDownloadService
import com.hamp.vid.playback.HampVidPlaybackHost
import com.hamp.vid.playback.HampVidPlaybackService
import com.hamp.vid.ui.hampVidViewModelFactory
import com.hamp.vid.ui.channel.ChannelScreen
import com.hamp.vid.ui.channel.ChannelViewModel
import com.hamp.vid.ui.home.HomeScreen
import com.hamp.vid.ui.home.HomeViewModel
import com.hamp.vid.ui.library.LibraryScreen
import com.hamp.vid.ui.library.LibraryViewModel
import com.hamp.vid.ui.navigation.ChannelRoute
import com.hamp.vid.ui.navigation.HomeRoute
import com.hamp.vid.ui.navigation.LibraryRoute
import com.hamp.vid.ui.navigation.PlayerRoute
import com.hamp.vid.ui.navigation.ProfileRoute
import com.hamp.vid.ui.navigation.SearchRoute
import com.hamp.vid.ui.navigation.SettingsAboutRoute
import com.hamp.vid.ui.navigation.SettingsAccountRoute
import com.hamp.vid.ui.navigation.SettingsAppearanceRoute
import com.hamp.vid.ui.navigation.SettingsGraph
import com.hamp.vid.ui.navigation.SettingsPlaybackRoute
import com.hamp.vid.ui.navigation.SettingsRoute
import com.hamp.vid.ui.navigation.SettingsSponsorBlockRoute
import com.hamp.vid.ui.navigation.SettingsStorageRoute
import com.hamp.vid.ui.navigation.SettingsSubscriptionsRoute
import com.hamp.vid.ui.navigation.ShortsRoute
import com.hamp.vid.domain.LiveState
import com.hamp.vid.domain.LiveVideo
import com.hamp.vid.playback.isLikelyAudioOnlyUri
import com.hamp.vid.ui.player.FloatingMiniPlayer
import com.hamp.vid.ui.player.GlobalSaveOfflineSheetHost
import com.hamp.vid.ui.player.PipControlBroadcastEffect
import com.hamp.vid.ui.player.PlayerPipMath
import com.hamp.vid.ui.player.PlayerScreen
import com.hamp.vid.ui.player.PlayerViewModel
import com.hamp.vid.ui.player.SaveOfflineSheetViewModel
import com.hamp.vid.ui.shorts.ShortsPlayerScreen
import com.hamp.vid.ui.shorts.ShortsPlayerViewModel
import com.hamp.vid.ui.shorts.ShortsSessionHolder
import com.hamp.vid.ui.player.buildPipParams
import com.hamp.vid.ui.player.isPipSupported
import com.hamp.vid.ui.player.rememberPipModeState
import com.hamp.vid.ui.profile.ProfileScreen
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.search.SearchScreen
import com.hamp.vid.ui.search.SearchViewModel
import com.hamp.vid.ui.settings.SettingsAboutScreen
import com.hamp.vid.ui.settings.SettingsAccountScreen
import com.hamp.vid.ui.settings.SettingsAppearanceScreen
import com.hamp.vid.ui.settings.SettingsPlaybackScreen
import com.hamp.vid.ui.settings.SettingsScreen
import com.hamp.vid.ui.settings.SettingsStorageScreen
import com.hamp.vid.ui.settings.SettingsSubscriptionsScreen
import com.hamp.vid.ui.theme.HampVidColors
import com.hamp.vid.ui.theme.HampVidLightColors
import com.hamp.vid.ui.theme.HampVidSemantic
import com.hamp.vid.ui.theme.HampVidTheme
import com.hamp.vid.ui.theme.resolveDarkTheme

class MainActivity : ComponentActivity() {
    private val pendingExternalTabFlow = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, Long>?>(null)

    private fun consumeExternalTabIntent(intent: Intent?) {
        val tabKey = intent?.getStringExtra(NativeDownloadService.EXTRA_OPEN_LIBRARY_TAB) ?: return
        intent.removeExtra(NativeDownloadService.EXTRA_OPEN_LIBRARY_TAB)
        if (tabKey.isNotBlank()) {
            pendingExternalTabFlow.value = tabKey to System.nanoTime()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeExternalTabIntent(intent)
    }

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeExternalTabIntent(intent)
        val app = applicationContext as HampVidApplication
        val systemInDark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val initialDark = resolveDarkTheme(app.playbackPreferences.themeMode.value, systemInDark)
        val initialBarColor = if (initialDark) HampVidColors.Background.toArgb() else HampVidLightColors.Background.toArgb()
        enableEdgeToEdge(
            statusBarStyle = if (initialDark) SystemBarStyle.dark(initialBarColor) else SystemBarStyle.light(initialBarColor, initialBarColor),
            navigationBarStyle = if (initialDark) SystemBarStyle.dark(initialBarColor) else SystemBarStyle.light(initialBarColor, initialBarColor)
        )
        setContent {
            val themeMode by app.playbackPreferences.themeMode.collectAsStateWithLifecycle()
            val darkTheme = resolveDarkTheme(
                themeMode = themeMode,
                systemInDarkTheme = androidx.compose.foundation.isSystemInDarkTheme()
            )
            androidx.compose.runtime.DisposableEffect(darkTheme) {
                val barColor = if (darkTheme) HampVidColors.Background.toArgb() else HampVidLightColors.Background.toArgb()
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) SystemBarStyle.dark(barColor) else SystemBarStyle.light(barColor, barColor),
                    navigationBarStyle = if (darkTheme) SystemBarStyle.dark(barColor) else SystemBarStyle.light(barColor, barColor)
                )
                onDispose {}
            }
            val windowSizeClass = calculateWindowSizeClass(this)
            val externalTabRequest by pendingExternalTabFlow.collectAsStateWithLifecycle()
            HampVidTheme(themeMode = themeMode, darkTheme = darkTheme) {
                HampVidAppShell(
                    widthSizeClass = windowSizeClass.widthSizeClass,
                    externalTabRequest = externalTabRequest,
                    onExternalTabRequestConsumed = { pendingExternalTabFlow.value = null }
                )
            }
        }
    }
}

private data class HampVidTabDestination(
    val labelResId: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String,
    val route: Any
)

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun HampVidAppShell(
    widthSizeClass: WindowWidthSizeClass,
    externalTabRequest: Pair<String, Long>? = null,
    onExternalTabRequestConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val componentActivity = activity as? ComponentActivity
    val pipSupported = remember(context) { context.isPipSupported() }
    val app = remember(context) { context.applicationContext as HampVidApplication }
    val lifecycleOwner = LocalLifecycleOwner.current
    val powerManager = remember(context) { context.applicationContext.getSystemService(PowerManager::class.java) }
    val playbackHolder: ActivePlaybackHolder = viewModel()
    val activePlayerVm by playbackHolder.activeViewModel.collectAsStateWithLifecycle()
    val activeExoPlayer by HampVidPlaybackHost.playerFlow.collectAsStateWithLifecycle()
    val playbackRuntime by HampVidPlaybackHost.runtimeState.collectAsStateWithLifecycle()
    val backgroundEnabled by app.playbackPreferences.backgroundPlayback.collectAsStateWithLifecycle()
    val autoEnterPipPref by app.playbackPreferences.autoEnterPip.collectAsStateWithLifecycle()
    val seekIntervalSecondsPref by app.playbackPreferences.seekIntervalSeconds.collectAsStateWithLifecycle()
    var playerAnyModalOpen by remember { mutableStateOf(false) }
    var pipSourceRectHint by remember { mutableStateOf<Rect?>(null) }
    val isInPipMode = rememberPipModeState(componentActivity) { entering ->
        HampVidPlaybackHost.updatePipMode(entering, updateDismissPending = true)
    }
    LaunchedEffect(isInPipMode) {
        HampVidPlaybackHost.updatePipMode(isInPipMode)
    }
    val firebaseAvailable = remember(context) { FirebaseApp.getApps(context.applicationContext).isNotEmpty() }
    val firebaseAuth = remember(firebaseAvailable) { if (firebaseAvailable) Firebase.auth else null }
    val authUserFlow = remember(firebaseAuth) {
        firebaseAuth?.authStateFlow() ?: kotlinx.coroutines.flow.flowOf(null)
    }
    val currentUser by authUserFlow.collectAsStateWithLifecycle(initialValue = firebaseAuth?.currentUser)
    var cloudSyncError by remember { mutableStateOf<String?>(null) }

    val activeUid = currentUser?.uid
    val mergeGateOpenForUid by app.googleAuthManager.cloudMergeGateOpenForUid.collectAsStateWithLifecycle()
    val authState by app.googleAuthManager.state.collectAsStateWithLifecycle()
    var startupYouTubeSyncedForUid by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(activity) {
        if (activity != null) {
            val wasSignedIn = app.googleAuthManager.state.value.isSignedIn
            val signedIn = app.googleAuthManager.attemptAutoSignIn(activity)
            if (signedIn && app.googleAuthManager.currentAccessToken() == null) {
                app.googleAuthManager.ensureSilentSessionOnStartup(force = !wasSignedIn)
            }
        }
    }

    LaunchedEffect(activeUid, mergeGateOpenForUid, authState.hasYouTubeScope) {
        val hasToken = app.googleAuthManager.currentAccessToken() != null
        if (activeUid == null) {
            startupYouTubeSyncedForUid = null
        } else if (
            hasToken &&
            mergeGateOpenForUid == activeUid &&
            startupYouTubeSyncedForUid != activeUid
        ) {
            startupYouTubeSyncedForUid = activeUid
            app.youTubeSyncRepository.syncAll(silentErrors = true)
        }
    }

    if (activeUid != null) {
        key(activeUid) {
            CloudSyncCoordinator(
                currentUserId = activeUid,
                networkMonitor = app.networkMonitor,
                onSyncError = { cloudSyncError = it }
            )
        }
    } else {
        LaunchedEffect(Unit) {
            cloudSyncError = null
        }
    }

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDest = backStackEntry?.destination
    var pendingLibraryTabKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingLibraryTabRequestId by rememberSaveable { mutableLongStateOf(0L) }
    val saveOfflineSheetVm: SaveOfflineSheetViewModel = viewModel(
        factory = hampVidViewModelFactory { appInstance ->
            SaveOfflineSheetViewModel(
                youTubeRepository = appInstance.youTubeRepository,
                libraryRepository = appInstance.libraryRepository,
                downloadRepository = appInstance.downloadRepository
            )
        }
    )
    val globalSnackbarHostState = remember { SnackbarHostState() }
    val appUiScope = rememberCoroutineScope()
    val saveOfflineFeedback by saveOfflineSheetVm.feedbackEvent.collectAsStateWithLifecycle()
    val globalSavedIds by app.libraryRepository.savedVideoIds.collectAsStateWithLifecycle(initialValue = emptyList())
    val globalPlaylists by app.libraryRepository.playlists.collectAsStateWithLifecycle(initialValue = emptyList())
    var globalOptionsVideo by remember { mutableStateOf<LiveVideo?>(null) }
    var globalPlaylistVideo by remember { mutableStateOf<LiveVideo?>(null) }
    var pendingShortSeek by remember { mutableStateOf<Pair<String, Long>?>(null) }
    val activePlaybackVideoId by HampVidPlaybackHost.activeVideoIdFlow.collectAsStateWithLifecycle()
    val activePlaybackRuntime by HampVidPlaybackHost.runtimeState.collectAsStateWithLifecycle()
    LaunchedEffect(pendingShortSeek, activePlaybackVideoId, activePlaybackRuntime.durationMs) {
        val target = pendingShortSeek ?: return@LaunchedEffect
        if (activePlaybackVideoId == target.first && activePlaybackRuntime.durationMs > 0L) {
            val safeTarget = target.second.coerceIn(0L, (activePlaybackRuntime.durationMs - 500L).coerceAtLeast(0L))
            if (safeTarget > 500L) {
                HampVidPlaybackHost.performUserSeek(safeTarget, fastKeyFrame = false)
            }
            pendingShortSeek = null
        }
    }
    val networkProfile by app.networkMonitor.profile.collectAsStateWithLifecycle()
    var prevOffline by remember { mutableStateOf(networkProfile.isOffline) }
    var reconnectToken by rememberSaveable { mutableLongStateOf(0L) }
    LaunchedEffect(networkProfile.isOffline) {
        if (prevOffline && !networkProfile.isOffline) {
            reconnectToken += 1L
        }
        prevOffline = networkProfile.isOffline
    }
    var homeReselectToken by rememberSaveable { mutableLongStateOf(0L) }
    var libraryReselectToken by rememberSaveable { mutableLongStateOf(0L) }

    val topLevelTabs = remember {
        listOf(
            HampVidTabDestination(R.string.tab_home, Icons.Filled.Home, Icons.Outlined.Home, "nav_home", HomeRoute),
            HampVidTabDestination(R.string.tab_library, Icons.Filled.Bookmark, Icons.Outlined.BookmarkBorder, "nav_library", LibraryRoute()),
            HampVidTabDestination(R.string.tab_profile, Icons.Filled.AccountCircle, Icons.Outlined.AccountCircle, "nav_profile", ProfileRoute)
        )
    }

    val isTopLevel = currentDest == null ||
        currentDest.hasRoute<HomeRoute>() ||
        currentDest.hasRoute<LibraryRoute>() ||
        currentDest.hasRoute<ProfileRoute>()

    val useNavigationRail = isTopLevel && widthSizeClass != WindowWidthSizeClass.Compact

    fun navigateTopLevel(route: Any) {
        if (route is HomeRoute && currentDest?.hasRoute<HomeRoute>() == true) {
            homeReselectToken += 1L
            return
        }
        if (route is LibraryRoute && currentDest?.hasRoute<LibraryRoute>() == true && pendingLibraryTabKey == null) {
            libraryReselectToken += 1L
            return
        }
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun openLibraryTab(tabKey: String) {
        pendingLibraryTabKey = tabKey
        pendingLibraryTabRequestId = System.nanoTime()
        navigateTopLevel(LibraryRoute())
    }

    LaunchedEffect(externalTabRequest) {
        val req = externalTabRequest ?: return@LaunchedEffect
        openLibraryTab(req.first)
        onExternalTabRequestConsumed()
    }

    fun openPlayerSession(
        videoId: String,
        title: String? = null,
        channel: String? = null,
        thumbnail: String? = null,
        localUri: String? = null,
        playlistId: String? = null,
        startIndex: Int = 0,
        queueOfflineDownloads: Boolean = false
    ) {
        if (pendingShortSeek?.first != videoId) {
            pendingShortSeek = null
        }
        val existing = playbackHolder.activeViewModel.value
        if (existing != null) {
            existing.openExternalVideo(
                newVideoId = videoId,
                newTitle = title,
                newChannel = channel,
                newThumbnail = thumbnail,
                newLocalUri = localUri,
                newPlaylistId = playlistId,
                newStartIndex = startIndex,
                newQueueOfflineDownloads = queueOfflineDownloads
            )
            HampVidPlaybackHost.bindViewModel(context, existing)
        } else {
            val created = playbackHolder.replaceWith {
                PlayerViewModel(
                    videoId = videoId,
                    initialTitle = title,
                    initialChannel = channel,
                    initialThumbnail = thumbnail,
                    localUri = localUri,
                    youTubeRepository = app.youTubeRepository,
                    libraryRepository = app.libraryRepository,
                    downloadRepository = app.downloadRepository,
                    youTubeSyncRepository = app.youTubeSyncRepository,
                    initialNetworkProfile = app.networkMonitor.profile.value,
                    initialPlaylistId = playlistId,
                    initialQueueIndex = startIndex,
                    queueOfflineDownloads = queueOfflineDownloads,
                    playbackPreferences = app.playbackPreferences,
                    subscriptionBadgeTracker = app.subscriptionBadgeTracker
                )
            }
            HampVidPlaybackHost.bindViewModel(context, created)
        }
        val drainedQueue = app.globalQueueManager.consumeIntoPlayer(videoId)
        if (drainedQueue.isNotEmpty()) {
            playbackHolder.activeViewModel.value?.appendVideosToQueue(drainedQueue)
        }
        navController.navigate(
            PlayerRoute(
                videoId = videoId,
                title = title,
                channel = channel,
                thumbnail = thumbnail,
                localUri = localUri,
                playlistId = playlistId,
                startIndex = startIndex,
                queueOfflineDownloads = queueOfflineDownloads
            )
        ) {
            launchSingleTop = true
        }
    }

    fun openDownloadSheetForVideo(
        video: LiveVideo,
        preloadedDetails: com.hamp.vid.domain.LiveVideoDetails? = null
    ) {
        val activeState = activePlayerVm?.uiState?.value
            ?.takeIf { it.videoId == video.id && !it.offlineOnly }
        saveOfflineSheetVm.open(
            video = video,
            preloadedDetails = preloadedDetails ?: activeState?.details,
            preloadedCaptionTracks = activeState?.captionTracks.orEmpty(),
            preloadedComments = activeState?.comments.orEmpty(),
            preloadedCommentCount = activeState?.commentCount,
            preloadedCommentsDisabled = activeState?.commentsDisabled ?: false
        )
    }

    fun enqueueVideoGlobally(video: LiveVideo, playNext: Boolean) {
        val currentVm = playbackHolder.activeViewModel.value
        if (currentVm != null) {
            if (playNext) currentVm.playNextInQueue(video) else currentVm.playLastInQueue(video)
            appUiScope.launch {
                globalSnackbarHostState.currentSnackbarData?.dismiss()
                globalSnackbarHostState.showSnackbar(
                    message = if (playNext) "Playing next: ${video.title}" else "Added to queue: ${video.title}",
                    duration = SnackbarDuration.Short
                )
            }
        } else {
            if (playNext) app.globalQueueManager.playNext(video) else app.globalQueueManager.addToQueue(video)
            appUiScope.launch {
                globalSnackbarHostState.currentSnackbarData?.dismiss()
                val res = globalSnackbarHostState.showSnackbar(
                    message = if (playNext) "Queued next: ${video.title}" else "Added to queue: ${video.title}",
                    actionLabel = "Play",
                    duration = SnackbarDuration.Short
                )
                if (res == SnackbarResult.ActionPerformed) {
                    val head = app.globalQueueManager.pendingQueue.value.firstOrNull() ?: video
                    openPlayerSession(
                        videoId = head.id,
                        title = head.title,
                        channel = head.channel,
                        thumbnail = head.thumbnail
                    )
                }
            }
        }
    }

    fun openShortsSession(shorts: List<LiveVideo>, startIndex: Int) {
        if (shorts.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, shorts.lastIndex)
        val startVideo = shorts[safeIdx]
        app.shortsMetadataStore.markShorts(shorts.map { it.id })
        HampVidPlaybackHost.pauseForExternalPlayer()
        ShortsSessionHolder.setSession(shorts)
        navController.navigate(
            ShortsRoute(
                startVideoId = startVideo.id,
                startIndex = safeIdx
            )
        ) {
            launchSingleTop = true
        }
    }

    fun closeMiniPlayer() {
        HampVidPlaybackHost.closeSession(playbackHolder.activeViewModel.value) {
            runCatching {
                context.stopService(Intent(context, HampVidPlaybackService::class.java))
            }
        }
        playbackHolder.clearActive()
    }

    // Keep MediaController connected whenever an active session exists so notifications survive minimizing.
    val hasActiveSession = activePlayerVm != null
    DisposableEffect(context, hasActiveSession) {
        if (!hasActiveSession) return@DisposableEffect onDispose {}
        val sessionToken = SessionToken(context, ComponentName(context, HampVidPlaybackService::class.java))
        val future = MediaController.Builder(context, sessionToken).buildAsync()
        onDispose {
            runCatching { MediaController.releaseFuture(future) }
        }
    }

    // Keep global PiP parameters & listeners armed across both PlayerRoute and FloatingMiniPlayer.
    val vmForState = activePlayerVm
    val activeMiniState = if (vmForState != null) {
        val collected by vmForState.uiState.collectAsStateWithLifecycle()
        collected
    } else {
        null
    }
    val isLiveStream = activeMiniState?.details?.liveState == LiveState.LIVE || activeMiniState?.details?.livestream == true
    val isPipSeekable = activeExoPlayer != null && (!isLiveStream || playbackRuntime.durationMs > 0L)
    val hasVideoTrack = playbackRuntime.hasVideoTrack &&
        !isLikelyAudioOnlyUri(activeMiniState?.localUri) &&
        activeMiniState?.audioOnlyMode != true
    val isOnPlayerRouteForPip = currentDest?.hasRoute<PlayerRoute>() == true
    val globalCanAutoEnterPip = PlayerPipMath.canAutoEnterPip(
        pipSupported = pipSupported,
        autoEnterPipEnabled = autoEnterPipPref,
        isPlaying = playbackRuntime.isPlaying,
        hasActivePlayer = activeExoPlayer != null,
        hasActiveSource = activeMiniState?.activeSource != null,
        hasVideoTrack = hasVideoTrack,
        hasPlaybackError = activeMiniState?.playbackError != null,
        anyModalOpen = isOnPlayerRouteForPip && playerAnyModalOpen
    )
    LaunchedEffect(globalCanAutoEnterPip, isOnPlayerRouteForPip) {
        HampVidPlaybackHost.setCanAutoEnterPip(globalCanAutoEnterPip)
    }
    val globalPipParams = remember(
        context,
        playbackRuntime.videoWidth,
        playbackRuntime.videoHeight,
        pipSourceRectHint,
        globalCanAutoEnterPip,
        playbackRuntime.isPlaying,
        activeMiniState?.hasAnyAdjacentTrack,
        activeMiniState?.hasPrevious,
        activeMiniState?.nextQueueItem,
        isPipSeekable,
        seekIntervalSecondsPref
    ) {
        buildPipParams(
            context = context,
            videoWidth = playbackRuntime.videoWidth,
            videoHeight = playbackRuntime.videoHeight,
            sourceRectHint = pipSourceRectHint,
            autoEnterEnabled = globalCanAutoEnterPip,
            isPlaying = playbackRuntime.isPlaying,
            hasQueueNavigation = activeMiniState?.hasAnyAdjacentTrack == true,
            hasPrevious = activeMiniState?.hasPrevious == true,
            hasNext = activeMiniState?.nextQueueItem != null,
            isSeekable = isPipSeekable,
            seekIntervalSeconds = seekIntervalSecondsPref
        )
    }
    val latestGlobalCanAutoEnterPip by rememberUpdatedState(globalCanAutoEnterPip)
    val latestGlobalPipParams by rememberUpdatedState(globalPipParams)
    val latestIsInPipMode by rememberUpdatedState(isInPipMode)

    LaunchedEffect(componentActivity, pipSupported, hasActiveSession, globalPipParams) {
        if (componentActivity != null && pipSupported) {
            runCatching {
                if (hasActiveSession) {
                    componentActivity.setPictureInPictureParams(globalPipParams)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    componentActivity.setPictureInPictureParams(
                        PictureInPictureParams.Builder()
                            .setAutoEnterEnabled(false)
                            .build()
                    )
                }
            }
        }
    }

    // Pre-Android 12 (API 26..30) auto-PiP on user leave hint across both full player and floating miniplayer.
    DisposableEffect(componentActivity, pipSupported) {
        if (componentActivity == null || !pipSupported || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return@DisposableEffect onDispose {}
        }
        val leaveListener = Runnable {
            if (latestGlobalCanAutoEnterPip && !componentActivity.isInPictureInPictureMode) {
                runCatching {
                    componentActivity.enterPictureInPictureMode(latestGlobalPipParams)
                }
            }
        }
        componentActivity.addOnUserLeaveHintListener(leaveListener)
        onDispose {
            componentActivity.removeOnUserLeaveHintListener(leaveListener)
        }
    }

    PipControlBroadcastEffect(
        enabled = isInPipMode && activePlayerVm != null,
        context = context,
        onPlayPause = {
            activePlayerVm?.let { HampVidPlaybackHost.togglePlayPause(context, it) }
        },
        onNext = {
            HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
            activePlayerVm?.playNext()
        },
        onPrevious = {
            val vm = activePlayerVm
            if (vm != null) {
                val player = activeExoPlayer
                val pos = player?.currentPosition?.coerceAtLeast(0L) ?: playbackRuntime.positionMs
                if (pos > 5_000L && isPipSeekable) {
                    vm.prepareExplicitRestart()
                    HampVidPlaybackHost.performUserSeek(0L, fastKeyFrame = false)
                } else {
                    HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
                    if (!vm.playPrevious() && isPipSeekable) {
                        vm.prepareExplicitRestart()
                        HampVidPlaybackHost.performUserSeek(0L, fastKeyFrame = false)
                    }
                }
            }
        },
        onRewind = {
            val player = activeExoPlayer
            if (player != null && isPipSeekable) {
                val stepMs = seekIntervalSecondsPref.coerceAtLeast(5) * 1000L
                val next = (player.currentPosition - stepMs).coerceAtLeast(0L)
                HampVidPlaybackHost.performUserSeek(next, fastKeyFrame = false)
            }
        },
        onForward = {
            val player = activeExoPlayer
            if (player != null && isPipSeekable) {
                val stepMs = seekIntervalSecondsPref.coerceAtLeast(5) * 1000L
                val maxDur = player.duration.takeIf { it > 0L } ?: playbackRuntime.durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE
                val next = (player.currentPosition + stepMs).coerceAtMost(maxDur)
                HampVidPlaybackHost.performUserSeek(next, fastKeyFrame = false)
            }
        }
    )

    // Coordinate Activity lifecycle globally so background playback & screen-off work whether expanded or minimized.
    DisposableEffect(lifecycleOwner, activePlayerVm, backgroundEnabled) {
        val vm = activePlayerVm ?: return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    HampVidPlaybackHost.onHostStart(context, vm)
                }
                Lifecycle.Event.ON_RESUME -> {
                    HampVidPlaybackHost.onHostResume()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    HampVidPlaybackHost.onHostPause(
                        isChangingConfigurations = activity?.isChangingConfigurations == true,
                        activityInPipMode = activity?.isInPictureInPictureMode == true || latestIsInPipMode,
                        backgroundEnabled = backgroundEnabled,
                        viewModel = vm
                    )
                }
                Lifecycle.Event.ON_STOP -> {
                    HampVidPlaybackHost.onHostStop(
                        isChangingConfigurations = activity?.isChangingConfigurations == true,
                        isInteractive = powerManager?.isInteractive != false,
                        backgroundEnabled = backgroundEnabled,
                        alwaysStopServiceOnSuspend = false,
                        onStopService = {
                            runCatching {
                                context.stopService(Intent(context, HampVidPlaybackService::class.java))
                            }
                        }
                    )
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    @Composable
    fun sharedSettingsViewModel(entry: NavBackStackEntry): ProfileSettingsViewModel {
        val parentEntry = remember(entry) {
            navController.getBackStackEntry<SettingsGraph>()
        }
        return viewModel(
            viewModelStoreOwner = parentEntry,
            factory = hampVidViewModelFactory { appInstance ->
                ProfileSettingsViewModel(
                    libraryRepository = appInstance.libraryRepository,
                    downloadRepository = appInstance.downloadRepository,
                    youTubeSyncRepository = appInstance.youTubeSyncRepository,
                    playbackPreferences = appInstance.playbackPreferences,
                    subscriptionBadgeTracker = appInstance.subscriptionBadgeTracker,
                    youTubeRepository = appInstance.youTubeRepository
                )
            }
        )
    }

    val isOnPlayerRoute = currentDest?.hasRoute<PlayerRoute>() == true
    val isOnShortsRoute = currentDest?.hasRoute<ShortsRoute>() == true
    val isMinimizedInApp = activePlayerVm != null && !isOnPlayerRoute && !isOnShortsRoute && !isInPipMode
    val isAudioOnlyMinimized = activeMiniState != null &&
        com.hamp.vid.ui.player.MiniPlayerRouting.shouldUseDockedAudioBar(
            audioOnlyMode = activeMiniState.audioOnlyMode,
            isAudioOnlyUri = isLikelyAudioOnlyUri(activeMiniState.localUri)
        )
    val showFloatingMiniPlayer = isMinimizedInApp && !isAudioOnlyMinimized
    val showDockedAudioBar = isMinimizedInApp && isAudioOnlyMinimized
    val showBottomNav = isTopLevel && !useNavigationRail && !isInPipMode
    var bottomNavVisible by remember { mutableStateOf(true) }
    val currentRouteKey = currentDest?.route
    LaunchedEffect(currentRouteKey, showBottomNav) {
        bottomNavVisible = true
    }
    val navBarInsetBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val statusBarInsetTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val density = LocalDensity.current
    val hideThresholdPx = with(density) { 56.dp.toPx() }
    val showThresholdPx = with(density) { 16.dp.toPx() }
    val bottomNavScrollConnection = remember(showBottomNav, hideThresholdPx, showThresholdPx) {
        var accumulatedDeltaY = 0f
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource
            ): Offset {
                if (!showBottomNav) return Offset.Zero
                val dy = consumed.y
                if (kotlin.math.abs(dy) < 1f) return Offset.Zero
                if ((dy < 0f && accumulatedDeltaY > 0f) || (dy > 0f && accumulatedDeltaY < 0f)) {
                    accumulatedDeltaY = 0f
                }
                accumulatedDeltaY += dy
                if (accumulatedDeltaY <= -hideThresholdPx && bottomNavVisible) {
                    bottomNavVisible = false
                    accumulatedDeltaY = 0f
                } else if (accumulatedDeltaY >= showThresholdPx && !bottomNavVisible) {
                    bottomNavVisible = true
                    accumulatedDeltaY = 0f
                }
                return Offset.Zero
            }
        }
    }
    val bottomNavShowing = showBottomNav && bottomNavVisible
    var bottomBarHeightPx by remember { mutableIntStateOf(0) }
    var dockedBarHeightPx by remember { mutableIntStateOf(0) }
    val measuredBottomBarHeightDp = with(density) { bottomBarHeightPx.toDp() }
    val measuredDockedBarHeightDp = with(density) { dockedBarHeightPx.toDp() }
    val targetBottomClearanceDp = if (bottomNavShowing) {
        if (measuredBottomBarHeightDp > 0.dp) measuredBottomBarHeightDp else navBarInsetBottom + 54.dp
    } else {
        navBarInsetBottom
    }
    val bottomClearanceDp by animateDpAsState(
        targetValue = targetBottomClearanceDp,
        animationSpec = tween(durationMillis = 180),
        label = "bottom_nav_clearance"
    )
    val snackbarBottomClearanceDp = when {
        showDockedAudioBar && !bottomNavShowing -> {
            if (measuredDockedBarHeightDp > 0.dp) measuredDockedBarHeightDp else navBarInsetBottom + 64.dp
        }
        showDockedAudioBar -> {
            bottomClearanceDp + if (measuredDockedBarHeightDp > 0.dp) measuredDockedBarHeightDp else 64.dp
        }
        else -> bottomClearanceDp
    }

    val globalErrorSnackbarController = com.hamp.vid.ui.components.rememberErrorSnackbarController(globalSnackbarHostState)
    var lastSeenGlobalSleepTimerNonce by remember(activePlayerVm) {
        mutableIntStateOf(activeMiniState?.sleepTimerExpiredNonce ?: 0)
    }
    LaunchedEffect(activeMiniState?.sleepTimerExpiredNonce, activePlayerVm) {
        val nonce = activeMiniState?.sleepTimerExpiredNonce ?: return@LaunchedEffect
        if (nonce > lastSeenGlobalSleepTimerNonce) {
            lastSeenGlobalSleepTimerNonce = nonce
            if (!isOnPlayerRoute) {
                globalSnackbarHostState.showSnackbar(
                    message = "Sleep timer ended — paused",
                    duration = SnackbarDuration.Short
                )
            }
        }
    }
    LaunchedEffect(saveOfflineFeedback) {
        val event = saveOfflineFeedback ?: return@LaunchedEffect
        saveOfflineSheetVm.consumeFeedback()
        val errorDetail = event.errorDetail
        if (!event.queuedDownload && errorDetail != null) {
            globalErrorSnackbarController.show(errorDetail)
        } else {
            val result = globalSnackbarHostState.showSnackbar(
                message = event.message,
                actionLabel = if (event.queuedDownload) "View" else null,
                duration = SnackbarDuration.Short
            )
            if (event.queuedDownload && result == SnackbarResult.ActionPerformed) {
                openLibraryTab("offline")
            }
        }
    }
    com.hamp.vid.ui.components.ErrorDetailsSheetHost(globalErrorSnackbarController)

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier.nestedScroll(bottomNavScrollConnection),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                AnimatedVisibility(
                    visible = bottomNavShowing,
                    enter = slideInVertically(animationSpec = tween(180)) { it },
                    exit = slideOutVertically(animationSpec = tween(180)) { it }
                ) {
                    com.hamp.vid.ui.components.HampVidBottomBarSurface(
                        cornerRadius = 14.dp,
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.98f),
                        modifier = Modifier.onSizeChanged { bottomBarHeightPx = it.height }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .navigationBarsPadding()
                                .heightIn(min = 50.dp)
                                .padding(horizontal = 16.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            topLevelTabs.forEach { tab ->
                                val selected = when (tab.route) {
                                    is HomeRoute -> currentDest?.hasRoute<HomeRoute>() == true
                                    is LibraryRoute -> currentDest?.hasRoute<LibraryRoute>() == true
                                    is ProfileRoute -> currentDest?.hasRoute<ProfileRoute>() == true
                                    else -> false
                                }
                                val label = stringResource(tab.labelResId)
                                val contentTint = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    HampVidSemantic.colors.foregroundMuted
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .clickable(role = Role.Tab) {
                                            bottomNavVisible = true
                                            navigateTopLevel(tab.route)
                                        }
                                        .testTag(tab.testTag),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(
                                                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                                                else Color.Transparent
                                            )
                                            .padding(horizontal = 20.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                            contentDescription = label,
                                            tint = contentTint,
                                            modifier = Modifier.size(24.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
                .consumeWindowInsets(innerPadding)
        ) {
            if (useNavigationRail) {
                NavigationRail(
                    containerColor = MaterialTheme.colorScheme.background,
                    header = {
                        com.hamp.vid.ui.home.HampBrandMark(
                            size = 30,
                            modifier = Modifier.padding(top = 10.dp, bottom = 12.dp)
                        )
                    }
                ) {
                    topLevelTabs.forEach { tab ->
                        val selected = when (tab.route) {
                            is HomeRoute -> currentDest?.hasRoute<HomeRoute>() == true
                            is LibraryRoute -> currentDest?.hasRoute<LibraryRoute>() == true
                            is ProfileRoute -> currentDest?.hasRoute<ProfileRoute>() == true
                            else -> false
                        }
                        val label = stringResource(tab.labelResId)
                        NavigationRailItem(
                            selected = selected,
                            onClick = { navigateTopLevel(tab.route) },
                            icon = {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = label
                                )
                            },
                            label = { Text(label, maxLines = 1) },
                            alwaysShowLabel = true,
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = HampVidSemantic.colors.foregroundMuted,
                                unselectedTextColor = HampVidSemantic.colors.foregroundMuted,
                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            ),
                            modifier = Modifier.testTag("${tab.testTag}_rail")
                        )
                    }
                }
            }

            val showOfflineBanner = (networkProfile.isOffline || networkProfile.isCaptivePortal) &&
                currentDest?.hasRoute<PlayerRoute>() != true &&
                currentDest?.hasRoute<ShortsRoute>() != true
            Column(modifier = Modifier.weight(1f).fillMaxSize()) {
                AnimatedVisibility(
                    visible = showOfflineBanner,
                    enter = expandVertically(),
                    exit = shrinkVertically()
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("offline_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (networkProfile.isOffline) {
                                    Icons.Outlined.CloudOff
                                } else {
                                    Icons.Outlined.WifiOff
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(
                                    if (networkProfile.isOffline) {
                                        R.string.offline_banner_message
                                    } else {
                                        R.string.offline_banner_captive_portal
                                    }
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (networkProfile.isOffline) {
                                TextButton(
                                    onClick = { openLibraryTab("offline") },
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("offline_banner_downloads_button")
                                ) {
                                    Text(
                                        text = stringResource(R.string.offline_banner_action_downloads),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .then(
                            if (showOfflineBanner) Modifier.consumeWindowInsets(WindowInsets.statusBars)
                            else Modifier
                        )
                ) {
                NavHost(
                    navController = navController,
                    startDestination = HomeRoute
                ) {
                    composable<HomeRoute> {
                        val vm: HomeViewModel = viewModel(
                            factory = hampVidViewModelFactory { appInstance ->
                                HomeViewModel(
                                    youTubeRepository = appInstance.youTubeRepository,
                                    libraryRepository = appInstance.libraryRepository,
                                    subscriptionBadgeTracker = appInstance.subscriptionBadgeTracker,
                                    shortsMetadataStore = appInstance.shortsMetadataStore,
                                    playbackPreferences = appInstance.playbackPreferences,
                                    downloadRepository = appInstance.downloadRepository
                                )
                            }
                        )
                        val homeState by vm.uiState.collectAsStateWithLifecycle()
                        LaunchedEffect(reconnectToken) {
                            if (reconnectToken > 0L && !homeState.isLoading && (homeState.error != null || homeState.videos.isEmpty())) {
                                vm.retry()
                            }
                        }
                        HomeScreen(
                            viewModel = vm,
                            onOpenVideo = { video ->
                                if (video.isShort) {
                                    openShortsSession(listOf(video), 0)
                                } else {
                                    openPlayerSession(
                                        videoId = video.id,
                                        title = video.title,
                                        channel = video.channel,
                                        thumbnail = video.thumbnail
                                    )
                                }
                            },
                            onOpenShort = { shorts, index ->
                                openShortsSession(shorts, index)
                            },
                            onSaveOfflineVideo = { video -> openDownloadSheetForVideo(video) },
                            onMoreVideo = { video -> globalOptionsVideo = video },
                            onOpenSearch = {
                                navController.navigate(SearchRoute) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenChannel = { channelId, channelName, channelAvatar ->
                                navController.navigate(ChannelRoute(channelId, channelName, channelAvatar)) {
                                    launchSingleTop = true
                                }
                            },
                            externalSnackbarHostState = globalSnackbarHostState,
                            reselectToken = homeReselectToken,
                            onRevealBottomNav = { bottomNavVisible = true }
                        )
                    }

                    composable<SearchRoute> {
                        val vm: SearchViewModel = viewModel(
                            factory = hampVidViewModelFactory { appInstance ->
                                SearchViewModel(
                                    youTubeRepository = appInstance.youTubeRepository,
                                    libraryRepository = appInstance.libraryRepository,
                                    playbackPreferences = appInstance.playbackPreferences
                                )
                            }
                        )
                        SearchScreen(
                            viewModel = vm,
                            onOpenVideo = { video ->
                                if (video.isShort) {
                                    openShortsSession(listOf(video), 0)
                                } else {
                                    openPlayerSession(
                                        videoId = video.id,
                                        title = video.title,
                                        channel = video.channel,
                                        thumbnail = video.thumbnail
                                    )
                                }
                            },
                            onSaveOfflineVideo = { video -> openDownloadSheetForVideo(video) },
                            onMoreVideo = { video -> globalOptionsVideo = video },
                            onOpenChannel = { channelId, channelName, channelAvatar ->
                                navController.navigate(ChannelRoute(channelId, channelName, channelAvatar)) {
                                    launchSingleTop = true
                                }
                            },
                            onBack = { navController.popBackStack() }
                        )
                    }

                    composable<LibraryRoute> { entry ->
                        val args = entry.toRoute<LibraryRoute>()
                        val vm: LibraryViewModel = viewModel(
                            factory = hampVidViewModelFactory { appInstance ->
                                LibraryViewModel(
                                    libraryRepository = appInstance.libraryRepository,
                                    downloadRepository = appInstance.downloadRepository,
                                    youTubeSyncRepository = appInstance.youTubeSyncRepository,
                                    initialTab = pendingLibraryTabKey ?: args.initialTab,
                                    shortsMetadataStore = appInstance.shortsMetadataStore
                                )
                            }
                        )
                        LaunchedEffect(pendingLibraryTabRequestId, args.tabRequestId) {
                            val reqId = pendingLibraryTabRequestId
                            val tabKey = pendingLibraryTabKey
                            if (reqId > 0L && tabKey != null) {
                                vm.applyInitialTab(tabKey, reqId)
                                pendingLibraryTabKey = null
                                pendingLibraryTabRequestId = 0L
                            } else if (args.tabRequestId > 0L && args.initialTab != null) {
                                vm.applyInitialTab(args.initialTab, args.tabRequestId)
                            }
                        }
                        LibraryScreen(
                            viewModel = vm,
                            onOpenVideo = { id, title, channel, thumb, localUri, playlistId, startIndex, queueOffline ->
                                openPlayerSession(
                                    videoId = id,
                                    title = title,
                                    channel = channel,
                                    thumbnail = thumb,
                                    localUri = localUri,
                                    playlistId = playlistId,
                                    startIndex = startIndex,
                                    queueOfflineDownloads = queueOffline
                                )
                            },
                            onOpenShort = { shorts, index ->
                                openShortsSession(shorts, index)
                            },
                            onAddToQueue = { video -> enqueueVideoGlobally(video, playNext = false) },
                            onPlayNext = { video -> enqueueVideoGlobally(video, playNext = true) },
                            onDownloadVideo = { video -> openDownloadSheetForVideo(video) },
                            reselectToken = libraryReselectToken
                        )
                    }

                    composable<ProfileRoute> {
                        val vm: ProfileSettingsViewModel = viewModel(
                            factory = hampVidViewModelFactory { appInstance ->
                                ProfileSettingsViewModel(
                                    libraryRepository = appInstance.libraryRepository,
                                    downloadRepository = appInstance.downloadRepository,
                                    youTubeSyncRepository = appInstance.youTubeSyncRepository,
                                    playbackPreferences = appInstance.playbackPreferences,
                                    subscriptionBadgeTracker = appInstance.subscriptionBadgeTracker,
                                    youTubeRepository = appInstance.youTubeRepository
                                )
                            }
                        )
                        ProfileScreen(
                            viewModel = vm,
                            cloudSyncError = cloudSyncError,
                            onOpenSettings = { navController.navigate(SettingsGraph) },
                            onOpenLibraryTab = { tabKey -> openLibraryTab(tabKey) },
                            onOpenChannel = { channelId, channelName, channelAvatar ->
                                navController.navigate(ChannelRoute(channelId, channelName, channelAvatar)) {
                                    launchSingleTop = true
                                }
                            },
                            onOpenAppearanceSettings = { navController.navigate(SettingsAppearanceRoute) },
                            onOpenPlaybackSettings = { navController.navigate(SettingsPlaybackRoute) },
                            onOpenSponsorBlockSettings = { navController.navigate(SettingsSponsorBlockRoute) }
                        )
                    }

                    navigation<SettingsGraph>(startDestination = SettingsRoute) {
                        composable<SettingsRoute> { entry ->
                            val vm = sharedSettingsViewModel(entry)
                            SettingsScreen(
                                viewModel = vm,
                                onBack = { navController.popBackStack() },
                                onOpenAccount = { navController.navigate(SettingsAccountRoute) },
                                onOpenPlayback = { navController.navigate(SettingsPlaybackRoute) },
                                onOpenStorage = { navController.navigate(SettingsStorageRoute) },
                                onOpenSubscriptions = { navController.navigate(SettingsSubscriptionsRoute) },
                                onOpenAppearance = { navController.navigate(SettingsAppearanceRoute) },
                                onOpenSponsorBlock = { navController.navigate(SettingsSponsorBlockRoute) },
                                onOpenAbout = { navController.navigate(SettingsAboutRoute) }
                            )
                        }
                        composable<SettingsAccountRoute> { entry ->
                            SettingsAccountScreen(
                                viewModel = sharedSettingsViewModel(entry),
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable<SettingsPlaybackRoute> { entry ->
                            SettingsPlaybackScreen(
                                viewModel = sharedSettingsViewModel(entry),
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable<SettingsStorageRoute> { entry ->
                            SettingsStorageScreen(
                                viewModel = sharedSettingsViewModel(entry),
                                onBack = { navController.popBackStack() },
                                onOpenDownloadsHub = { openLibraryTab("offline") }
                            )
                        }
                        composable<SettingsSubscriptionsRoute> { entry ->
                            SettingsSubscriptionsScreen(
                                viewModel = sharedSettingsViewModel(entry),
                                onBack = { navController.popBackStack() },
                                onOpenChannel = { channelId, channelName, channelAvatar ->
                                    navController.navigate(ChannelRoute(channelId, channelName, channelAvatar)) {
                                        launchSingleTop = true
                                    }
                                }
                            )
                        }
                        composable<SettingsAppearanceRoute> { entry ->
                            SettingsAppearanceScreen(
                                viewModel = sharedSettingsViewModel(entry),
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable<SettingsSponsorBlockRoute> { entry ->
                            com.hamp.vid.ui.settings.SettingsSponsorBlockScreen(
                                viewModel = sharedSettingsViewModel(entry),
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable<SettingsAboutRoute> { entry ->
                            SettingsAboutScreen(
                                viewModel = sharedSettingsViewModel(entry),
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }

                    composable<PlayerRoute>(
                        enterTransition = { EnterTransition.None },
                        exitTransition = { ExitTransition.None },
                        popEnterTransition = { EnterTransition.None },
                        popExitTransition = { ExitTransition.None }
                    ) { entry ->
                        val args = entry.toRoute<PlayerRoute>()
                        val currentVm = activePlayerVm
                        if (currentVm == null) {
                            LaunchedEffect(args.videoId, args.localUri, args.playlistId, args.startIndex) {
                                playbackHolder.replaceWith {
                                    PlayerViewModel(
                                        videoId = args.videoId,
                                        initialTitle = args.title,
                                        initialChannel = args.channel,
                                        initialThumbnail = args.thumbnail,
                                        localUri = args.localUri,
                                        youTubeRepository = app.youTubeRepository,
                                        libraryRepository = app.libraryRepository,
                                        downloadRepository = app.downloadRepository,
                                        youTubeSyncRepository = app.youTubeSyncRepository,
                                        initialNetworkProfile = app.networkMonitor.profile.value,
                                        initialPlaylistId = args.playlistId,
                                        initialQueueIndex = args.startIndex,
                                        queueOfflineDownloads = args.queueOfflineDownloads,
                                        playbackPreferences = app.playbackPreferences,
                                        subscriptionBadgeTracker = app.subscriptionBadgeTracker
                                    )
                                }
                            }
                            Box(modifier = Modifier.fillMaxSize())
                        } else {
                            PlayerScreen(
                                viewModel = currentVm,
                                onBack = {
                                    if (navController.previousBackStackEntry != null) {
                                        navController.popBackStack()
                                    }
                                },
                                onOpenVideo = { rel -> currentVm.playRelatedVideo(rel) },
                                onPlayOnline = { currentVm.playCurrentOnline() },
                                onOpenPlaylists = { openLibraryTab("playlists") },
                                onDownloadVideo = { video -> openDownloadSheetForVideo(video) },
                                onOpenChannel = { channelId, channelName, channelAvatar ->
                                    navController.navigate(ChannelRoute(channelId, channelName, channelAvatar)) {
                                        launchSingleTop = true
                                    }
                                },
                                manageLifecycleInternally = false,
                                externalInPipMode = isInPipMode,
                                onExternalVideoBoundsChanged = { bounds ->
                                    if (bounds != pipSourceRectHint) {
                                        pipSourceRectHint = bounds
                                    }
                                },
                                onExternalAnyModalOpenChanged = { modalOpen ->
                                    playerAnyModalOpen = modalOpen
                                }
                            )
                        }
                    }

                    composable<ShortsRoute> { entry ->
                        val args = entry.toRoute<ShortsRoute>()
                        val initialShorts = remember(args.startVideoId) {
                            ShortsSessionHolder.resolveForRoute(args.startVideoId)
                        }
                        val vm: ShortsPlayerViewModel = viewModel(
                            factory = hampVidViewModelFactory { appInstance ->
                                ShortsPlayerViewModel(
                                    initialShorts = initialShorts,
                                    initialIndex = args.startIndex,
                                    youTubeRepository = appInstance.youTubeRepository,
                                    libraryRepository = appInstance.libraryRepository,
                                    shortsMetadataStore = appInstance.shortsMetadataStore,
                                    playbackPreferences = appInstance.playbackPreferences,
                                    youTubeSyncRepository = appInstance.youTubeSyncRepository
                                )
                            }
                        )
                        ShortsPlayerScreen(
                            viewModel = vm,
                            onBack = {
                                if (navController.previousBackStackEntry != null) {
                                    navController.popBackStack()
                                }
                            },
                            onOpenInFullPlayer = { short, positionMs ->
                                if (positionMs > 500L) {
                                    pendingShortSeek = short.id to positionMs
                                }
                                openPlayerSession(
                                    videoId = short.id,
                                    title = short.title,
                                    channel = short.channel,
                                    thumbnail = short.thumbnail
                                )
                            },
                            onSaveOfflineShort = { short, details ->
                                openDownloadSheetForVideo(short, preloadedDetails = details)
                            },
                            onOpenChannel = { channelId, channelName, channelAvatar ->
                                navController.navigate(ChannelRoute(channelId, channelName, channelAvatar)) {
                                    launchSingleTop = true
                                }
                            }
                        )
                    }

                    composable<ChannelRoute> { entry ->
                        val args = entry.toRoute<ChannelRoute>()
                        val vm: ChannelViewModel = viewModel(
                            factory = hampVidViewModelFactory { appInstance ->
                                ChannelViewModel(
                                    initialChannelId = args.channelId,
                                    initialChannelName = args.channelName,
                                    initialChannelAvatar = args.channelAvatar,
                                    youTubeRepository = appInstance.youTubeRepository,
                                    libraryRepository = appInstance.libraryRepository,
                                    downloadRepository = appInstance.downloadRepository,
                                    shortsMetadataStore = appInstance.shortsMetadataStore,
                                    youTubeSyncRepository = appInstance.youTubeSyncRepository
                                )
                            }
                        )
                        ChannelScreen(
                            viewModel = vm,
                            onBack = { navController.popBackStack() },
                            onOpenVideo = { video ->
                                if (video.isShort) {
                                    openShortsSession(listOf(video), 0)
                                } else {
                                    openPlayerSession(
                                        videoId = video.id,
                                        title = video.title,
                                        channel = video.channel,
                                        thumbnail = video.thumbnail
                                    )
                                }
                            },
                            onOpenShort = { _, index, allShorts ->
                                openShortsSession(allShorts, index)
                            },
                            onSaveOfflineVideo = { video -> openDownloadSheetForVideo(video) },
                            onMoreVideo = { video -> globalOptionsVideo = video }
                        )
                    }
                }
            }
                // Docked full-width bar strictly for minimized audio-only playback (Visha-style split),
                // placed inside the content Column so it never covers NavigationRail and feeds clear it automatically.
                AnimatedVisibility(
                    visible = showDockedAudioBar && activePlayerVm != null && activeMiniState != null,
                    enter = expandVertically(expandFrom = Alignment.Bottom),
                    exit = shrinkVertically(shrinkTowards = Alignment.Bottom),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (!bottomNavShowing) Modifier.navigationBarsPadding() else Modifier)
                        .onSizeChanged { dockedBarHeightPx = it.height }
                ) {
                    val vm = activePlayerVm
                    val mini = activeMiniState
                    if (vm != null && mini != null) {
                        val canRestartOrPrev = mini.hasPrevious || (isPipSeekable && playbackRuntime.positionMs > 5_000L)
                        com.hamp.vid.ui.player.MiniPlayerBar(
                            title = mini.title,
                            channel = mini.channel,
                            thumbnailUrl = mini.thumbnail,
                            isPlaying = playbackRuntime.isPlaying,
                            audioOnlyMode = true,
                            positionMs = playbackRuntime.positionMs,
                            bufferedPositionMs = playbackRuntime.bufferedPositionMs,
                            durationMs = playbackRuntime.durationMs,
                            canSkipPrevious = canRestartOrPrev,
                            canSkipNext = mini.nextQueueItem != null,
                            onSkipPrevious = if (mini.hasAnyAdjacentTrack) {
                                {
                                    if (isPipSeekable && playbackRuntime.positionMs > 5_000L) {
                                        vm.prepareExplicitRestart()
                                        HampVidPlaybackHost.performUserSeek(0L, fastKeyFrame = false)
                                    } else {
                                        HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
                                        vm.playPrevious()
                                    }
                                }
                            } else null,
                            onSkipNext = if (mini.hasAnyAdjacentTrack) {
                                {
                                    HampVidPlaybackHost.prepareForFreshPlayback(autoPlay = true)
                                    vm.playNext()
                                }
                            } else null,
                            onExpand = {
                                navController.navigate(
                                    PlayerRoute(
                                        videoId = mini.videoId,
                                        title = mini.title,
                                        channel = mini.channel,
                                        thumbnail = mini.thumbnail,
                                        localUri = mini.localUri,
                                        playlistId = mini.playlistId
                                    )
                                ) {
                                    launchSingleTop = true
                                }
                            },
                            onTogglePlayPause = {
                                HampVidPlaybackHost.togglePlayPause(context, vm)
                            },
                            onClose = {
                                pipSourceRectHint = null
                                closeMiniPlayer()
                            },
                            shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
                        )
                    }
                }
            }
        }
        }

        // YouTube-style free-floating, resizable, edge-tuckable in-app miniplayer above feeds/navigation
        if (showFloatingMiniPlayer) {
            val vm = activePlayerVm
            if (vm != null && activeMiniState != null) {
                FloatingMiniPlayer(
                    title = activeMiniState.title,
                    thumbnailUrl = activeMiniState.thumbnail,
                    exoPlayer = activeExoPlayer,
                    videoWidth = playbackRuntime.videoWidth,
                    videoHeight = playbackRuntime.videoHeight,
                    posterVisible = playbackRuntime.posterVisible,
                    isPlaying = playbackRuntime.isPlaying,
                    isEnded = playbackRuntime.isEnded,
                    audioOnlyMode = activeMiniState.audioOnlyMode,
                    positionMs = playbackRuntime.positionMs,
                    durationMs = playbackRuntime.durationMs,
                    topInsetPadding = statusBarInsetTop,
                    bottomInsetPadding = targetBottomClearanceDp,
                    onExpand = {
                        navController.navigate(
                            PlayerRoute(
                                videoId = activeMiniState.videoId,
                                title = activeMiniState.title,
                                channel = activeMiniState.channel,
                                thumbnail = activeMiniState.thumbnail,
                                localUri = activeMiniState.localUri,
                                playlistId = activeMiniState.playlistId
                            )
                        ) {
                            launchSingleTop = true
                        }
                    },
                    onTogglePlayPause = {
                        HampVidPlaybackHost.togglePlayPause(context, vm)
                    },
                    onClose = {
                        pipSourceRectHint = null
                        closeMiniPlayer()
                    },
                    onBoundsChanged = { bounds ->
                        if (bounds != pipSourceRectHint) {
                            pipSourceRectHint = bounds
                        }
                    }
                )
            }
        }

        // Seamless full-bleed OS PiP surface when minimized in the floating miniplayer and leaving the app
        if (isInPipMode && !isOnPlayerRoute && activePlayerVm != null && activeMiniState != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .testTag("global_pip_surface")
            ) {
                val player = activeExoPlayer
                if (player != null) {
                    AndroidView(
                        factory = { ctx ->
                            val view = LayoutInflater.from(ctx).inflate(
                                R.layout.hampvid_texture_player_view,
                                FrameLayout(ctx),
                                false
                            ) as PlayerView
                            view.apply {
                                useController = false
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                this.player = player
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            }
                        },
                        update = { view ->
                            if (view.player !== player) {
                                view.player = player
                            }
                            view.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                        },
                        onRelease = { view ->
                            view.player = null
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
                if ((player == null || playbackRuntime.posterVisible || activeMiniState.audioOnlyMode) &&
                    activeMiniState.thumbnail.isNotBlank()
                ) {
                    AsyncImage(
                        model = activeMiniState.thumbnail,
                        contentDescription = activeMiniState.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        SnackbarHost(
            hostState = globalSnackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(
                    start = 12.dp,
                    end = 12.dp,
                    bottom = snackbarBottomClearanceDp + 8.dp
                )
        )

        GlobalSaveOfflineSheetHost(
            viewModel = saveOfflineSheetVm,
            app = app
        )

        globalOptionsVideo?.let { target ->
            com.hamp.vid.ui.components.VideoOptionsSheet(
                video = target,
                isSaved = target.id in globalSavedIds,
                onDismiss = { globalOptionsVideo = null },
                onAddToQueue = { enqueueVideoGlobally(it, playNext = false) },
                onPlayNext = { enqueueVideoGlobally(it, playNext = true) },
                onDownload = { openDownloadSheetForVideo(it) },
                onToggleSave = { video ->
                    val currentlySaved = video.id in globalSavedIds
                    val meta = com.hamp.vid.data.db.LocalVideoMetadata(
                        title = video.title,
                        channel = video.channel,
                        thumbnail = video.thumbnail
                    )
                    appUiScope.launch {
                        runCatching { app.libraryRepository.toggleSave(video.id, meta, currentlySaved) }
                            .onSuccess {
                                globalSnackbarHostState.currentSnackbarData?.dismiss()
                                globalSnackbarHostState.showSnackbar(
                                    if (currentlySaved) "Removed from Watch later" else "Saved to Watch later"
                                )
                            }
                            .onFailure {
                                globalSnackbarHostState.currentSnackbarData?.dismiss()
                                globalSnackbarHostState.showSnackbar("Could not update Watch later")
                            }
                    }
                },
                onSaveToPlaylist = { globalPlaylistVideo = it }
            )
        }

        globalPlaylistVideo?.let { target ->
            com.hamp.vid.ui.components.SaveVideoToPlaylistSheet(
                video = target,
                isSaved = target.id in globalSavedIds,
                playlists = globalPlaylists,
                onDismiss = { globalPlaylistVideo = null },
                onToggleSave = {
                    val currentlySaved = target.id in globalSavedIds
                    val meta = com.hamp.vid.data.db.LocalVideoMetadata(
                        title = target.title,
                        channel = target.channel,
                        thumbnail = target.thumbnail
                    )
                    appUiScope.launch {
                        runCatching { app.libraryRepository.toggleSave(target.id, meta, currentlySaved) }
                            .onSuccess {
                                globalSnackbarHostState.currentSnackbarData?.dismiss()
                                globalSnackbarHostState.showSnackbar(
                                    if (currentlySaved) "Removed from Watch later" else "Saved to Watch later"
                                )
                            }
                            .onFailure {
                                globalSnackbarHostState.currentSnackbarData?.dismiss()
                                globalSnackbarHostState.showSnackbar("Could not update Watch later")
                            }
                    }
                },
                onTogglePlaylist = { playlistId, playlistName, currentlyAdded ->
                    val meta = com.hamp.vid.data.db.LocalVideoMetadata(
                        title = target.title,
                        channel = target.channel,
                        thumbnail = target.thumbnail
                    )
                    appUiScope.launch {
                        runCatching {
                            if (currentlyAdded) {
                                app.libraryRepository.removeVideoFromPlaylist(playlistId, target.id)
                            } else {
                                app.libraryRepository.addVideoToPlaylist(playlistId, target.id, meta)
                            }
                        }.onSuccess {
                            globalSnackbarHostState.currentSnackbarData?.dismiss()
                            globalSnackbarHostState.showSnackbar(
                                if (currentlyAdded) "Removed from $playlistName" else "Added to $playlistName"
                            )
                        }.onFailure {
                            globalSnackbarHostState.currentSnackbarData?.dismiss()
                            globalSnackbarHostState.showSnackbar("Could not update $playlistName")
                        }
                    }
                },
                onOpenPlaylists = {
                    globalPlaylistVideo = null
                    openLibraryTab("playlists")
                }
            )
        }
    }
}

@Composable
private fun CloudSyncCoordinator(
    currentUserId: String,
    networkMonitor: com.hamp.vid.data.network.NetworkMonitor,
    onSyncError: (String?) -> Unit
) {
    val syncViewModel: CloudSyncViewModel = viewModel(
        key = currentUserId,
        factory = hampVidViewModelFactory { app ->
            CloudSyncViewModel(
                firestoreRepository = app.firestoreLibraryRepository,
                libraryRepository = app.libraryRepository,
                authManager = app.googleAuthManager,
                currentUserId = currentUserId
            )
        }
    )
    syncViewModel.userProfileState.collectAsStateWithLifecycle()
    syncViewModel.cloudLibraryState.collectAsStateWithLifecycle()
    syncViewModel.cloudPlaylistsState.collectAsStateWithLifecycle()
    syncViewModel.cloudSubscriptionsState.collectAsStateWithLifecycle()
    val errorMsg by syncViewModel.syncErrorMessage.collectAsStateWithLifecycle()
    val pendingMerge by syncViewModel.pendingAccountMerge.collectAsStateWithLifecycle()
    val isResolvingMerge by syncViewModel.isResolvingMerge.collectAsStateWithLifecycle()
    val mergeResolutionError by syncViewModel.mergeResolutionError.collectAsStateWithLifecycle()
    val isOffline by networkMonitor.isOffline.collectAsStateWithLifecycle()
    var wasOffline by remember { mutableStateOf(isOffline) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current

    LaunchedEffect(errorMsg) {
        onSyncError(errorMsg)
    }

    LaunchedEffect(isOffline) {
        if (wasOffline && !isOffline) {
            syncViewModel.flushPendingHistory(ignoreBackoff = true)
        }
        wasOffline = isOffline
    }

    DisposableEffect(lifecycleOwner, syncViewModel) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                syncViewModel.flushPendingHistory(ignoreBackoff = true)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    pendingMerge?.let { prompt ->
        val summaryParts = buildList {
            if (prompt.historyCount > 0) add("${prompt.historyCount} history")
            if (prompt.likedCount > 0) add("${prompt.likedCount} liked")
            if (prompt.dislikedCount > 0) add("${prompt.dislikedCount} disliked")
            if (prompt.savedCount > 0) add("${prompt.savedCount} saved")
        }.joinToString(", ")
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { /* Require explicit choice before uploading previous account data */ },
            modifier = Modifier.testTag("account_merge_dialog"),
            containerColor = MaterialTheme.colorScheme.surface,
            title = { androidx.compose.material3.Text("Keep existing device library?") },
            text = {
                androidx.compose.foundation.layout.Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
                ) {
                    androidx.compose.material3.Text(
                        "This device has local data from a previous Google account ($summaryParts). " +
                            "Merge it into this account, or clear those personal lists to keep accounts separate? " +
                            "Local playlists and offline downloads are never removed."
                    )
                    mergeResolutionError?.let { msg ->
                        androidx.compose.material3.Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = HampVidSemantic.colors.destructive,
                            modifier = Modifier.testTag("account_merge_error_text")
                        )
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { syncViewModel.mergeLocalDataIntoCurrentAccount() },
                    enabled = !isResolvingMerge,
                    modifier = Modifier.testTag("account_merge_confirm_button")
                ) {
                    androidx.compose.material3.Text(
                        if (isResolvingMerge) "Working…" else "Merge into this account"
                    )
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(
                    onClick = { syncViewModel.clearPreviousLocalAndSyncCurrentAccount() },
                    enabled = !isResolvingMerge,
                    modifier = Modifier.testTag("account_merge_clear_button")
                ) {
                    androidx.compose.material3.Text(
                        "Keep separate (clear)",
                        color = HampVidSemantic.colors.destructive
                    )
                }
            }
        )
    }
}

internal class ActivePlaybackHolder : ViewModel() {
    private val sessionStore = ViewModelStore()
    private val _activeViewModel = kotlinx.coroutines.flow.MutableStateFlow<PlayerViewModel?>(null)
    val activeViewModel: kotlinx.coroutines.flow.StateFlow<PlayerViewModel?> = _activeViewModel

    fun replaceWith(factory: () -> PlayerViewModel): PlayerViewModel {
        sessionStore.clear()
        val provider = ViewModelProvider(
            sessionStore,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = factory() as T
            }
        )
        val created = provider[PlayerViewModel::class.java]
        _activeViewModel.value = created
        return created
    }

    fun clearActive() {
        _activeViewModel.value = null
        sessionStore.clear()
    }

    override fun onCleared() {
        _activeViewModel.value = null
        sessionStore.clear()
        super.onCleared()
    }
}

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
