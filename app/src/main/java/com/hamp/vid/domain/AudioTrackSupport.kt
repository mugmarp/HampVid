package com.hamp.vid.domain

import java.util.Locale

enum class AudioTrackKind(val label: String) {
    ORIGINAL("Original"),
    DUBBED("Dubbed"),
    DESCRIPTIVE("Descriptive"),
    STANDARD("Audio")
}

data class AudioTrackOption(
    val id: String,
    val label: String,
    val subtitle: String,
    val languageCode: String?,
    val kind: AudioTrackKind,
    val isOriginal: Boolean,
    val isDefault: Boolean,
    val isDeviceLanguage: Boolean,
    val formatId: String? = null
)

object AudioTrackSupport {
    /**
     * Extracts a clean BCP-47 language tag (e.g. "en", "es-MX") from a YouTube audioTrack.id
     * such as "en-US.4", "es.3", or "hi-IN.original".
     */
    fun parseLanguageCode(audioTrackId: String?, displayName: String? = null): String? {
        val rawId = audioTrackId?.trim().orEmpty()
        if (rawId.isNotEmpty()) {
            val prefix = rawId.substringBefore('.').trim().replace('_', '-')
            if (Regex("^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,4})?$").matches(prefix)) {
                return normalizeLangTag(prefix)
            }
        }
        val cleanDisplay = displayName?.trim().orEmpty()
        if (cleanDisplay.isNotEmpty()) {
            val token = cleanDisplay.substringBefore('(').trim()
            if (Regex("^[a-zA-Z]{2,3}(-[a-zA-Z0-9]{2,4})?$").matches(token)) {
                return normalizeLangTag(token)
            }
        }
        return null
    }

    fun normalizeLangTag(tag: String): String {
        val parts = tag.trim().replace('_', '-').split('-').filter { it.isNotBlank() }
        if (parts.isEmpty()) return tag.trim().lowercase(Locale.US)
        val lang = parts[0].lowercase(Locale.US)
        val region = parts.getOrNull(1)?.uppercase(Locale.US)
        return if (region != null && region.length == 2) "$lang-$region" else lang
    }

