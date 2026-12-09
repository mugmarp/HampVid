package com.hamp.vid

import android.app.Application
import com.hamp.vid.data.YouTubeRepository
import com.hamp.vid.data.db.HampVidDatabase
import com.hamp.vid.data.db.LibraryRepository
import com.hamp.vid.data.download.DownloadRepository

class HampVidApplication : Application() {
    val youTubeRepository: YouTubeRepository by lazy { YouTubeRepository() }
    val database: HampVidDatabase by lazy { HampVidDatabase.getInstance(this) }
    val libraryRepository: LibraryRepository by lazy { LibraryRepository(database.hampVidDao()) }
    val downloadRepository: DownloadRepository by lazy {
        DownloadRepository(this, youTubeRepository)
    }
}
