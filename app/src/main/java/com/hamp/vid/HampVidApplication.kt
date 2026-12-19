package com.hamp.vid

import android.app.Application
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
import com.hamp.vid.data.innertube.InnerTubeClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class HampVidApplication : Application() {
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        CipherDecipherer.initDiskCache(cacheDir)
        applicationScope.launch {
            googleAuthManager.hydratePersistedState()
            if (googleAuthManager.ensureSilentSessionOnStartup()) {
                youTubeSyncRepository.syncAll(silentErrors = true)
            }
        }
        applicationScope.launch {
            MediaPlaybackCache.getCache(this@HampVidApplication)
            runCatching { innerTubeClient.ensureBootstrap(includePlayerId = true) }
        }
    }

    private val innerTubeClient: InnerTubeClient by lazy { InnerTubeClient() }

    val youTubeRepository: YouTubeRepository by lazy {
        YouTubeRepository(
            innerTube = innerTubeClient,
            poTokenProvider = AndroidBotGuardPoTokenProvider(this, innerTubeClient.httpClient)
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
    val networkMonitor: com.hamp.vid.domain.NetworkMonitor by lazy {
        com.hamp.vid.domain.NetworkMonitor(this, applicationScope)
    }
}
