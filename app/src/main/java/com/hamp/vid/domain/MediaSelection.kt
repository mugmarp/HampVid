package com.hamp.vid.domain

import java.net.URL

object MediaSelection {
    private val BYTE_RANGE_REGEX = Regex("""^\d+-\d+$""")
    private val MPD_REPRESENTATION_REGEX = Regex("""<Representation\b([^>]*)>""")
    private val MPD_WIDTH_REGEX = Regex("""\bwidth="(\d+)"""")
    private val MPD_HEIGHT_REGEX = Regex("""\bheight="(\d+)"""")
    private val CHAPTER_LINE_REGEX = Regex(
        """^\s*(?:\[)?(?:(\d{1,2}):)?(\d{1,2}):(\d{2})(?:\])?\s*[-–—:|•]?\s*(.+?)\s*$"""
    )
    private val SHORT_HASHTAG_REGEX = Regex("""(?i)#shorts?\b""")
    private val VIEW_UNIT_REGEX = Regex("""(?i)\b(?:views?|watching)\b""")
    private val PUBLISHED_HINT_REGEX = Regex("""(?i)\b(?:ago|streamed|premiered|live|scheduled|today|yesterday)\b""")
    private val RAW_DIGITS_REGEX = Regex("""^\d+$""")
    private val GROUPED_DIGITS_REGEX = Regex("""^\d{1,3}(?:[, ]\d{3})+$""")

    fun formatViewCount(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (VIEW_UNIT_REGEX.containsMatchIn(trimmed)) return trimmed
        if (RAW_DIGITS_REGEX.matches(trimmed) || GROUPED_DIGITS_REGEX.matches(trimmed)) {
            val digitsOnly = trimmed.replace(",", "").replace(" ", "")
            val count = digitsOnly.toLongOrNull() ?: return "$trimmed views"
            val formatted = java.text.NumberFormat.getIntegerInstance(java.util.Locale.US).format(count)
            return if (count == 1L) "$formatted view" else "$formatted views"
        }
        return "$trimmed views"
    }

    fun parseLockupStats(rawParts: List<String>): Pair<String?, String?> {
        val parts = rawParts
            .map { it.trim().trim('•', '·', ' ') }
            .filter { it.isNotBlank() }
        if (parts.isEmpty()) return null to null

        var views: String? = null
        var published: String? = null
        for (part in parts) {
            when {
                views == null && VIEW_UNIT_REGEX.containsMatchIn(part) -> views = part
                published == null && PUBLISHED_HINT_REGEX.containsMatchIn(part) -> published = part
            }
        }
        // Fallback when YouTube omits explicit units (e.g. compact live/older lockup rows)
        if (views == null && published == null) {
            views = parts.getOrNull(0)
            published = parts.getOrNull(1)
        }
        return views to published
    }

    fun formatRelativeWatched(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs <= 0L) return ""
        val diffMs = (nowMs - timestampMs).coerceAtLeast(0L)
        val mins = diffMs / 60_000L
        val hours = mins / 60L
        val days = hours / 24L
        return when {
            mins < 1L -> "Just now"
            mins < 60L -> "${mins}m ago"
            hours < 24L -> "${hours}h ago"
            days == 1L -> "Yesterday"
            days < 7L -> "${days}d ago"
            days < 30L -> "${days / 7L}w ago"
            days < 365L -> "${days / 30L}mo ago"
            else -> "${days / 365L}y ago"
        }
    }

    data class FormattedPublishedDate(
        val relative: String,
        val exact: String? = null,
        val isRecent: Boolean = false
    )

    private val COMPACT_NUMBER_UNIT_REGEX = Regex("""(?i)\d+(?:\.\d+)?\s*[KMB]\b""")
    private val RELATIVE_AGE_REGEX = Regex(
        """(?i)(?:^|\b)(\d+)\s*(s|sec|secs|second|seconds|m|min|mins|minute|minutes|h|hr|hrs|hour|hours|d|day|days|w|wk|wks|week|weeks|mo|month|months|y|yr|yrs|year|years)\s+ago\b"""
    )
    private val ISO_DATE_ONLY_REGEX = Regex("""^(\d{4})-(\d{2})-(\d{2})$""")
    private val ISO_DATETIME_REGEX = Regex("""^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})(?::(\d{2}))?(?:\.\d+)?(Z|[+-]\d{2}:?\d{2})?$""")
    private val HASHTAG_REGEX = Regex("""(?<!\S)#([A-Za-z_][A-Za-z0-9_]{1,39})""")
    private val TIMESTAMP_TOKEN_REGEX = Regex("""\b(?:(\d{1,2}):)?(\d{1,2}):(\d{2})\b""")

    private fun formatCompactNumber(count: Long): String {
        val locale = java.util.Locale.US
        return when {
            count >= 1_000_000_000L -> {
                val value = count / 1_000_000_000.0
                if (value >= 10.0 || value % 1.0 < 0.05) "${value.toLong()}B"
                else String.format(locale, "%.1fB", value)
            }
            count >= 1_000_000L -> {
                val value = count / 1_000_000.0
                if (value >= 10.0 || value % 1.0 < 0.05) "${value.toLong()}M"
                else String.format(locale, "%.1fM", value)
            }
            count >= 1_000L -> {
                val value = count / 1_000.0
                if (value >= 10.0 || value % 1.0 < 0.05) "${value.toLong()}K"
                else String.format(locale, "%.1fK", value)
            }
            else -> count.toString()
        }
    }

    fun formatCompactViewCount(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (COMPACT_NUMBER_UNIT_REGEX.containsMatchIn(trimmed)) {
            return if (VIEW_UNIT_REGEX.containsMatchIn(trimmed)) trimmed else "$trimmed views"
        }
        val numericCandidate = trimmed
            .replace(VIEW_UNIT_REGEX, "")
            .trim()
            .replace(",", "")
            .replace(" ", "")
        val count = numericCandidate.toLongOrNull()
        if (count != null && count >= 0L) {
            if (trimmed.contains("watching", ignoreCase = true)) {
                return "${formatCompactNumber(count)} watching"
            }
            return when (count) {
                0L -> "No views"
                1L -> "1 view"
                else -> "${formatCompactNumber(count)} views"
            }
        }
        return if (VIEW_UNIT_REGEX.containsMatchIn(trimmed)) trimmed else "$trimmed views"
    }

    private val STRICT_LIKE_COUNT_REGEX = Regex("""^\d+(?:[.,]\d+)?(?:\s*[KMB])?$""", RegexOption.IGNORE_CASE)

    fun formatCompactLikeCount(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() && it != "0" } ?: return null
        val withoutLabel = trimmed.replace(Regex("""(?i)\s*likes?\b"""), "").trim()
        if (withoutLabel.isBlank()) return null
        if (COMPACT_NUMBER_UNIT_REGEX.containsMatchIn(withoutLabel)) {
            return if (STRICT_LIKE_COUNT_REGEX.matches(withoutLabel.replace(" ", ""))) {
                withoutLabel.replace(" ", "").uppercase(java.util.Locale.US)
            } else {
                null
            }
        }
        val digitsOnly = withoutLabel.replace(",", "").replace(" ", "")
        val count = digitsOnly.toLongOrNull() ?: return null
        return if (count > 0L) formatCompactNumber(count) else null
    }

    fun formatPublishedDate(
        raw: String?,
        nowMs: Long = System.currentTimeMillis()
    ): FormattedPublishedDate? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val displayDateFmt = java.text.SimpleDateFormat("MMM d, yyyy", java.util.Locale.US)

