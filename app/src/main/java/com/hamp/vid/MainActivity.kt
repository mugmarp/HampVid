package com.hamp.vid

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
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
import com.hamp.vid.ui.navigation.SettingsGraph
import com.hamp.vid.ui.navigation.SettingsPlaybackRoute
import com.hamp.vid.ui.navigation.SettingsRoute
import com.hamp.vid.ui.navigation.SettingsStorageRoute
import com.hamp.vid.ui.navigation.SettingsSubscriptionsRoute
import com.hamp.vid.ui.player.PlayerScreen
import com.hamp.vid.ui.player.PlayerViewModel
import com.hamp.vid.ui.profile.ProfileScreen
import com.hamp.vid.ui.profile.ProfileSettingsViewModel
import com.hamp.vid.ui.search.SearchScreen
import com.hamp.vid.ui.search.SearchViewModel
import com.hamp.vid.ui.settings.SettingsAboutScreen
import com.hamp.vid.ui.settings.SettingsAccountScreen
import com.hamp.vid.ui.settings.SettingsPlaybackScreen
import com.hamp.vid.ui.settings.SettingsScreen
import com.hamp.vid.ui.settings.SettingsStorageScreen
import com.hamp.vid.ui.settings.SettingsSubscriptionsScreen
import com.hamp.vid.ui.theme.HampVidColors
import com.hamp.vid.ui.theme.HampVidTheme

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(HampVidColors.Background.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(HampVidColors.Background.toArgb())
        )
        setContent {
            val windowSizeClass = calculateWindowSizeClass(this)
            HampVidTheme {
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

@Composable
private fun HampVidAppShell(widthSizeClass: WindowWidthSizeClass) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val app = remember(context) { context.applicationContext as HampVidApplication }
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
                    playbackPreferences = appInstance.playbackPreferences
                )
            }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            if (isTopLevel && !useNavigationRail) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.background,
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
                            label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = HampVidColors.ForegroundMuted,
                                unselectedTextColor = HampVidColors.ForegroundMuted,
                                indicatorColor = Color.Transparent
                            ),
                            modifier = Modifier.testTag(tab.testTag)
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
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
                            label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                            colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                unselectedIconColor = HampVidColors.ForegroundMuted,
                                unselectedTextColor = HampVidColors.ForegroundMuted,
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
                                HomeViewModel(appInstance.youTubeRepository, appInstance.libraryRepository)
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
                                navController.navigate(
                                    PlayerRoute(
                                        videoId = video.id,
                                        title = video.title,
                                        channel = video.channel,
                                        thumbnail = video.thumbnail
                                    )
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
                                SearchViewModel(appInstance.youTubeRepository, appInstance.libraryRepository)
                            }
                        )
                        SearchScreen(
                            viewModel = vm,
                            onOpenVideo = { video ->
                                navController.navigate(
                                    PlayerRoute(
                                        videoId = video.id,
                                        title = video.title,
                                        channel = video.channel,
                                        thumbnail = video.thumbnail
                                    )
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
                                navController.navigate(
                                    PlayerRoute(
                                        videoId = id,
                                        title = title,
                                        channel = channel,
                                        thumbnail = thumb,
                                        localUri = localUri,
                                        playlistId = playlistId,
                                        startIndex = startIndex,
                                        queueOfflineDownloads = queueOffline
                                    )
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
                                    playbackPreferences = appInstance.playbackPreferences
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
                        composable<SettingsAboutRoute> { entry ->
                            SettingsAboutScreen(
                                viewModel = sharedSettingsViewModel(entry),
                                onBack = { navController.popBackStack() }
                            )
                        }
                    }

                    composable<PlayerRoute> { entry ->
                        val args = entry.toRoute<PlayerRoute>()
                        val vm: PlayerViewModel = viewModel(
                            factory = hampVidViewModelFactory { appInstance ->
                                PlayerViewModel(
                                    videoId = args.videoId,
                                    initialTitle = args.title,
                                    initialChannel = args.channel,
                                    initialThumbnail = args.thumbnail,
                                    localUri = args.localUri,
                                    youTubeRepository = appInstance.youTubeRepository,
                                    libraryRepository = appInstance.libraryRepository,
                                    downloadRepository = appInstance.downloadRepository,
                                    youTubeSyncRepository = appInstance.youTubeSyncRepository,
                                    initialNetworkProfile = appInstance.networkMonitor.profile.value,
                                    initialPlaylistId = args.playlistId,
                                    initialQueueIndex = args.startIndex,
                                    queueOfflineDownloads = args.queueOfflineDownloads,
                                    playbackPreferences = appInstance.playbackPreferences
                                )
                            }
                        )
                        PlayerScreen(
                            viewModel = vm,
                            onBack = { navController.popBackStack() },
                            onOpenVideo = { rel -> vm.playRelatedVideo(rel) },
                            onPlayOnline = { vm.playCurrentOnline() },
                            onOpenPlaylists = { openLibraryTab("playlists") }
                        )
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

private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