    fun baseLanguage(tag: String?): String? =
        tag?.trim()?.replace('_', '-')?.substringBefore('-')?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }

    fun matchesDeviceLanguage(trackLanguage: String?, deviceLanguageTag: String): Boolean {
        val trackBase = baseLanguage(trackLanguage) ?: return false
        val deviceBase = baseLanguage(deviceLanguageTag) ?: return false
        return trackBase == deviceBase
    }

    fun isDescriptiveTrack(audioTrackId: String?, displayName: String?): Boolean {
        val idLower = audioTrackId.orEmpty().lowercase(Locale.US)
        val nameLower = displayName.orEmpty().lowercase(Locale.US)
        return idLower.contains("descriptive") ||
            idLower.contains("description") ||
            idLower.contains(".ad") ||
            nameLower.contains("descriptive") ||
            nameLower.contains("description")
    }

    fun classifyKind(
        isOriginal: Boolean,
        isDescriptive: Boolean,
        hasExplicitTrackMeta: Boolean
    ): AudioTrackKind = when {
        isDescriptive -> AudioTrackKind.DESCRIPTIVE
        isOriginal -> AudioTrackKind.ORIGINAL
        hasExplicitTrackMeta -> AudioTrackKind.DUBBED
        else -> AudioTrackKind.STANDARD
    }

    fun friendlyLanguageName(languageCode: String?, rawDisplayName: String?): String {
        val cleanedRaw = rawDisplayName
            ?.replace(Regex("\\s*\\((original|dubbed|auto[- ]dubbed|descriptive)\\)", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("\\b(original|auto[- ]dubbed|dubbed|descriptive)\\b", RegexOption.IGNORE_CASE), "")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.trim('-', '·', '•')
            ?.takeIf { it.isNotBlank() }

        val code = languageCode ?: parseLanguageCode(null, rawDisplayName)
        if (!code.isNullOrBlank()) {
            val locale = Locale.forLanguageTag(code)
            val display = locale.getDisplayLanguage(Locale.getDefault()).trim()
            if (display.isNotBlank() && !display.equals(code, ignoreCase = true)) {
                return display.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
            }
        }
        return cleanedRaw ?: "Audio"
    }

    fun trackKey(source: PlaybackSource): String {
        val id = source.audioTrackId?.trim()?.lowercase(Locale.US)
        if (!id.isNullOrEmpty()) return id
        val lang = baseLanguage(source.audioLanguage)
        if (lang != null) {
            val kindSuffix = when {
                source.isDescriptiveAudio -> "desc"
                source.isOriginalAudio -> "orig"
                else -> "dub"
            }
            return "$lang:$kindSuffix"
        }
        return when {
            source.isDescriptiveAudio -> "default:desc"
            source.isOriginalAudio -> "default:orig"
            else -> "default:dub"
        }
    }

    fun buildOption(
        source: PlaybackSource,
        deviceLanguageTag: String = Locale.getDefault().toLanguageTag()
    ): AudioTrackOption {
        val hasExplicitMeta = !source.audioTrackId.isNullOrBlank() ||
            !source.audioTrackDisplayName.isNullOrBlank() ||
            !source.audioLanguage.isNullOrBlank()
        val lang = source.audioLanguage ?: parseLanguageCode(source.audioTrackId, source.audioTrackDisplayName)
        val descriptive = source.isDescriptiveAudio || isDescriptiveTrack(source.audioTrackId, source.audioTrackDisplayName)
        val original = source.isOriginalAudio && !descriptive
        val kind = classifyKind(isOriginal = original, isDescriptive = descriptive, hasExplicitTrackMeta = hasExplicitMeta)
        val langName = friendlyLanguageName(lang, source.audioTrackDisplayName)
        val isDeviceLang = matchesDeviceLanguage(lang, deviceLanguageTag)
        val label = when {
            !hasExplicitMeta && langName == "Audio" -> if (original) "Original audio" else "Audio"
            kind == AudioTrackKind.ORIGINAL -> "$langName (Original)"
            kind == AudioTrackKind.DUBBED -> "$langName (Dubbed)"
            kind == AudioTrackKind.DESCRIPTIVE -> "$langName (Descriptive)"
            else -> langName
        }
        val subtitleParts = buildList {
            when (kind) {
                AudioTrackKind.ORIGINAL -> add("Original track")
                AudioTrackKind.DUBBED -> add("Dubbed audio")
                AudioTrackKind.DESCRIPTIVE -> add("Audio description")
                AudioTrackKind.STANDARD -> add("Standard track")
            }
            if (isDeviceLang) add("Device language")
            source.bitrate?.takeIf { it > 0L }?.let { add("${it / 1000L} kbps") }
        }
        return AudioTrackOption(
            id = trackKey(source),
            label = label,
            subtitle = subtitleParts.joinToString(" · "),
            languageCode = lang,
            kind = kind,
            isOriginal = original,
            isDefault = source.audioIsDefault,
            isDeviceLanguage = isDeviceLang,
            formatId = source.formatId
        )
    }

    /**
     * Sorts audio tracks with:
     * 1. Original track first
     * 2. Device language next
     * 3. Default / Dubbed before Descriptive
     * 4. Alphabetical by friendly label
     */
    fun sortAudioTracks(tracks: List<AudioTrackOption>): List<AudioTrackOption> =
        tracks.sortedWith(
            compareByDescending<AudioTrackOption> { it.isOriginal }
                .thenByDescending { it.isDeviceLanguage }
                .thenBy { if (it.kind == AudioTrackKind.DESCRIPTIVE) 1 else 0 }
                .thenByDescending { it.isDefault }
                .thenBy { it.label.lowercase(Locale.getDefault()) }
        )

    fun extractAudioTrackOptions(
        sources: List<PlaybackSource>,
        deviceLanguageTag: String = Locale.getDefault().toLanguageTag()
    ): List<AudioTrackOption> {
        val audioSources = sources.filter { it.contentType == ContentType.AUDIO }
        if (audioSources.isEmpty()) return emptyList()

        val bestByTrack = linkedMapOf<String, PlaybackSource>()
        for (src in audioSources) {
            val key = trackKey(src)
            val existing = bestByTrack[key]
            if (existing == null || (src.bitrate ?: 0L) > (existing.bitrate ?: 0L)) {
                bestByTrack[key] = src
            }
        }
        return sortAudioTracks(bestByTrack.values.map { buildOption(it, deviceLanguageTag) })
    }
}
