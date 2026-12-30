package com.hamp.vid.domain

enum class ChannelTab(val label: String, val browseParams: String) {
    VIDEOS("Videos", "EgZ2aWRlb3PyBgQKAjoA"),
    SHORTS("Shorts", "EgZzaG9ydHPyBgUKA5oBAA==")
}

data class ChannelProfile(
    val channelId: String,
    val title: String,
    val avatarUrl: String = "",
    val bannerUrl: String = "",
    val subscriberText: String = "",
    val description: String = ""
)

data class ChannelFeedResult(
    val profile: ChannelProfile,
    val videos: List<LiveVideo>,
    val shorts: List<LiveVideo>
)
