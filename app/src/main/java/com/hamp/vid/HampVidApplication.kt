package com.hamp.vid

import android.app.Application
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.download.DownloadRepository
import com.hamp.vid.data.innertube.AndroidBotGuardPoTokenProvider
import com.hamp.vid.data.innertube.InnerTubeClient

class HampVidApplication : Application() {
    val youTubeRepository: YouTubeRepository by lazy {
        val innerTube = InnerTubeClient()
        YouTubeRepository(
            innerTube = innerTube,
            poTokenProvider = AndroidBotGuardPoTokenProvider(this, innerTube.httpClient)
        )
    }
    val database: HampVidDatabase by lazy { HampVidDatabase.getInstance(this) }
    val libraryRepository: LibraryRepository by lazy { LibraryRepository(database.hampVidDao()) }
    val downloadRepository: DownloadRepository by lazy {
        DownloadRepository(this, youTubeRepository)
    }
}
