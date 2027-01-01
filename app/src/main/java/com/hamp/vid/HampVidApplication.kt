package com.hamp.vid

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.intercept.Interceptor
import coil.request.CachePolicy
import coil.request.ImageResult
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.account.GoogleAuthManager
import com.hamp.vid.data.account.YouTubeAccountApi
import com.hamp.vid.data.account.YouTubeSyncRepository
import com.hamp.vid.data.cache.MediaPlaybackCache
import com.hamp.vid.data.cloud.FirestoreLibraryRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.innertube.AndroidBotGuardPoTokenProvider
import com.hamp.vid.data.innertube.CipherDecipherer
import com.hamp.vid.data.innertube.ClientSelectionCache
import com.hamp.vid.data.innertube.HybridPoTokenProvider
import com.hamp.vid.data.innertube.InnerTubeClient
import com.hamp.vid.data.innertube.IntegrityTokenReplayProvider
import com.hamp.vid.data.innertube.PlayerExtractor
import com.hamp.vid.data.innertube.ResiliencePreferences
import com.hamp.vid.data.innertube.TokenMintBreaker
import com.hamp.vid.data.innertube.WebViewBotGuardPoTokenProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class HampVidApplication : Application(), ImageLoaderFactory {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .components {
                add(object : Interceptor {
                    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                        val saveData = playbackPreferences.dataSaverMode.value &&
                            networkMonitor.profile.value.isMetered
                        val request = if (saveData) {
                            chain.request.newBuilder()
                                .networkCachePolicy(CachePolicy.DISABLED)
                                .build()
                        } else {
                            chain.request
                        }
                        return chain.proceed(request)
                    }
                })
            }
            .crossfade(true)
            .build()

    override fun onCreate() {
        super.onCreate()
        com.hamp.vid.domain.MediaSelection.setRiskyVideoDecoderProvider(
            com.hamp.vid.data.device.AndroidVideoDecoderProbe::isRiskyVideoDecoder
        )
        CipherDecipherer.initDiskCache(cacheDir)
        PlayerExtractor.setClientSelectionCache(
            ClientSelectionCache(
                initial = resiliencePreferences.loadClientCache(),
                onPersist = resiliencePreferences::saveClientCache
            )
        )
        applicationScope.launch {
            try {
                googleAuthManager.hydratePersistedState()
                if (googleAuthManager.ensureSilentSessionOnStartup()) {
                    youTubeSyncRepository.syncAll(silentErrors = true)
                }
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Keep app startup resilient when auth/network stack is unavailable
            }
        }
        applicationScope.launch {
            MediaPlaybackCache.getCache(this@HampVidApplication)
            runCatching { innerTubeClient.ensureBootstrap(includePlayerId = true) }
        }
    }

    private val innerTubeClient: InnerTubeClient by lazy { InnerTubeClient() }
    private val resiliencePreferences by lazy { ResiliencePreferences(this) }
    private val tokenMintBreaker by lazy {
        TokenMintBreaker(
            initial = resiliencePreferences.loadTokenBreaker(),
            onPersist = resiliencePreferences::saveTokenBreaker
        )
    }

    val youTubeRepository: YouTubeRepository by lazy {
        YouTubeRepository(
            innerTube = innerTubeClient,
            poTokenProvider = HybridPoTokenProvider(
                primary = WebViewBotGuardPoTokenProvider(this, innerTubeClient.httpClient),
                fallback = AndroidBotGuardPoTokenProvider(this, innerTubeClient.httpClient),
                third = IntegrityTokenReplayProvider(this, innerTubeClient.httpClient),
                breaker = tokenMintBreaker
            )
        )
    }
    val database: HampVidDatabase by lazy { HampVidDatabase.getInstance(this) }
    val firestoreLibraryRepository: FirestoreLibraryRepository by lazy {
        FirestoreLibraryRepository(this)
    }
    val youTubeAccountApi: YouTubeAccountApi by lazy {
        YouTubeAccountApi(innerTubeClient.httpClient)
    }
    val googleAuthManager: GoogleAuthManager by lazy {
        GoogleAuthManager(this, youTubeAccountApi)
    }
    val libraryRepository: LibraryRepository by lazy {
        LibraryRepository(
            dao = database.hampVidDao(),
            cloudSync = firestoreLibraryRepository,
            isCloudSyncActive = {
                val uid = googleAuthManager.currentFirebaseUid()
                googleAuthManager.cloudSessionActive.value &&
                    !uid.isNullOrBlank() &&
                    googleAuthManager.isCloudMergeGateOpenFor(uid)
            },
            activeCloudUid = { googleAuthManager.currentFirebaseUid() },
            isOffline = { networkMonitor.isOffline.value },
            backgroundScope = applicationScope,
            canQueueOfflineCloudHistory = {
                googleAuthManager.cloudSessionActive.value &&
                    !googleAuthManager.currentFirebaseUid().isNullOrBlank()
            }
        )
    }
    val downloadRepository: DownloadRepository by lazy {
        DownloadRepository(this, youTubeRepository)
    }
    val youTubeSyncRepository: YouTubeSyncRepository by lazy {
        YouTubeSyncRepository(
            authManager = googleAuthManager,
            api = youTubeAccountApi,
            libraryRepository = libraryRepository,
            cloudSync = firestoreLibraryRepository
        )
    }
    val playbackPreferences: com.hamp.vid.data.PlaybackPreferences by lazy {
        com.hamp.vid.data.SharedPrefsPlaybackPreferences.create(this)
    }
    val subscriptionBadgeTracker: com.hamp.vid.data.SubscriptionBadgeTracker by lazy {
        com.hamp.vid.data.SharedPrefsSubscriptionBadgeTracker.create(this)
    }
    val networkMonitor: com.hamp.vid.data.network.NetworkMonitor by lazy {
        com.hamp.vid.data.network.NetworkMonitor(this, applicationScope)
    }
    val shortsMetadataStore: com.hamp.vid.data.ShortsMetadataStore by lazy {
        com.hamp.vid.data.SharedPrefsShortsMetadataStore.create(this)
    }
    val globalQueueManager: com.hamp.vid.playback.GlobalQueueManager by lazy {
        com.hamp.vid.playback.GlobalQueueManager()
    }
}
