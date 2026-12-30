package com.hamp.vid.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object SearchRoute

@Serializable
data class LibraryRoute(
    val initialTab: String? = null,
    val tabRequestId: Long = 0L
)

@Serializable
data object ProfileRoute

@Serializable
data object SettingsGraph

@Serializable
data object SettingsRoute

@Serializable
data object SettingsAccountRoute

@Serializable
data object SettingsPlaybackRoute

@Serializable
data object SettingsStorageRoute

@Serializable
data object SettingsSubscriptionsRoute

@Serializable
data object SettingsAboutRoute

@Serializable
data object SettingsAppearanceRoute

@Serializable
data object SettingsSponsorBlockRoute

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

@Serializable
data class ShortsRoute(
    val startVideoId: String,
    val startIndex: Int = 0
)

@Serializable
data class ChannelRoute(
    val channelId: String = "",
    val channelName: String = "",
    val channelAvatar: String = ""
)