        val dateTimeMatch = ISO_DATETIME_REGEX.matchEntire(trimmed)
        if (dateTimeMatch != null) {
            val cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("UTC")).apply {
                set(java.util.Calendar.YEAR, dateTimeMatch.groupValues[1].toInt())
                set(java.util.Calendar.MONTH, dateTimeMatch.groupValues[2].toInt() - 1)
                set(java.util.Calendar.DAY_OF_MONTH, dateTimeMatch.groupValues[3].toInt())
                set(java.util.Calendar.HOUR_OF_DAY, dateTimeMatch.groupValues[4].toInt())
                set(java.util.Calendar.MINUTE, dateTimeMatch.groupValues[5].toInt())
                set(java.util.Calendar.SECOND, dateTimeMatch.groupValues[6].toIntOrNull() ?: 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            val tzPart = dateTimeMatch.groupValues[7]
            if (tzPart.isNotEmpty() && tzPart != "Z") {
                val normalizedTz = if (tzPart.contains(':')) tzPart else "${tzPart.substring(0, 3)}:${tzPart.substring(3)}"
                cal.timeZone = java.util.TimeZone.getTimeZone("GMT$normalizedTz")
            }
            val parsedMs = cal.timeInMillis
            val relative = if (parsedMs > nowMs + 60_000L) {
                "Scheduled ${displayDateFmt.format(java.util.Date(parsedMs))}"
            } else {
                formatRelativeWatched(parsedMs, nowMs)
            }
            val isRecent = parsedMs in (nowMs - 48L * 3_600_000L)..(nowMs + 60_000L)
            return FormattedPublishedDate(
                relative = relative,
                exact = displayDateFmt.format(java.util.Date(parsedMs)),
                isRecent = isRecent
            )
        }

        val dateOnlyMatch = ISO_DATE_ONLY_REGEX.matchEntire(trimmed)
        if (dateOnlyMatch != null) {
            val cal = java.util.Calendar.getInstance(java.util.Locale.US).apply {
                set(java.util.Calendar.YEAR, dateOnlyMatch.groupValues[1].toInt())
                set(java.util.Calendar.MONTH, dateOnlyMatch.groupValues[2].toInt() - 1)
                set(java.util.Calendar.DAY_OF_MONTH, dateOnlyMatch.groupValues[3].toInt())
                set(java.util.Calendar.HOUR_OF_DAY, 12)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            val parsedMs = cal.timeInMillis
            val exact = displayDateFmt.format(java.util.Date(parsedMs))
            val diffDays = ((nowMs - parsedMs) / 86_400_000L)
            val relative = when {
                parsedMs > nowMs + 86_400_000L -> "Scheduled $exact"
                diffDays <= 0L -> "Today"
                diffDays == 1L -> "Yesterday"
                diffDays < 7L -> "${diffDays}d ago"
                diffDays < 30L -> "${diffDays / 7L}w ago"
                diffDays < 365L -> "${diffDays / 30L}mo ago"
                else -> "${diffDays / 365L}y ago"
            }
            val isRecent = diffDays in 0L..1L
            return FormattedPublishedDate(relative = relative, exact = exact, isRecent = isRecent)
        }

        val lower = trimmed.lowercase(java.util.Locale.US)
        val isRecentRelative = when {
            lower.contains("just now") || lower.contains("today") || lower.contains("yesterday") -> true
            else -> {
                val match = RELATIVE_AGE_REGEX.find(lower)
                if (match != null) {
                    val amount = match.groupValues[1].toLongOrNull() ?: Long.MAX_VALUE
                    val unit = match.groupValues[2]
                    when {
                        unit.startsWith("s") || unit.startsWith("min") || unit == "m" -> true
                        unit.startsWith("h") -> amount <= 48L
                        unit.startsWith("d") -> amount <= 1L
                        else -> false
                    }
                } else {
                    false
                }
            }
        }
        return FormattedPublishedDate(
            relative = compactRelativeAgeText(trimmed),
            exact = null,
            isRecent = isRecentRelative
        )
    }

    private fun compactRelativeAgeText(raw: String): String {
        val match = RELATIVE_AGE_REGEX.find(raw) ?: return raw
        val amount = match.groupValues[1]
        val unit = match.groupValues[2].lowercase(java.util.Locale.US)
        val shortUnit = when {
            unit.startsWith("s") -> "s"
            unit.startsWith("min") || unit == "m" -> "m"
            unit.startsWith("h") -> "h"
            unit.startsWith("d") -> "d"
            unit.startsWith("w") -> "w"
            unit.startsWith("mo") -> "mo"
            unit.startsWith("y") -> "y"
            else -> return raw
        }
        val compacted = "$amount$shortUnit ago"
        return raw.replaceRange(match.range, compacted).trim()
    }

    fun isRecentPublishedText(raw: String?, nowMs: Long = System.currentTimeMillis()): Boolean =
        formatPublishedDate(raw, nowMs)?.isRecent == true

    fun isLiveMetadataHint(publishedAt: String?, views: String?): Boolean {
        val pub = publishedAt.orEmpty().trim()
        val v = views.orEmpty().trim()
        return pub.equals("live", ignoreCase = true) ||
            pub.equals("live now", ignoreCase = true) ||
            v.contains("watching", ignoreCase = true)
    }

    fun extractHashtags(text: String, limit: Int = 4): List<String> {
        if (text.isBlank() || limit <= 0) return emptyList()
        return HASHTAG_REGEX.findAll(text)
            .map { "#${it.groupValues[1]}" }
            .distinctBy { it.lowercase(java.util.Locale.US) }
            .take(limit)
            .toList()
    }

    fun parseTimestampSeconds(token: String): Long? {
        val match = TIMESTAMP_TOKEN_REGEX.matchEntire(token.trim()) ?: return null
        val hours = match.groupValues[1].toLongOrNull() ?: 0L
        val mins = match.groupValues[2].toLongOrNull() ?: return null
        val secs = match.groupValues[3].toLongOrNull() ?: return null
        if (mins >= 60L && hours > 0L) return null
        if (secs >= 60L) return null
        return hours * 3600L + mins * 60L + secs
    }

    fun isShortCandidate(
        title: String,
        explicitShort: Boolean = false,
        isVerticalThumbnail: Boolean = false
    ): Boolean {
        return explicitShort || isVerticalThumbnail || SHORT_HASHTAG_REGEX.containsMatchIn(title)
    }

    fun normalizeMediaUrl(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotBlank() } ?: return null
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://") -> "https://${trimmed.removePrefix("http://")}"
            else -> trimmed
        }
    }

    fun pickBestThumbnailCandidate(
        candidates: List<Triple<String, Int, Int>>,
        preferVertical: Boolean = false
    ): Triple<String, Int, Int>? {
        val normalized = candidates.mapNotNull { (url, width, height) ->
            normalizeMediaUrl(url)?.let { Triple(it, width, height) }
        }
        if (normalized.isEmpty()) return null
        val withDims = normalized.filter { it.second > 0 }
        if (withDims.isNotEmpty()) {
            val pool = if (preferVertical) {
                withDims.filter { it.third > it.second }.ifEmpty { withDims }
            } else {
                withDims
            }
            val inBudget = pool.filter { maxOf(it.second, it.third) in 360..1280 }.ifEmpty { pool }
            return inBudget.maxByOrNull { cand ->
                val w = cand.second.toLong()
                val h = if (cand.third > 0) cand.third.toLong() else (w * 9L / 16L)
                w * h
            }
        }
        return normalized.last()
    }

    fun pickBestThumbnailUrl(candidates: List<Pair<String, Int>>): String? {
        return pickBestThumbnailCandidate(candidates.map { Triple(it.first, it.second, 0) })?.first
    }

    fun parseStoryboardSpec(spec: String?, durationMs: Long = 0L): StoryboardSpec? {
        val raw = spec?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val parts = raw.split('|')
        if (parts.size < 2) return null
        val urlTemplate = parts[0].trim()
        if (!urlTemplate.startsWith("https://")) return null
        val levels = parts.drop(1).mapIndexedNotNull { idx, entry ->
            val fields = entry.split('#')
            if (fields.size < 7) return@mapIndexedNotNull null
            val width = fields[0].toIntOrNull()?.takeIf { it > 0 } ?: return@mapIndexedNotNull null
            val height = fields[1].toIntOrNull()?.takeIf { it > 0 } ?: return@mapIndexedNotNull null
            val count = fields[2].toIntOrNull()?.takeIf { it > 0 } ?: return@mapIndexedNotNull null
            val cols = fields[3].toIntOrNull()?.takeIf { it > 0 } ?: return@mapIndexedNotNull null
            val rows = fields[4].toIntOrNull()?.takeIf { it > 0 } ?: return@mapIndexedNotNull null
            val rawInterval = fields[5].toLongOrNull() ?: 0L
            val isDerived = rawInterval <= 0L
            val intervalMs = when {
                rawInterval > 0L -> rawInterval
                durationMs > 0L && count > 0 -> (durationMs / count).coerceAtLeast(1_000L)
                else -> return@mapIndexedNotNull null
            }
            val sheetName = fields[6].trim()
            val sigh = fields.getOrNull(7)?.trim().orEmpty()
            StoryboardLevel(
                levelIndex = idx,
                urlTemplate = urlTemplate,
                width = width,
                height = height,
                count = count,
                cols = cols,
                rows = rows,
                intervalMs = intervalMs,
                sheetNameTemplate = sheetName,
                sigh = sigh,
                totalDurationMs = durationMs,
                isDerivedInterval = isDerived
            )
        }
        return if (levels.isNotEmpty()) StoryboardSpec(levels) else null
    }

    fun parseChaptersFromDescription(description: String?, durationMs: Long = 0L): List<VideoChapter> {
        if (description.isNullOrBlank()) return emptyList()
        val parsed = mutableListOf<VideoChapter>()
        var lastStartMs = -1L
        for (line in description.lineSequence()) {
            val match = CHAPTER_LINE_REGEX.matchEntire(line) ?: continue
            val hours = match.groupValues[1].toLongOrNull() ?: 0L
            val mins = match.groupValues[2].toLongOrNull() ?: continue
            val secs = match.groupValues[3].toLongOrNull() ?: continue
            if (secs >= 60L || (hours > 0L && mins >= 60L)) continue
            val title = match.groupValues[4].trim().trimStart('-', '–', '—', ':', '|', ' ')
            if (title.isBlank()) continue
            val startMs = ((hours * 3600L) + (mins * 60L) + secs) * 1000L
            if (durationMs > 0L && startMs >= durationMs) continue
            if (startMs < lastStartMs) continue
            if (startMs == lastStartMs && parsed.isNotEmpty()) continue
            lastStartMs = startMs
            parsed.add(VideoChapter(title = title, startMs = startMs))
        }
        return if (parsed.size >= 2) parsed else emptyList()
    }

    fun chapterAt(chapters: List<VideoChapter>, positionMs: Long): VideoChapter? {
        if (chapters.isEmpty()) return null
        val target = positionMs.coerceAtLeast(0L)
        return chapters.lastOrNull { it.startMs <= target } ?: chapters.firstOrNull()
    }

    fun isFreshRemoteSource(source: PlaybackSource, now: Long = System.currentTimeMillis()): Boolean {
        return try {
            val url = URL(source.uri)
            url.protocol == "https" && (source.expiresAt == null || source.expiresAt > now + 5000L)
        } catch (_: Exception) {
            false
        }
    }

    fun effectiveResolutionTier(width: Int?, height: Int?): Int? {
        val h = height?.takeIf { it > 0 } ?: return null
        val w = width?.takeIf { it > 0 } ?: return h
        return minOf(w, h)
    }

    private fun isMp4Container(source: PlaybackSource): Boolean {
        val mime = source.mimeType?.substringBefore(';')?.trim()?.lowercase()
        return source.container == MediaContainer.MP4 ||
            (source.container == null && (mime == "video/mp4" || mime == "audio/mp4"))
    }

    @Volatile
    private var riskyVideoDecoderProvider: () -> Boolean = { false }

    fun setRiskyVideoDecoderProvider(provider: () -> Boolean) {
        riskyVideoDecoderProvider = provider
    }

    private val ARC_WORD_REGEX = Regex("""\barc\b""")

    internal fun matchesVirtualFingerprint(
        fingerprint: String,
        virtualMarkers: List<String> = listOf(
            "fydeos", "vmware", "vbox", "virtualbox", "qemu", "ranchu", "goldfish",
            "generic", "emulator", "chromium", "sdk_gphone"
        )
    ): Boolean {
        val lower = fingerprint.lowercase()
        return virtualMarkers.any { it in lower } || ARC_WORD_REGEX.containsMatchIn(lower)
    }

    fun isRiskyVideoDecoder(): Boolean = riskyVideoDecoderProvider()

    private fun isAvcOrSafeProgressive(source: PlaybackSource): Boolean {
        return source.codecs.any { it.startsWith("avc1", ignoreCase = true) } ||
            (source.contentType == ContentType.PROGRESSIVE && source.codecs.isEmpty())
    }

    private fun codecFamily(source: PlaybackSource): String {
        val c = source.codecs.firstOrNull()?.lowercase().orEmpty()
        return when {
            c.startsWith("avc1") || c.startsWith("avc3") -> "avc1"
            c.startsWith("vp9") || c.startsWith("vp09") -> "vp9"
            c.startsWith("av01") -> "av01"
            c.startsWith("hev1") || c.startsWith("hvc1") -> "hevc"
            c.startsWith("mp4a") -> "mp4a"
            c.startsWith("opus") -> "opus"
            else -> c.ifBlank { "other" }
        }
    }

    fun formatCodecBadge(source: PlaybackSource): String {
        return when (codecFamily(source)) {
            "avc1" -> "H.264"
            "vp9" -> "VP9"
            "av01" -> "AV1"
            "hevc" -> "HEVC"
            "mp4a" -> "AAC"
            "opus" -> "Opus"
            else -> if (source.contentType == ContentType.PROGRESSIVE) "MP4" else source.container?.extension?.uppercase() ?: "Stream"
        }
    }

    fun formatBitrateLabel(bitrateBps: Long?): String? {
        val bps = bitrateBps?.takeIf { it > 0L } ?: return null
        return if (bps >= 1_000_000L) {
            String.format(java.util.Locale.US, "%.1f Mbps", bps / 1_000_000.0)
        } else {
            "${(bps / 1_000L).coerceAtLeast(1L)} kbps"
        }
    }

    private fun escapeXml(raw: String): String {
        return raw
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
    }

    private fun hasValidDashRanges(source: PlaybackSource): Boolean {
        val init = source.initRange?.trim() ?: return false
        val index = source.indexRange?.trim() ?: return false
        return BYTE_RANGE_REGEX.matches(init) && BYTE_RANGE_REGEX.matches(index)
    }

    fun buildDashAdaptiveSource(
        sources: List<PlaybackSource>,
        durationSeconds: Int = 0,
        now: Long = System.currentTimeMillis(),
        preferSafeAvc: Boolean = false,
        preferredAudioTrackKey: String? = null
    ): PlaybackSource? {
        val fresh = sources.filter { isFreshRemoteSource(it, now) }
        val adaptiveVideos = fresh.filter {
            it.contentType == ContentType.ADAPTIVE_VIDEO &&
                hasValidDashRanges(it) &&
                (it.height ?: 0) > 0 &&
                (it.bitrate ?: 0L) > 0L
        }
        val adaptiveAudios = fresh.filter {
            it.contentType == ContentType.AUDIO &&
                hasValidDashRanges(it) &&
                (it.bitrate ?: 0L) > 0L
        }
        if (adaptiveVideos.isEmpty() || adaptiveAudios.isEmpty()) return null

        val durationMs = maxOf(
            durationSeconds.toLong().coerceAtLeast(0L) * 1000L,
            adaptiveVideos.maxOfOrNull { it.approxDurationMs ?: 0L } ?: 0L,
            adaptiveAudios.maxOfOrNull { it.approxDurationMs ?: 0L } ?: 0L
        )
        if (durationMs <= 0L) return null

        // Group audio streams by distinct track (original, dubbed, descriptive) so multi-language videos remain selectable
        val preferredPool = when {
            !preferredAudioTrackKey.isNullOrBlank() ->
                adaptiveAudios.filter { AudioTrackSupport.trackKey(it) == preferredAudioTrackKey }
                    .ifEmpty { adaptiveAudios.filter { it.isOriginalAudio }.ifEmpty { adaptiveAudios } }
            else -> adaptiveAudios.filter { it.isOriginalAudio }.ifEmpty { adaptiveAudios }
        }

        // Select consistent container + single codec family so ExoPlayer AdaptiveTrackSelection can switch seamlessly
        val mp4AvcVideos = adaptiveVideos.filter {
            isMp4Container(it) && codecFamily(it) == "avc1"
        }
        val mp4AacAudios = preferredPool.filter {
            isMp4Container(it) && (codecFamily(it) == "mp4a" || it.codecs.isEmpty())
        }
        val webmVp9Videos = adaptiveVideos.filter {
            it.container == MediaContainer.WEBM && codecFamily(it) == "vp9"
        }
        val webmOpusAudios = preferredPool.filter {
            it.container == MediaContainer.WEBM && (codecFamily(it) == "opus" || it.codecs.isEmpty())
        }

        val maxAvcTier = mp4AvcVideos.maxOfOrNull {
            effectiveResolutionTier(it.width, it.height) ?: (it.height ?: 0)
        } ?: 0
        val maxVp9Tier = webmVp9Videos.maxOfOrNull {
            effectiveResolutionTier(it.width, it.height) ?: (it.height ?: 0)
        } ?: 0
        val avcDistinctTiers = mp4AvcVideos.distinctBy {
            effectiveResolutionTier(it.width, it.height) ?: it.height
        }.size
        val vp9DistinctTiers = webmVp9Videos.distinctBy {
            effectiveResolutionTier(it.width, it.height) ?: it.height
        }.size
        val preferVp9ForHigherResolution = !preferSafeAvc &&
            vp9DistinctTiers >= 2 &&
            webmOpusAudios.isNotEmpty() &&
            maxVp9Tier > maxAvcTier

        val (selectedVideosRaw, selectedAudiosRaw, videoMime, audioMime) = when {
            preferVp9ForHigherResolution ->
                listOf(webmVp9Videos, webmOpusAudios, "video/webm", "audio/webm")
            avcDistinctTiers >= 2 && mp4AacAudios.isNotEmpty() ->
                listOf(mp4AvcVideos, mp4AacAudios, "video/mp4", "audio/mp4")
            vp9DistinctTiers >= 2 && webmOpusAudios.isNotEmpty() ->
                listOf(webmVp9Videos, webmOpusAudios, "video/webm", "audio/webm")
            mp4AvcVideos.isNotEmpty() && mp4AacAudios.isNotEmpty() ->
                listOf(mp4AvcVideos, mp4AacAudios, "video/mp4", "audio/mp4")
            webmVp9Videos.isNotEmpty() && webmOpusAudios.isNotEmpty() ->
                listOf(webmVp9Videos, webmOpusAudios, "video/webm", "audio/webm")
            else -> return null
        }

        @Suppress("UNCHECKED_CAST")
        val rawVideoList = selectedVideosRaw as List<PlaybackSource>
        @Suppress("UNCHECKED_CAST")
        val rawAudioList = selectedAudiosRaw as List<PlaybackSource>
        val videoMimeType = videoMime as String
        val audioMimeType = audioMime as String

        // Keep 1 clean representation per resolution height
        val videoReps = selectDashVideoRepresentations(rawVideoList, preferSafeAvc)

        if (videoReps.size < 2) return null

        // Keep up to 2 audio bitrates (low + standard) for smooth ABR fallback on slow links
        val sortedAudios = rawAudioList.sortedBy { it.bitrate ?: 0L }
        val audioReps = buildList {
            sortedAudios.firstOrNull()?.let(::add)
            sortedAudios.lastOrNull { it.bitrate != firstOrNull()?.bitrate && (it.bitrate ?: 0L) <= 192_000L }
                ?.let(::add)
            if (isEmpty() || (size == 1 && sortedAudios.size > 1 && sortedAudios.last() !== first())) {
                sortedAudios.lastOrNull()?.takeIf { it !== firstOrNull() }?.let(::add)
            }
        }.distinctBy { it.formatId ?: it.uri }

        if (audioReps.isEmpty()) return null

        // Also gather matching-container alternate audio tracks so multi-track videos stay selectable in DASH
        val mainTrackKey = AudioTrackSupport.trackKey(audioReps.first())
        val extraAudioTracks = adaptiveAudios
            .filter { src ->
                val sameFamily = if (audioMimeType == "audio/mp4") {
                    isMp4Container(src) && (codecFamily(src) == "mp4a" || src.codecs.isEmpty())
                } else {
                    src.container == MediaContainer.WEBM && (codecFamily(src) == "opus" || src.codecs.isEmpty())
                }
                sameFamily && AudioTrackSupport.trackKey(src) != mainTrackKey
            }
            .groupBy { AudioTrackSupport.trackKey(it) }
            .values
            .mapNotNull { list -> list.maxByOrNull { it.bitrate ?: 0L } }

        val durationIso = String.format(java.util.Locale.US, "PT%.3fS", durationMs / 1000.0)
        val xml = buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?>""")
            append('\n')
            append("""<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" type="static" mediaPresentationDuration="$durationIso" minBufferTime="PT1.5S">""")
            append('\n')
            append("  <Period>\n")
            append("""    <AdaptationSet id="0" contentType="video" mimeType="$videoMimeType" subsegmentAlignment="true">""")
            append('\n')
            videoReps.forEachIndexed { idx, v ->
                val repId = escapeXml(v.formatId ?: "v$idx")
                val codecAttr = v.codecs.joinToString(",").ifBlank { if (videoMimeType == "video/mp4") "avc1.4d401f" else "vp9" }
                val wAttr = v.width?.let { """ width="$it"""" }.orEmpty()
                val hAttr = v.height?.let { """ height="$it"""" }.orEmpty()
                val fpsAttr = v.fps?.let { """ frameRate="$it"""" }.orEmpty()
                val bw = (v.bitrate ?: 500_000L).coerceAtLeast(10_000L)
                append("""      <Representation id="$repId" codecs="${escapeXml(codecAttr)}"$wAttr$hAttr$fpsAttr bandwidth="$bw">""")
                append('\n')
                append("        <BaseURL>${escapeXml(v.uri)}</BaseURL>\n")
                append("""        <SegmentBase indexRange="${v.indexRange}">""")
                append('\n')
                append("""          <Initialization range="${v.initRange}"/>""")
                append('\n')
                append("        </SegmentBase>\n")
                append("      </Representation>\n")
            }
            append("    </AdaptationSet>\n")
            val mainLangAttr = audioReps.first().audioLanguage?.let { """ lang="${escapeXml(it)}"""" }.orEmpty()
            val mainRole = when {
                audioReps.first().isDescriptiveAudio -> "description"
                audioReps.first().isOriginalAudio || !preferredAudioTrackKey.isNullOrBlank() -> "main"
                else -> "dub"
            }
            append("""    <AdaptationSet id="1" contentType="audio" mimeType="$audioMimeType"$mainLangAttr>""")
            append('\n')
            append("""      <Role schemeIdUri="urn:mpeg:dash:role:2011" value="$mainRole"/>""")
            append('\n')
            audioReps.forEachIndexed { idx, a ->
                val repId = escapeXml(a.formatId ?: "a$idx")
                val codecAttr = a.codecs.joinToString(",").ifBlank { if (audioMimeType == "audio/mp4") "mp4a.40.2" else "opus" }
                val rateAttr = a.audioSampleRate?.let { """ audioSamplingRate="$it"""" }.orEmpty()
                val bw = (a.bitrate ?: 128_000L).coerceAtLeast(16_000L)
                append("""      <Representation id="$repId" codecs="${escapeXml(codecAttr)}"$rateAttr bandwidth="$bw">""")
                append('\n')
                append("        <BaseURL>${escapeXml(a.uri)}</BaseURL>\n")
                append("""        <SegmentBase indexRange="${a.indexRange}">""")
                append('\n')
                append("""          <Initialization range="${a.initRange}"/>""")
                append('\n')
                append("        </SegmentBase>\n")
                append("      </Representation>\n")
            }
            append("    </AdaptationSet>\n")
            extraAudioTracks.forEachIndexed { extraIdx, a ->
                val setId = extraIdx + 2
                val langAttr = a.audioLanguage?.let { """ lang="${escapeXml(it)}"""" }.orEmpty()
                val roleValue = when {
                    a.isDescriptiveAudio -> "description"
                    a.isOriginalAudio -> "alternate"
                    else -> "dub"
                }
                val repId = escapeXml(a.formatId ?: "ax$extraIdx")
                val codecAttr = a.codecs.joinToString(",").ifBlank { if (audioMimeType == "audio/mp4") "mp4a.40.2" else "opus" }
                val rateAttr = a.audioSampleRate?.let { """ audioSamplingRate="$it"""" }.orEmpty()
                val bw = (a.bitrate ?: 128_000L).coerceAtLeast(16_000L)
                append("""    <AdaptationSet id="$setId" contentType="audio" mimeType="$audioMimeType"$langAttr>""")
                append('\n')
                append("""      <Role schemeIdUri="urn:mpeg:dash:role:2011" value="$roleValue"/>""")
                append('\n')
                append("""      <Representation id="$repId" codecs="${escapeXml(codecAttr)}"$rateAttr bandwidth="$bw">""")
                append('\n')
                append("        <BaseURL>${escapeXml(a.uri)}</BaseURL>\n")
                append("""        <SegmentBase indexRange="${a.indexRange}">""")
                append('\n')
                append("""          <Initialization range="${a.initRange}"/>""")
                append('\n')
                append("        </SegmentBase>\n")
                append("      </Representation>\n")
                append("    </AdaptationSet>\n")
            }
            append("  </Period>\n")
            append("</MPD>")
        }

        val minExpiry = (videoReps + audioReps).mapNotNull { it.expiresAt }.minOrNull()
        val representative = videoReps.first()
        return PlaybackSource(
            uri = representative.uri,
            contentType = ContentType.DASH,
            qualityLabel = "Auto",
            formatId = "dash_abr",
            mimeType = "application/dash+xml",
            codecs = representative.codecs,
            container = representative.container,
            expiresAt = minExpiry,
            headers = representative.headers,
            bitrate = representative.bitrate,
            width = null,
            height = null,
            isAdaptive = true,
            approxDurationMs = durationMs,
            dashManifestXml = xml,
            clientName = representative.clientName
        )
    }

    private fun pickAudioForVideo(
        video: PlaybackSource,
        audioTracks: List<PlaybackSource>,
        maxAudioBitrateBps: Long?,
        preferredAudioTrackKey: String? = null
    ): PlaybackSource? {
        if (audioTracks.isEmpty()) return null
        val originalPool = when {
            !preferredAudioTrackKey.isNullOrBlank() ->
                audioTracks.filter { AudioTrackSupport.trackKey(it) == preferredAudioTrackKey }
                    .ifEmpty { audioTracks.filter { it.isOriginalAudio }.ifEmpty { audioTracks } }
            else -> audioTracks.filter { it.isOriginalAudio }.ifEmpty { audioTracks }
        }
        val containerMatching = originalPool.filter { audio ->
            when (video.container) {
                MediaContainer.MP4 -> audio.container == MediaContainer.MP4
                MediaContainer.WEBM -> audio.container == MediaContainer.WEBM
                else -> true
            }
        }.ifEmpty { originalPool }

        // On low-res (<= 360p) or bitrate-capped links, avoid pairing oversized audio streams
        val effectiveCap = when {
            maxAudioBitrateBps != null -> maxAudioBitrateBps
            (video.height ?: 0) in 1..360 -> 135_000L
            else -> null
        }
        return if (effectiveCap != null) {
            containerMatching
                .filter { (it.bitrate ?: 0L) <= effectiveCap }
                .maxByOrNull { it.bitrate ?: 0L }
                ?: containerMatching.minByOrNull { it.bitrate ?: Long.MAX_VALUE }
        } else {
            containerMatching.maxByOrNull { it.bitrate ?: 0L }
        }
    }

    fun selectPlaybackCandidates(
        sources: List<PlaybackSource>,
        now: Long = System.currentTimeMillis(),
        preferSafeAvc: Boolean = false,
        durationSeconds: Int = 0,
        networkMaxVideoHeight: Int? = null,
        maxAudioBitrateBps: Long? = null,
        preferredAudioTrackKey: String? = null
    ): List<PlaybackSource> {
        val fresh = sources.filter { isFreshRemoteSource(it, now) }
        val dashSource = buildDashAdaptiveSource(
            sources = fresh,
            durationSeconds = durationSeconds,
            now = now,
            preferSafeAvc = preferSafeAvc,
            preferredAudioTrackKey = preferredAudioTrackKey
        )
        val hlsStreams = fresh.filter { it.contentType == ContentType.HLS }
        val progressiveStreams = fresh.filter { it.contentType == ContentType.PROGRESSIVE }
        val audioTracks = fresh.filter { it.contentType == ContentType.AUDIO }
            .sortedByDescending { it.bitrate ?: 0L }
        val adaptiveVideos = fresh.filter { it.contentType == ContentType.ADAPTIVE_VIDEO }
            .sortedWith(compareByDescending<PlaybackSource> { it.height ?: 0 }.thenByDescending { it.bitrate ?: 0L })

        val pairedAdaptive = if (audioTracks.isNotEmpty()) {
            adaptiveVideos.mapNotNull { video ->
                val matchingAudio = pickAudioForVideo(
                    video = video,
                    audioTracks = audioTracks,
                    maxAudioBitrateBps = maxAudioBitrateBps,
                    preferredAudioTrackKey = preferredAudioTrackKey
                )
                matchingAudio?.let { audio ->
                    video.copy(
                        audioUri = audio.uri,
                        audioHeaders = audio.headers
                    )
                }
            }
        } else {
            emptyList()
        }

        val maxStartHeight = networkMaxVideoHeight ?: Int.MAX_VALUE
        val playable = pairedAdaptive + progressiveStreams
        val rankedPlayable = if (preferSafeAvc) {
            val safeCap = minOf(720, maxStartHeight)
            playable.sortedWith(
                compareByDescending<PlaybackSource> {
                    val h = it.height ?: 0
                    h in 1..safeCap && isAvcOrSafeProgressive(it)
                }
                    .thenBy {
                        val h = it.height ?: Int.MAX_VALUE
                        if (h > safeCap) h else 0
                    }
                    .thenByDescending {
                        isAvcOrSafeProgressive(it) && (it.height ?: 0) in 1..720
                    }
                    .thenByDescending {
                        isAvcOrSafeProgressive(it) && (it.height ?: 0) in 721..1080
                    }
                    .thenByDescending { (it.height ?: 0) in 1..safeCap }
                    .thenByDescending { (it.height ?: 0) in 1..720 }
                    .thenByDescending { isAvcOrSafeProgressive(it) }
                    .thenByDescending { it.height ?: 0 }
                    .thenByDescending { it.contentType == ContentType.PROGRESSIVE }
                    .thenByDescending { it.bitrate ?: 0L }
            )
        } else {
            val standardCap = minOf(1080, maxStartHeight)
            playable.sortedWith(
                compareByDescending<PlaybackSource> {
                    (it.height ?: 0) in 1..standardCap
                }
                    .thenBy {
                        val h = it.height ?: Int.MAX_VALUE
                        if (h > standardCap) h else 0
                    }
                    .thenByDescending { (it.height ?: 0) in 1..1080 }
                    .thenByDescending { it.height ?: 0 }
                    .thenByDescending { src ->
                        src.codecs.any { it.startsWith("avc1", ignoreCase = true) } || src.codecs.isEmpty()
                    }
                    .thenByDescending { it.contentType == ContentType.PROGRESSIVE }
                    .thenByDescending { it.bitrate ?: 0L }
            )
        }

        val ordered = buildList {
            if (dashSource != null) {
                add(dashSource)
            }
            if (preferSafeAvc) {
                addAll(rankedPlayable)
                addAll(hlsStreams)
            } else {
                addAll(hlsStreams)
                addAll(rankedPlayable)
            }
        }
        val combined = ordered.distinctBy { "${it.contentType}:${it.uri}|${it.audioUri.orEmpty()}" }
        if (combined.isNotEmpty()) return combined
        if (audioTracks.isNotEmpty()) return audioTracks
        return adaptiveVideos.map { it.copy(qualityLabel = "${it.qualityLabel} (No Audio)") }
    }

    private fun selectDashVideoRepresentations(
        videos: List<PlaybackSource>,
        preferSafeAvc: Boolean
    ): List<PlaybackSource> {
        val bounded = if (preferSafeAvc) {
            videos.filter { (effectiveResolutionTier(it.width, it.height) ?: it.height ?: 0) <= 1080 }
                .ifEmpty { videos }
        } else {
            videos
        }
        return bounded
            .groupBy { effectiveResolutionTier(it.width, it.height) ?: it.height ?: 0 }
            .values
            .map { group ->
                group.sortedWith(
                    compareBy<PlaybackSource> {
                        if (preferSafeAvc) (it.fps ?: 30) > 30 else false
                    }.thenByDescending { it.bitrate ?: 0L }
                ).first()
            }
            .sortedByDescending { effectiveResolutionTier(it.width, it.height) ?: it.height ?: 0 }
    }

    fun dashManifestHeights(dashManifestXml: String?): List<Int> {
        if (dashManifestXml.isNullOrBlank()) return emptyList()
        val videoBlock = dashManifestXml
            .substringAfter("""contentType="video"""", missingDelimiterValue = "")
            .substringBefore("</AdaptationSet>", missingDelimiterValue = "")
        val scanTarget = videoBlock.ifBlank { dashManifestXml }
        val heights = LinkedHashSet<Int>()
        for (repMatch in MPD_REPRESENTATION_REGEX.findAll(scanTarget)) {
            val attrs = repMatch.groupValues.getOrNull(1).orEmpty()
            val w = MPD_WIDTH_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val h = MPD_HEIGHT_REGEX.find(attrs)?.groupValues?.getOrNull(1)?.toIntOrNull()
            val tier = effectiveResolutionTier(w, h) ?: h
            if (tier != null && tier > 0) heights.add(tier)
        }
        if (heights.isEmpty()) {
            for (match in MPD_HEIGHT_REGEX.findAll(scanTarget)) {
                match.groupValues.getOrNull(1)?.toIntOrNull()?.takeIf { it > 0 }?.let(heights::add)
            }
        }
        return heights.sortedDescending()
    }

    fun buildQualityOptions(
        candidates: List<PlaybackSource>,
        rawSources: List<PlaybackSource>,
        activeSource: PlaybackSource?,
        activeTrackHeight: Int? = null,
        preferSafeAvc: Boolean = false,
        availableTrackHeights: List<Int> = emptyList()
    ): List<QualityOption> {
        if (candidates.isEmpty()) return emptyList()

        // If DASH adaptive manifest is active, surface Auto + deduplicated resolution steps that switch seamlessly
        if (activeSource?.contentType == ContentType.DASH) {
            val dashIdx = candidates.indexOfFirst { it.contentType == ContentType.DASH }.coerceAtLeast(0)
            val autoSubtitle = if (activeTrackHeight != null && activeTrackHeight > 0) {
                "Adapts to network speed · Current: ${activeTrackHeight}p"
            } else {
                "Adapts automatically to your network"
            }
            val options = mutableListOf(
                QualityOption(
                    id = "auto_dash",
                    label = "Auto (Recommended)",
                    subtitle = autoSubtitle,
                    candidateIndex = dashIdx,
                    targetHeight = null,
                    isAuto = true
                )
            )
            // Find the video sources belonging to the same codec/container family or fallback to all fresh adaptive heights
            val useWebm = activeSource.container == MediaContainer.WEBM ||
                activeSource.codecs.any { it.startsWith("vp9", ignoreCase = true) }
            val manifestHeights = dashManifestHeights(activeSource.dashManifestXml).toSet()
            val matchingVideos = rawSources.filter {
                it.contentType == ContentType.ADAPTIVE_VIDEO &&
                    hasValidDashRanges(it) &&
                    (it.height ?: 0) > 0 &&
                    if (useWebm) {
                        it.container == MediaContainer.WEBM && codecFamily(it) == "vp9"
                    } else {
                        isMp4Container(it) && codecFamily(it) == "avc1"
                    }
            }
            val supportedHeights = availableTrackHeights.filter { it > 0 }.toSet()
            val matchingResolutions = selectDashVideoRepresentations(matchingVideos, preferSafeAvc)
                .let { reps ->
                    if (manifestHeights.isNotEmpty()) {
                        reps.filter {
                            val tier = effectiveResolutionTier(it.width, it.height) ?: it.height ?: 0
                            tier in manifestHeights || (it.height ?: 0) in manifestHeights
                        }.ifEmpty { reps }
                    } else {
                        reps
                    }
                }
                .let { reps ->
                    if (supportedHeights.isNotEmpty()) {
                        reps.filter {
                            val tier = effectiveResolutionTier(it.width, it.height) ?: it.height ?: 0
                            tier in supportedHeights || (it.height ?: 0) in supportedHeights
                        }
                    } else {
                        reps
                    }
                }

            matchingResolutions.forEach { src ->
                val rawH = src.height ?: return@forEach
                val tier = effectiveResolutionTier(src.width, rawH) ?: rawH
                val fpsPart = src.fps?.takeIf { it > 30 }?.let { " · ${it}fps" }.orEmpty()
                val brPart = formatBitrateLabel(src.bitrate)?.let { " · $it" }.orEmpty()
                val label = src.qualityLabel.ifBlank { "${tier}p" }
                options.add(
                    QualityOption(
                        id = "dash_${tier}_${src.formatId ?: label}",
                        label = label,
                        subtitle = "${formatCodecBadge(src)}$fpsPart$brPart",
                        candidateIndex = dashIdx,
                        targetHeight = tier,
                        isAuto = false
                    )
                )
            }
            return options
        }

        // Non-DASH fallback (HLS, live, progressive-only, or offline): deduplicate by resolution so 1080p/720p/480p don't repeat 3x!
        val options = mutableListOf<QualityOption>()
        val dashIdx = candidates.indexOfFirst { it.contentType == ContentType.DASH }
        if (dashIdx >= 0) {
            options.add(
                QualityOption(
                    id = "auto_dash_switch",
                    label = "Auto (Adaptive)",
                    subtitle = "Switch back to adaptive quality",
                    candidateIndex = dashIdx,
                    targetHeight = null,
                    isAuto = true
                )
            )
        }
        val hlsIdx = candidates.indexOfFirst { it.contentType == ContentType.HLS }
        if (hlsIdx >= 0) {
            val isHlsActive = activeSource?.contentType == ContentType.HLS
            val sub = if (activeTrackHeight != null && activeTrackHeight > 0 && isHlsActive) {
                "HLS Adaptive · Current: ${activeTrackHeight}p"
            } else {
                "HLS Adaptive · Automatic bitrate"
            }
            options.add(
                QualityOption(
                    id = "auto_hls",
                    label = "Auto",
                    subtitle = sub,
                    candidateIndex = hlsIdx,
                    targetHeight = null,
                    isAuto = true
                )
            )
            if (isHlsActive && availableTrackHeights.isNotEmpty()) {
                availableTrackHeights
                    .filter { it > 0 }
                    .distinct()
                    .sortedDescending()
                    .forEach { h ->
                        options.add(
                            QualityOption(
                                id = "hls_$h",
                                label = "${h}p",
                                subtitle = "HLS Adaptive",
                                candidateIndex = hlsIdx,
                                targetHeight = h,
                                isAuto = false
                            )
                        )
                    }
            }
        }

        val seenKeys = HashSet<String>()
        candidates.forEachIndexed { idx, candidate ->
            if (candidate.contentType == ContentType.HLS || candidate.contentType == ContentType.DASH) {
                return@forEachIndexed
            }
            val heightKey = candidate.height?.let { "h_$it" } ?: "lbl_${candidate.qualityLabel}"
            if (!seenKeys.add(heightKey)) return@forEachIndexed

            val codec = formatCodecBadge(candidate)
            val fpsPart = candidate.fps?.takeIf { it > 30 }?.let { " · ${it}fps" }.orEmpty()
            val brPart = formatBitrateLabel(candidate.bitrate)?.let { " · $it" }.orEmpty()
            val modeTag = if (candidate.contentType == ContentType.PROGRESSIVE && candidate.uri.startsWith("https://")) {
                " · Compatible"
            } else ""
            options.add(
                QualityOption(
                    id = "cand_${idx}_${candidate.formatId ?: heightKey}",
                    label = candidate.qualityLabel.ifBlank { candidate.height?.let { "${it}p" } ?: candidate.contentType.name },
                    subtitle = "$codec$fpsPart$brPart$modeTag",
                    candidateIndex = idx,
                    targetHeight = candidate.height,
                    isAuto = false
                )
            )
        }
        return options
    }

    fun estimateSourceBytes(source: PlaybackSource, durationSeconds: Int = 0): Pair<Long?, Boolean> {
        val exact = source.contentLength?.toLongOrNull()?.takeIf { it > 0L }
        if (exact != null) return exact to false
        val bitrateBps = source.bitrate?.takeIf { it > 0L } ?: return null to false
        val durMs = (source.approxDurationMs?.takeIf { it > 0L })
            ?: (durationSeconds.toLong().takeIf { it > 0L }?.times(1000L))
            ?: return null to false
        val estimated = ((bitrateBps.toDouble() * (durMs.toDouble() / 1000.0)) / 8.0).toLong()
        return estimated.takeIf { it > 0L } to true
    }

    private fun filterPreferredAudioPool(
        candidates: List<PlaybackSource>,
        preferredAudioTrackKey: String?
    ): List<PlaybackSource> {
        if (candidates.isEmpty()) return emptyList()
        if (!preferredAudioTrackKey.isNullOrBlank()) {
            val exact = candidates.filter { AudioTrackSupport.trackKey(it) == preferredAudioTrackKey }
            if (exact.isNotEmpty()) return exact
            val targetBase = AudioTrackSupport.baseLanguage(preferredAudioTrackKey.substringBefore(':'))
            if (!targetBase.isNullOrBlank()) {
                val langMatch = candidates.filter {
                    AudioTrackSupport.baseLanguage(it.audioLanguage) == targetBase
                }
                if (langMatch.isNotEmpty()) return langMatch
            }
        }
        val originals = candidates.filter { it.isOriginalAudio && !it.isDescriptiveAudio }
        return originals.ifEmpty {
            candidates.filter { !it.isDescriptiveAudio }.ifEmpty { candidates }
        }
    }

    private fun prefersAdaptiveForAudioTrack(
        allAdaptiveAudios: List<PlaybackSource>,
        chosenAudio: PlaybackSource?,
        preferredAudioTrackKey: String?
    ): Boolean {
        if (chosenAudio == null || preferredAudioTrackKey.isNullOrBlank()) return false
        if (!chosenAudio.isOriginalAudio || chosenAudio.isDescriptiveAudio) return true
        val chosenLang = AudioTrackSupport.baseLanguage(chosenAudio.audioLanguage) ?: return false
        return allAdaptiveAudios.any { other ->
            val otherLang = AudioTrackSupport.baseLanguage(other.audioLanguage)
            other.isOriginalAudio && !other.isDescriptiveAudio && otherLang != null && otherLang != chosenLang
        }
    }

    private fun isMuxableMp4Video(candidate: PlaybackSource): Boolean {
        val mime = candidate.mimeType?.substringBefore(';')?.trim()?.lowercase()
        return candidate.contentType == ContentType.ADAPTIVE_VIDEO &&
            isMp4Container(candidate) &&
            (mime == null || mime == "video/mp4") &&
            candidate.codecs.any {
                it.startsWith("avc1", ignoreCase = true) ||
                    it.startsWith("hev1", ignoreCase = true) ||
                    it.startsWith("hvc1", ignoreCase = true)
            }
    }

    private fun isProgressiveMp4Video(candidate: PlaybackSource): Boolean {
        val mime = candidate.mimeType?.substringBefore(';')?.trim()?.lowercase()
        return candidate.contentType == ContentType.PROGRESSIVE &&
            isMp4Container(candidate) &&
            (mime == null || mime == "video/mp4")
    }

    private fun isMuxableMp4Audio(candidate: PlaybackSource): Boolean {
        val mime = candidate.mimeType?.substringBefore(';')?.trim()?.lowercase()
        return candidate.contentType == ContentType.AUDIO &&
            isMp4Container(candidate) &&
            (mime == null || mime == "audio/mp4") &&
            candidate.codecs.any { it.startsWith("mp4a", ignoreCase = true) }
    }

    private fun isFreshDownloadUrl(source: PlaybackSource, now: Long): Boolean {
        return try {
            URL(source.uri).protocol == "https" && (source.expiresAt == null || source.expiresAt > now)
        } catch (_: Exception) {
            false
        }
    }

    fun buildDownloadAudioTrackOptions(
        sources: List<PlaybackSource>,
        format: DownloadFormat,
        deviceLanguageTag: String = java.util.Locale.getDefault().toLanguageTag(),
        now: Long = System.currentTimeMillis()
    ): List<AudioTrackOption> {
        val valid = sources.filter { isFreshDownloadUrl(it, now) }
        val filtered = if (format == DownloadFormat.MP4) {
            valid.filter(::isMuxableMp4Audio)
        } else {
            valid.filter { it.contentType == ContentType.AUDIO }
        }
        return AudioTrackSupport.extractAudioTrackOptions(filtered, deviceLanguageTag)
    }

    fun buildDownloadFormatOptions(
        sources: List<PlaybackSource>,
        format: DownloadFormat,
        durationSeconds: Int = 0,
        preferredAudioTrackKey: String? = null,
        now: Long = System.currentTimeMillis()
    ): List<DownloadFormatOption> {
        val valid = sources.filter { isFreshDownloadUrl(it, now) }
        if (valid.isEmpty()) return emptyList()

        if (format == DownloadFormat.MP4) {
            val allMuxAudios = valid.filter(::isMuxableMp4Audio)
            val muxAudioPool = filterPreferredAudioPool(allMuxAudios, preferredAudioTrackKey)
            val bestMuxAudio = muxAudioPool.maxByOrNull { it.bitrate ?: 0L }
            val preferAdaptiveAudio = prefersAdaptiveForAudioTrack(allMuxAudios, bestMuxAudio, preferredAudioTrackKey)
            val progressives = valid.filter(::isProgressiveMp4Video)
            val adaptiveVideos = if (bestMuxAudio != null) valid.filter(::isMuxableMp4Video) else emptyList()

            val byHeight = linkedMapOf<Int, DownloadSourceSelection>()
            val allCandidates = buildList {
                adaptiveVideos.forEach { video ->
                    add(
                        DownloadSourceSelection(
                            source = video,
                            extension = "mp4",
                            mimeType = "video/mp4",
                            audioSource = bestMuxAudio,
                            requiresMux = true
                        )
                    )
                }
                progressives.forEach { prog ->
                    add(
                        DownloadSourceSelection(
                            source = prog,
                            extension = "mp4",
                            mimeType = "video/mp4",
                            requiresMux = false
                        )
                    )
                }
            }

            // Pick one best representative per height tier (preferring H.264, then adaptive when honoring a non-original track or progressive otherwise, then higher bitrate).
            allCandidates
                .groupBy { it.source.height ?: 0 }
                .filterKeys { it > 0 }
                .toSortedMap(compareByDescending { it })
                .forEach { (height, group) ->
                    val chosen = group.sortedWith(
                        compareByDescending<DownloadSourceSelection> { sel ->
                            sel.source.codecs.any { it.startsWith("avc1", ignoreCase = true) } || sel.source.codecs.isEmpty()
                        }
                            .thenByDescending { if (preferAdaptiveAudio) it.requiresMux else !it.requiresMux }
                            .thenByDescending { it.source.fps ?: 30 }
                            .thenByDescending { it.source.bitrate ?: 0L }
                    ).first()
                    byHeight[height] = chosen
                }

            return byHeight.entries.map { (height, sel) ->
                val (vBytes, vEst) = estimateSourceBytes(sel.source, durationSeconds)
                val (aBytes, aEst) = if (sel.requiresMux && sel.audioSource != null) {
                    estimateSourceBytes(sel.audioSource, durationSeconds)
                } else {
                    0L to false
                }
                val combinedBytes = if (vBytes != null && (!sel.requiresMux || aBytes != null)) {
                    vBytes + (aBytes ?: 0L)
                } else {
                    vBytes
                }
                val isEst = vEst || aEst
                val codec = formatCodecBadge(sel.source)
                val fpsPart = sel.source.fps?.takeIf { it > 30 }?.let { " · ${it}fps" }.orEmpty()
                val modePart = if (sel.requiresMux) "Muxed" else "Direct"
                val label = "${height}p"
                DownloadFormatOption(
                    id = "mp4_${height}_${sel.source.formatId ?: modePart.lowercase()}",
                    format = DownloadFormat.MP4,
                    label = label,
                    detail = "$codec$fpsPart · $modePart",
                    codecBadge = codec,
                    extension = sel.extension,
                    mimeType = sel.mimeType,
                    height = height,
                    fps = sel.source.fps,
                    audioTrackKey = sel.audioSource?.let { AudioTrackSupport.trackKey(it) },
                    formatId = sel.source.formatId,
                    estimatedBytes = combinedBytes,
                    isEstimatedSize = isEst,
                    requiresMux = sel.requiresMux
                )
            }
        }

        data class AudioContainerSpec(
            val container: MediaContainer,
            val extension: String,
            val mimeType: String,
            val label: String
        )
        val specs = listOf(
            AudioContainerSpec(MediaContainer.MP4, "m4a", "audio/mp4", "M4A"),
            AudioContainerSpec(MediaContainer.WEBM, "webm", "audio/webm", "WebM"),
            AudioContainerSpec(MediaContainer.MP3, "mp3", "audio/mpeg", "MP3"),
            AudioContainerSpec(MediaContainer.OGG, "ogg", "audio/ogg", "OGG")
        )
        val audioRaw = filterPreferredAudioPool(
            valid.filter { it.contentType == ContentType.AUDIO },
            preferredAudioTrackKey
        )
        val options = mutableListOf<DownloadFormatOption>()
        for (spec in specs) {
            val matches = audioRaw.filter { candidate ->
                val mime = candidate.mimeType?.substringBefore(';')?.trim()?.lowercase()
                (candidate.container == spec.container || (candidate.container == null && mime == spec.mimeType)) &&
                    (mime == null || mime == spec.mimeType)
            }
            if (matches.isEmpty()) continue
            val deduped = matches
                .groupBy { src ->
                    val kbps = ((src.bitrate ?: 0L) / 1000L).toInt()
                    // Bucket near-identical bitrates (e.g. 128k/129k) into a single clean choice.
                    (kbps / 8) * 8
                }
                .values
                .map { bucket ->
                    bucket.sortedWith(
                        compareByDescending<PlaybackSource> { src ->
                            src.codecs.any { it.startsWith("mp4a", ignoreCase = true) }
                        }.thenByDescending { it.bitrate ?: 0L }
                    ).first()
                }
                .sortedByDescending { it.bitrate ?: 0L }
            deduped.forEach { src ->
                val kbps = src.bitrate?.takeIf { it > 0L }?.let { (it / 1000L).toInt().coerceAtLeast(1) }
                val (bytes, isEst) = estimateSourceBytes(src, durationSeconds)
                val codec = formatCodecBadge(src)
                val label = if (kbps != null) "${kbps} kbps" else spec.label
                options.add(
                    DownloadFormatOption(
                        id = "audio_${spec.extension}_${kbps ?: 0}_${src.formatId ?: "std"}",
                        format = DownloadFormat.AUDIO,
                        label = label,
                        detail = "$codec · ${spec.label}",
                        codecBadge = codec,
                        extension = spec.extension,
                        mimeType = spec.mimeType,
                        audioBitrateKbps = kbps,
                        audioTrackKey = AudioTrackSupport.trackKey(src),
                        formatId = src.formatId,
                        estimatedBytes = bytes,
                        isEstimatedSize = isEst,
                        requiresMux = false
                    )
                )
            }
        }
        return options
    }

    fun selectDownloadSource(
        sources: List<PlaybackSource>,
        format: DownloadFormat,
        now: Long = System.currentTimeMillis()
    ): DownloadSourceSelection? = selectDownloadSource(
        sources = sources,
        format = format,
        now = now,
        targetHeight = null,
        preferredFormatId = null,
        preferredAudioTrackKey = null,
        targetAudioBitrateKbps = null
    )

    fun selectDownloadSource(
        sources: List<PlaybackSource>,
        format: DownloadFormat,
        now: Long = System.currentTimeMillis(),
        targetHeight: Int? = null,
        preferredFormatId: String? = null,
        preferredAudioTrackKey: String? = null,
        targetAudioBitrateKbps: Int? = null
    ): DownloadSourceSelection? {
        val valid = sources.filter { isFreshDownloadUrl(it, now) }

        if (format == DownloadFormat.MP4) {
            val allProgressives = valid.filter(::isProgressiveMp4Video)
            val allAdaptiveVideos = valid.filter(::isMuxableMp4Video)
            val allMuxAudios = valid.filter(::isMuxableMp4Audio)
            val audioPool = filterPreferredAudioPool(allMuxAudios, preferredAudioTrackKey)
            val bestAudio = if (targetAudioBitrateKbps != null && targetAudioBitrateKbps > 0) {
                audioPool.minByOrNull { kotlin.math.abs(((it.bitrate ?: 0L) / 1000L).toInt() - targetAudioBitrateKbps) }
            } else {
                audioPool.maxByOrNull { it.bitrate ?: 0L }
            }
            val preferAdaptiveAudio = prefersAdaptiveForAudioTrack(allMuxAudios, bestAudio, preferredAudioTrackKey)

            if (!preferredFormatId.isNullOrBlank()) {
                val exactAdaptive = allAdaptiveVideos.firstOrNull { it.formatId == preferredFormatId }
                if (exactAdaptive != null && bestAudio != null) {
                    return DownloadSourceSelection(
                        source = exactAdaptive,
                        extension = "mp4",
                        mimeType = "video/mp4",
                        audioSource = bestAudio,
                        requiresMux = true
                    )
                }
                val exactProg = allProgressives.firstOrNull { it.formatId == preferredFormatId }
                if (exactProg != null) {
                    return DownloadSourceSelection(exactProg, "mp4", "video/mp4")
                }
            }

            fun rankProgressives(pool: List<PlaybackSource>): PlaybackSource? =
                pool.sortedWith(
                    compareByDescending<PlaybackSource> { it.height ?: 0 }
                        .thenByDescending { it.bitrate ?: 0L }
                ).firstOrNull()

            fun rankAdaptive(pool: List<PlaybackSource>): PlaybackSource? =
                pool.sortedWith(
                    compareByDescending<PlaybackSource> { src ->
                        src.codecs.any { it.startsWith("avc1", ignoreCase = true) }
                    }
                        .thenByDescending { (it.height ?: 0) in 1..1080 }
                        .thenByDescending { it.height ?: 0 }
                        .thenByDescending { it.bitrate ?: 0L }
                ).firstOrNull()

            if (targetHeight != null && targetHeight > 0) {
                // Honor exact requested tier first, then nearest <= target, then nearest overall.
                val exactProg = rankProgressives(allProgressives.filter { it.height == targetHeight })
                val exactAdaptive = rankAdaptive(allAdaptiveVideos.filter { it.height == targetHeight })
                if (exactProg != null && exactAdaptive != null && bestAudio != null) {
                    return if (preferAdaptiveAudio) {
                        DownloadSourceSelection(
                            source = exactAdaptive,
                            extension = "mp4",
                            mimeType = "video/mp4",
                            audioSource = bestAudio,
                            requiresMux = true
                        )
                    } else {
                        DownloadSourceSelection(exactProg, "mp4", "video/mp4")
                    }
                }
                if (exactAdaptive != null && bestAudio != null) {
                    return DownloadSourceSelection(
                        source = exactAdaptive,
                        extension = "mp4",
                        mimeType = "video/mp4",
                        audioSource = bestAudio,
                        requiresMux = true
                    )
                }
                if (exactProg != null) {
                    return DownloadSourceSelection(exactProg, "mp4", "video/mp4")
                }
                val underCapProg = rankProgressives(allProgressives.filter { (it.height ?: 0) in 1..targetHeight })
                val underCapAdaptive = rankAdaptive(allAdaptiveVideos.filter { (it.height ?: 0) in 1..targetHeight })
                if (underCapAdaptive != null && bestAudio != null) {
                    val adaptiveBeatsProg = underCapProg == null ||
                        (underCapAdaptive.height ?: 0) > (underCapProg.height ?: 0) ||
                        (preferAdaptiveAudio && (underCapAdaptive.height ?: 0) == (underCapProg.height ?: 0))
                    if (adaptiveBeatsProg) {
                        return DownloadSourceSelection(
                            source = underCapAdaptive,
                            extension = "mp4",
                            mimeType = "video/mp4",
                            audioSource = bestAudio,
                            requiresMux = true
                        )
                    }
                }
                if (underCapProg != null) {
                    return DownloadSourceSelection(underCapProg, "mp4", "video/mp4")
                }
            }

            val bestProgressive = rankProgressives(allProgressives)
            val bestAdaptiveVideo = rankAdaptive(allAdaptiveVideos)

            if (bestAdaptiveVideo != null && bestAudio != null) {
                val adaptiveBetterThanProgressive = bestProgressive == null ||
                    (bestAdaptiveVideo.height ?: 0) > (bestProgressive.height ?: 0) ||
                    (preferAdaptiveAudio && (bestAdaptiveVideo.height ?: 0) == (bestProgressive.height ?: 0))
                if (adaptiveBetterThanProgressive) {
                    return DownloadSourceSelection(
                        source = bestAdaptiveVideo,
                        extension = "mp4",
                        mimeType = "video/mp4",
                        audioSource = bestAudio,
                        requiresMux = true
                    )
                }
            }

            if (bestProgressive != null) {
                return DownloadSourceSelection(bestProgressive, "mp4", "video/mp4")
            }
            return null
        }

        data class OutputSpec(
            val container: MediaContainer,
            val extension: String,
            val mimeType: String,
            val type: ContentType
        )
        val outputs = listOf(
            OutputSpec(MediaContainer.MP4, "m4a", "audio/mp4", ContentType.AUDIO),
            OutputSpec(MediaContainer.WEBM, "webm", "audio/webm", ContentType.AUDIO),
            OutputSpec(MediaContainer.MP3, "mp3", "audio/mpeg", ContentType.AUDIO),
            OutputSpec(MediaContainer.OGG, "ogg", "audio/ogg", ContentType.AUDIO)
        )
        val trackFilteredValid = filterPreferredAudioPool(
            valid.filter { it.contentType == ContentType.AUDIO },
            preferredAudioTrackKey
        )
        if (!preferredFormatId.isNullOrBlank()) {
            val exactAudio = trackFilteredValid.firstOrNull { it.formatId == preferredFormatId }
                ?: valid.firstOrNull { it.contentType == ContentType.AUDIO && it.formatId == preferredFormatId }
            if (exactAudio != null) {
                val spec = outputs.firstOrNull {
                    val mime = exactAudio.mimeType?.substringBefore(';')?.trim()?.lowercase()
                    exactAudio.container == it.container || (exactAudio.container == null && mime == it.mimeType)
                } ?: outputs.first()
                return DownloadSourceSelection(exactAudio, spec.extension, spec.mimeType)
            }
        }
        for (output in outputs) {
            val matches = trackFilteredValid.filter { candidate ->
                val mime = candidate.mimeType?.substringBefore(';')?.trim()?.lowercase()
                (candidate.container == output.container || (candidate.container == null && mime == output.mimeType)) &&
                    (mime == null || mime == output.mimeType)
            }
            if (matches.isEmpty()) continue
            val match = if (targetAudioBitrateKbps != null && targetAudioBitrateKbps > 0) {
                matches.sortedWith(
                    compareBy<PlaybackSource> {
                        kotlin.math.abs(((it.bitrate ?: 0L) / 1000L).toInt() - targetAudioBitrateKbps)
                    }.thenByDescending { src ->
                        src.codecs.any { it.startsWith("mp4a", ignoreCase = true) }
                    }
                ).firstOrNull()
            } else {
                matches.sortedWith(
                    compareByDescending<PlaybackSource> { src ->
                        src.codecs.any { it.startsWith("mp4a", ignoreCase = true) }
                    }.thenByDescending { it.bitrate ?: 0L }
                ).firstOrNull()
            }
            if (match != null) {
                return DownloadSourceSelection(match, output.extension, output.mimeType)
            }
        }
        return null
    }
}
