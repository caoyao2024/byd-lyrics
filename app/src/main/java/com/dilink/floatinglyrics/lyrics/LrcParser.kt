package com.dilink.floatinglyrics.lyrics

data class LyricLine(
    val timeMs: Long,
    val text: String
)

data class ParsedLyrics(
    val lines: List<LyricLine>,
    val offsetMs: Long = 0L,
    val sourceName: String = ""
) {
    val isEmpty: Boolean get() = lines.isEmpty()

    /**
     * Finds the active lyric line index at [positionMs] using binary search.
     * When [leadTimeMs] > 0 (for particle morph transitions), pre-triggers the next line slightly
     * before its timestamp (clamped to 35% of the current line's dwell time) so particles
     * crystallize into crisp readable text right on the musical downbeat.
     */
    fun findActiveIndex(
        positionMs: Long,
        userOffsetMs: Long = 0L,
        leadTimeMs: Long = 0L
    ): Int {
        if (lines.isEmpty()) return -1
        val effectivePos = positionMs + offsetMs + userOffsetMs

        var idx = -1
        if (effectivePos >= lines.first().timeMs) {
            var low = 0
            var high = lines.lastIndex
            idx = 0
            while (low <= high) {
                val mid = (low + high) ushr 1
                if (lines[mid].timeMs <= effectivePos) {
                    idx = mid
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }
        }

        if (leadTimeMs > 0L && idx + 1 <= lines.lastIndex) {
            val nextTime = lines[idx + 1].timeMs
            val clampedLead = if (idx < 0) {
                leadTimeMs
            } else {
                val dwellMs = (nextTime - lines[idx].timeMs).coerceAtLeast(0L)
                minOf(leadTimeMs, (dwellMs * 0.35f).toLong())
            }
            if (clampedLead > 0L && effectivePos >= nextTime - clampedLead) {
                return idx + 1
            }
        }

        return idx
    }

    fun getDisplayWindow(
        positionMs: Long,
        userOffsetMs: Long = 0L,
        leadTimeMs: Long = 0L,
        maxLines: Int = 5
    ): List<String> {
        if (lines.isEmpty() || maxLines <= 0) return emptyList()
        val idx = findActiveIndex(positionMs, userOffsetMs, leadTimeMs)
        val start = if (idx < 0) 0 else idx
        val endExclusive = minOf(lines.size, start + maxLines)
        val result = ArrayList<String>(endExclusive - start)
        for (i in start until endExclusive) {
            result.add(lines[i].text)
        }
        return result
    }

    fun getDisplayLines(
        positionMs: Long,
        userOffsetMs: Long = 0L,
        leadTimeMs: Long = 0L
    ): Pair<String, String> {
        val win = getDisplayWindow(positionMs, userOffsetMs, leadTimeMs, maxLines = 2)
        if (win.isEmpty()) return "" to ""
        return win[0] to (win.getOrNull(1) ?: "")
    }
}

object LrcParser {
    // Supports [mm:ss.xx], [mm:ss.xxx], [mm:ss:xx], [mm:ss,xxx], and [mm:ss]
    private val TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:,](\d{1,3}))?\]""")
    // Splits packed single-line LRC like "[00:01.00]句1[00:05.00]句2" while keeping multi-tag "[00:10.00][01:20.00]副歌" intact
    private val PACKED_LINE_SPLIT_REGEX = Regex("""([^\s\]])(\[\d{1,3}:\d{1,2}(?:[.:,]\d{1,3})?\])""")
    private val OFFSET_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*\]""", RegexOption.IGNORE_CASE)
    private val INLINE_WORD_TAG_REGEX = Regex("""<\d{1,3}:\d{1,2}(?:[.:,]\d{1,3})?>""")
    private val FILE_EXT_REGEX = Regex("""\.(mp3|flac|wav|ape|m4a|aac|ogg|wma)$""", RegexOption.IGNORE_CASE)
    private val BRACKET_NOISE_REGEX = Regex("""[\(\[（【](?:live|伴奏|纯音乐|dj版?|remix|完整版|无损|hq|sq|feat\.?[^)\]）】]*)[\)\]）】]""", RegexOption.IGNORE_CASE)

    // Pure-Kotlin JSON timed-lyric patterns (Android ICU requires escaped braces \{ \})
    private val JSON_OBJECT_REGEX = Regex("""\{[^\{\}]*\}""")
    private val JSON_TIME_REGEX = Regex(""""(?:time|startTime)"\s*:\s*"?(\d+)"?""")
    private val JSON_TEXT_REGEX = Regex(""""(?:text|content)"\s*:\s*"((?:\\.|[^"\\])*)"""")

    fun isTimedLrc(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val trimmed = raw.trim()
        if (TIMESTAMP_REGEX.containsMatchIn(trimmed)) return true
        val first = trimmed.first()
        if ((first == '[' || first == '{') && parseJsonTimedLines(trimmed).isNotEmpty()) {
            return true
        }
        return false
    }

    fun parse(rawLrc: String?, sourceName: String = ""): ParsedLyrics {
        if (rawLrc.isNullOrBlank()) return ParsedLyrics(emptyList(), 0L, sourceName)
        val trimmed = rawLrc.trim()
        if (trimmed.isEmpty()) return ParsedLyrics(emptyList(), 0L, sourceName)

        // Try JSON timed lyrics first when payload looks like a JSON array/object
        val first = trimmed.first()
        if (first == '[' || first == '{') {
            val jsonLines = parseJsonTimedLines(trimmed)
            if (jsonLines.isNotEmpty()) {
                return ParsedLyrics(sortAndMerge(jsonLines), 0L, sourceName)
            }
        }

        // Normalize literal escaped newlines and packed single-line LRC from players like Kugou / Kuwo
        val normalized = trimmed
            .replace("\\r\\n", "\n")
            .replace("\\n", "\n")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .let { PACKED_LINE_SPLIT_REGEX.replace(it, "$1\n$2") }

        var offsetMs = 0L
        val entries = ArrayList<LyricLine>()

        normalized.lineSequence().forEach { rawLine ->
            val lineTrimmed = rawLine.trim()
            if (lineTrimmed.isEmpty()) return@forEach

            OFFSET_REGEX.find(lineTrimmed)?.let { match ->
                offsetMs = match.groupValues[1].toLongOrNull() ?: 0L
                return@forEach
            }

            val matches = TIMESTAMP_REGEX.findAll(lineTrimmed).toList()
            if (matches.isEmpty()) return@forEach

            var text = TIMESTAMP_REGEX.replace(lineTrimmed, "")
            text = INLINE_WORD_TAG_REGEX.replace(text, "").trim()
            if (text.isEmpty()) return@forEach

            for (m in matches) {
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                val fracStr = m.groupValues.getOrNull(3).orEmpty()
                val ms = when (fracStr.length) {
                    0 -> 0L
                    1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
                    else -> fracStr.substring(0, 3).toLongOrNull() ?: 0L
                }
                val totalMs = min * 60_000L + sec * 1_000L + ms
                entries.add(LyricLine(totalMs, text))
            }
        }

        if (entries.isEmpty()) return ParsedLyrics(emptyList(), offsetMs, sourceName)
        return ParsedLyrics(sortAndMerge(entries), offsetMs, sourceName)
    }

    /**
     * Rejects garbled encodings, mismatched scripts for Chinese titles, and grossly wrong durations.
     */
    fun isQualityAcceptable(
        lines: List<LyricLine>,
        title: String?,
        durationMs: Long,
        checkDuration: Boolean
    ): Boolean {
        if (lines.isEmpty()) return false

        var badChars = 0
        var cjkChars = 0
        var latinExtChars = 0
        var totalChars = 0
        var nonWsChars = 0
        var arabicOrCyrillic = 0

        for (line in lines) {
            val s = line.text
            for (ch in s) {
                totalChars++
                if (ch == '\uFFFD' || (ch < ' ' && ch != '\t')) {
                    badChars++
                } else if (ch in '\u4E00'..'\u9FFF') {
                    cjkChars++
                } else if (ch in '\u0080'..'\u024F') {
                    latinExtChars++
                }
                if (ch != ' ' && ch != '\t' && ch != '\n' && ch != '\r') {
                    nonWsChars++
                    if (ch in '\u0600'..'\u06FF' || ch in '\u0400'..'\u04FF') {
                        arabicOrCyrillic++
                    }
                }
            }
        }

        if (badChars > 0) return false
        if (cjkChars == 0 && totalChars > 20 && (latinExtChars * 100) / maxOf(1, totalChars) > 15) {
            return false
        }
        if (!title.isNullOrBlank() && nonWsChars >= 10) {
            var titleCjk = 0
            for (ch in title) {
                if (ch in '\u4E00'..'\u9FFF') titleCjk++
            }
            if (titleCjk >= 2 && arabicOrCyrillic * 20 >= nonWsChars) {
                return false
            }
        }
        if (checkDuration && durationMs > 60_000L) {
            val lastMs = lines.maxOfOrNull { it.timeMs } ?: 0L
            if (lastMs > 60_000L) {
                if (lastMs > (durationMs * 12L) / 10L || lastMs < (durationMs * 35L) / 100L) {
                    return false
                }
            }
        }
        return true
    }

    private fun parseJsonTimedLines(text: String): List<LyricLine> {
        val out = ArrayList<LyricLine>()
        for (objMatch in JSON_OBJECT_REGEX.findAll(text)) {
            val obj = objMatch.value
            val timeVal = JSON_TIME_REGEX.find(obj)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: continue
            val rawText = JSON_TEXT_REGEX.find(obj)?.groupValues?.getOrNull(1) ?: continue
            val unescaped = unescapeJsonString(rawText).trim()
            if (unescaped.isNotEmpty()) {
                out.add(LyricLine(timeVal, unescaped))
            }
        }
        return out
    }

    private fun unescapeJsonString(s: String): String {
        if (!s.contains('\\')) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (val next = s[i + 1]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        if (i + 5 < s.length) {
                            val code = s.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 6
                                continue
                            }
                        }
                        sb.append(next)
                    }
                    else -> sb.append(next)
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    private fun sortAndMerge(entries: List<LyricLine>): List<LyricLine> {
        val sorted = entries.sortedBy { it.timeMs }
        val merged = ArrayList<LyricLine>(sorted.size)
        for (line in sorted) {
            val prev = merged.lastOrNull()
            if (prev != null && kotlin.math.abs(prev.timeMs - line.timeMs) <= 40L) {
                if (prev.text != line.text && !prev.text.contains(line.text)) {
                    merged[merged.lastIndex] = prev.copy(text = "${prev.text}  ${line.text}")
                }
            } else {
                merged.add(line)
            }
        }
        return merged
    }

    /**
     * Normalizes noisy car head unit song title / artist fields (e.g. USB filenames or "Artist - Title").
     */
    fun normalizeTrackInfo(rawTitle: String, rawArtist: String): Pair<String, String> {
        var title = FILE_EXT_REGEX.replace(rawTitle.trim(), "").trim()
        var artist = rawArtist.trim()

        if (artist.equals("<unknown>", ignoreCase = true) ||
            artist.equals("unknown", ignoreCase = true) ||
            artist.equals("未知歌手", ignoreCase = true)
        ) {
            artist = ""
        }

        // Handle combined "Artist - Title" when artist is missing
        if (artist.isEmpty() && title.contains(" - ")) {
            val parts = title.split(" - ", limit = 2)
            if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
                artist = parts[0].trim()
                title = parts[1].trim()
            }
        }

        // Strip trailing artist from title if player concatenated "Title - Artist"
        if (artist.isNotEmpty() && title.endsWith(" - $artist", ignoreCase = true)) {
            title = title.removeSuffix(" - $artist").trim()
        }

        val cleanedTitle = BRACKET_NOISE_REGEX.replace(title, "").trim().ifEmpty { title }
        val cleanedArtist = artist.split("/", "、", ",", "&").firstOrNull()?.trim().orEmpty()
        return cleanedTitle to cleanedArtist
    }
}
