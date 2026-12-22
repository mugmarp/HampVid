package com.hamp.vid

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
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
import com.hamp.vid.playback.HampVidPlaybackHost
import com.hamp.vid.playback.HampVidPlaybackService
import com.hamp.vid.ui.hampVidViewModelFactory
import com.hamp.vid.ui.home.HomeScreen
import com.hamp.vid.ui.home.HomeViewModel
import com.hamp.vid.ui.library.LibraryScreen
import com.hamp.vid.ui.library.LibraryViewModel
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
import com.hamp.vid.ui.player.MiniPlayerBar
import com.hamp.vid.ui.player.PlayerScreen
import com.hamp.vid.ui.player.PlayerViewModel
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
    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
            HampVidTheme(themeMode = themeMode, darkTheme = darkTheme) {
                HampVidAppShell(widthSizeClass = windowSizeClass.widthSizeClass)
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
private fun HampVidAppShell(widthSizeClass: WindowWidthSizeClass) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val app = remember(context) { context.applicationContext as HampVidApplication }
    val lifecycleOwner = LocalLifecycleOwner.current
    val powerManager = remember(context) { context.applicationContext.getSystemService(PowerManager::class.java) }
    val playbackHolder: ActivePlaybackHolder = viewModel()
    val activePlayerVm by playbackHolder.activeViewModel.collectAsStateWithLifecycle()
    val playbackRuntime by HampVidPlaybackHost.runtimeState.collectAsStateWithLifecycle()
    val backgroundEnabled by app.playbackPreferences.backgroundPlayback.collectAsStateWithLifecycle()
    val firebaseAvailable = remember(context) { FirebaseApp.getApps(context.applicationContext).isNotEmpty() }
    val firebaseAuth = remember(firebaseAvailable) { if (firebaseAvailable) Firebase.auth else null }
    val currentUser = if (firebaseAuth != null) {
        val stateUser by firebaseAuth.authStateFlow()
            .collectAsStateWithLifecycle(initialValue = firebaseAuth.currentUser)
        stateUser
    } else {
        null
    }
    var cloudSyncError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(activity) {
        if (activity != null) {
            val wasSignedIn = app.googleAuthManager.state.value.isSignedIn
            val signedIn = app.googleAuthManager.attemptAutoSignIn(activity)
            if (signedIn && app.googleAuthManager.currentAccessToken() == null) {
                if (app.googleAuthManager.ensureSilentSessionOnStartup(force = !wasSignedIn)) {
                    app.youTubeSyncRepository.syncAll(silentErrors = true)
                }
            }
        }
    }

    val activeUid = currentUser?.uid
    if (activeUid != null) {
        key(activeUid) {
            CloudSyncCoordinator(
                currentUserId = activeUid,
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
                    playbackPreferences = app.playbackPreferences
                )
            }
            HampVidPlaybackHost.bindViewModel(context, created)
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

    fun closeMiniPlayer() {
        val existing = playbackHolder.activeViewModel.value
        if (existing != null) {
            val dur = HampVidPlaybackHost.runtimeState.value.durationMs
            val pos = HampVidPlaybackHost.snapshotCurrentPosition()
            if (dur > 0L) {
                existing.flushProgress(pos, dur)
            }
        }
        HampVidPlaybackHost.releaseAll()
        runCatching {
            context.stopService(Intent(context, HampVidPlaybackService::class.java))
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

    // Coordinate Activity lifecycle globally so background playback & screen-off work whether expanded or minimized.
    DisposableEffect(lifecycleOwner, activePlayerVm, backgroundEnabled) {
        val vm = activePlayerVm ?: return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    HampVidPlaybackHost.isUiInForeground = true
                    HampVidPlaybackHost.keepAliveInBackground = false
                    HampVidPlaybackHost.bindViewModel(context, vm)
                }
                Lifecycle.Event.ON_RESUME -> {
                    HampVidPlaybackHost.isUiInForeground = true
                    HampVidPlaybackHost.pipDismissedPendingStop = false
                    if (HampVidPlaybackHost.pausedByLifecycle) {
                        HampVidPlaybackHost.pausedByLifecycle = false
                        HampVidPlaybackHost.exoPlayer?.let { player ->
                            if (!player.playWhenReady && HampVidPlaybackHost.shouldAutoPlay) {
                                player.play()
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    if (activity?.isChangingConfigurations == true) return@LifecycleEventObserver
                    HampVidPlaybackHost.isUiInForeground = false
                    val player = HampVidPlaybackHost.exoPlayer
                    val inPipOrTransition = (activity?.isInPictureInPictureMode == true) ||
                        HampVidPlaybackHost.isInPipMode ||
                        (HampVidPlaybackHost.isPlayerScreenVisible && HampVidPlaybackHost.canAutoEnterPip)
                    val keepAudio = backgroundEnabled && player != null && (player.isPlaying || player.playWhenReady)
                    if (player != null) {
                        val wasAutoPlay = HampVidPlaybackHost.shouldAutoPlay || player.playWhenReady
                        val snapPos = HampVidPlaybackHost.snapshotCurrentPosition()
                        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                            ?: HampVidPlaybackHost.runtimeState.value.durationMs
                        if (dur > 0L && !player.isCurrentMediaItemLive) {
                            vm.flushProgress(snapPos, dur)
                        }
                        vm.savePlaybackSnapshot(positionMs = snapPos, autoPlay = wasAutoPlay)
                        if (!inPipOrTransition && !keepAudio) {
                            if (wasAutoPlay && player.playWhenReady) {
                                HampVidPlaybackHost.pausedByLifecycle = true
                            }
                            if (player.isPlaying || player.playWhenReady) {
                                player.pause()
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    if (activity?.isChangingConfigurations == true) return@LifecycleEventObserver
                    HampVidPlaybackHost.isUiInForeground = false
                    val player = HampVidPlaybackHost.exoPlayer
                    val isInteractive = powerManager?.isInteractive != false
                    val dismissedFromPip = HampVidPlaybackHost.pipDismissedPendingStop && isInteractive
                    val activePlayback = player != null && (player.isPlaying || player.playWhenReady)
                    val stayAlive = !dismissedFromPip && backgroundEnabled && activePlayback
                    if (stayAlive) {
                        HampVidPlaybackHost.keepAliveInBackground = true
                    } else {
                        HampVidPlaybackHost.pipDismissedPendingStop = false
                        HampVidPlaybackHost.pauseAndSuspendForStop(forceAutoPlayOff = dismissedFromPip)
                        if (dismissedFromPip || isInteractive || !backgroundEnabled) {
                            runCatching {
                                context.stopService(Intent(context, HampVidPlaybackService::class.java))
                            }
                        }
                    }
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
    val showMiniPlayer = activePlayerVm != null && !isOnPlayerRoute

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            val showBottomNav = isTopLevel && !useNavigationRail
            if (showMiniPlayer || showBottomNav) {
                Column(
                    modifier = if (!showBottomNav) Modifier.navigationBarsPadding() else Modifier
                ) {
                    AnimatedVisibility(
                        visible = showMiniPlayer,
                        enter = expandVertically(),
                        exit = shrinkVertically()
                    ) {
                        val vm = activePlayerVm
                        if (vm != null) {
                            val miniState by vm.uiState.collectAsStateWithLifecycle()
                            MiniPlayerBar(
                                title = miniState.title,
                                channel = miniState.channel,
                                thumbnailUrl = miniState.thumbnail,
                                isPlaying = playbackRuntime.isPlaying,
                                audioOnlyMode = miniState.audioOnlyMode,
                                positionMs = playbackRuntime.positionMs,
                                bufferedPositionMs = playbackRuntime.bufferedPositionMs,
                                durationMs = playbackRuntime.durationMs,
                                onExpand = {
                                    navController.navigate(
                                        PlayerRoute(
                                            videoId = miniState.videoId,
                                            title = miniState.title,
                                            channel = miniState.channel,
                                            thumbnail = miniState.thumbnail,
                                            localUri = miniState.localUri,
                                            playlistId = miniState.playlistId
                                        )
                                    ) {
                                        launchSingleTop = true
                                    }
                                },
                                onTogglePlayPause = {
                                    val player = HampVidPlaybackHost.exoPlayer
                                        ?: HampVidPlaybackHost.bindViewModel(context, vm)
                                    if (player.isPlaying) {
                                        HampVidPlaybackHost.shouldAutoPlay = false
                                        player.pause()
                                    } else {
                                        if (player.playbackState == Player.STATE_ENDED) {
                                            player.seekTo(0L)
                                        }
                                        HampVidPlaybackHost.shouldAutoPlay = true
                                        player.play()
                                    }
                                },
                                onClose = { closeMiniPlayer() },
                                modifier = if (showBottomNav) {
                                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                } else {
                                    Modifier
                                },
                                shape = if (showBottomNav) RoundedCornerShape(14.dp) else RoundedCornerShape(0.dp)
                            )
                        }
                    }
                    if (showBottomNav) {
                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                            border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
                            tonalElevation = 2.dp,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NavigationBar(
                                containerColor = Color.Transparent,
                                tonalElevation = 0.dp
                            ) {
                                topLevelTabs.forEach { tab ->
                                    val selected = when (tab.route) {
                                        is HomeRoute -> currentDest?.hasRoute<HomeRoute>() == true
                                        is LibraryRoute -> currentDest?.hasRoute<LibraryRoute>() == true
                                        is ProfileRoute -> currentDest?.hasRoute<ProfileRoute>() == true
                                        else -> false
                                    }
                                    val label = stringResource(tab.labelResId)
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { navigateTopLevel(tab.route) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                                contentDescription = label
                                            )
                                        },
                                        alwaysShowLabel = false,
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.primary,
                                            unselectedIconColor = HampVidSemantic.colors.foregroundMuted,
                                            indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                        ),
                                        modifier = Modifier.testTag(tab.testTag)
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
                    containerColor = MaterialTheme.colorScheme.background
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
                            alwaysShowLabel = false,
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = HampVidSemantic.colors.foregroundMuted,
                                indicatorColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                            ),
                            modifier = Modifier.testTag("${tab.testTag}_rail")
                        )
                    }
                }
            }

            val showOfflineBanner = (networkProfile.isOffline || networkProfile.isCaptivePortal) &&
                currentDest?.hasRoute<PlayerRoute>() != true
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
                                    onClick = { openLibraryTab("downloads") },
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
                                    subscriptionBadgeTracker = appInstance.subscriptionBadgeTracker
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
                                openPlayerSession(
                                    videoId = video.id,
                                    title = video.title,
                                    channel = video.channel,
                                    thumbnail = video.thumbnail
                                )
                            },
                            onOpenSearch = {
                                navController.navigate(SearchRoute) {
                                    launchSingleTop = true
                                }
                            },
                            reselectToken = homeReselectToken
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
                                openPlayerSession(
                                    videoId = video.id,
                                    title = video.title,
                                    channel = video.channel,
                                    thumbnail = video.thumbnail
                                )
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
                                    initialTab = pendingLibraryTabKey ?: args.initialTab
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
                            onOpenLibraryTab = { tabKey -> openLibraryTab(tabKey) }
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
                                onBack = { navController.popBackStack() }
                            )
                        }
                        composable<SettingsSubscriptionsRoute> { entry ->
                            SettingsSubscriptionsScreen(
                                viewModel = sharedSettingsViewModel(entry),
                                onBack = { navController.popBackStack() }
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

                    composable<PlayerRoute> { entry ->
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
                                manageLifecycleInternally = false
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun CloudSyncCoordinator(
    currentUserId: String,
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
    LaunchedEffect(errorMsg) {
        onSyncError(errorMsg)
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
