package com.hamp.vid.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object ExploreRoute

@Serializable
data class LibraryRoute(
    val initialTab: String? = null,
    val tabRequestId: Long = 0L
)

@Serializable
data object ProfileRoute

@Serializable
data object SettingsRoute

@Serializable
data class PlayerRoute(
    val videoId: String,
    val title: String? = null,
    val channel: String? = null,
    val thumbnail: String? = null,
    val localUri: String? = null,
    val playlistId: String? = null,
    val startIndex: Int = 0,
    val queueOfflineDownloads: Boolean = false
)
