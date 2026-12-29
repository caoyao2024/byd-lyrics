package com.dilink.floatinglyrics.lyrics

data class LyricWord(
    val startMs: Long,
    val durationMs: Long,
    val text: String
)

data class LyricLine(
    val timeMs: Long,
    val text: String,
    val durationMs: Long = 0L,
    val words: List<LyricWord> = emptyList()
)

data class ParsedLyrics(
    val lines: List<LyricLine>,
    val offsetMs: Long = 0L,
    val sourceName: String = ""
) {
    val isEmpty: Boolean get() = lines.isEmpty()

    val hasWordTimings: Boolean get() = lines.any { it.words.isNotEmpty() }

    /**
     * Finds the active lyric line index at [positionMs] using binary search.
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

    /**
     * Computes KTV karaoke highlight progress (0f..1f) for the active line at [positionMs].
     * Returns Pair(progress, isTrueWordTimed):
     * - When the active line carries YRC or Enhanced LRC word timings, interpolates exact character progress.
     * - Otherwise smoothly sweeps across the line duration (capped so instrumental breaks don't crawl).
     */
    fun computeKaraokeProgress(
        positionMs: Long,
        userOffsetMs: Long = 0L,
        fallbackDurationMs: Long = 4_000L
    ): Pair<Float, Boolean> {
        if (lines.isEmpty()) return 0f to false
        val idx = findActiveIndex(positionMs, userOffsetMs, 0L)
        if (idx < 0) return 0f to false

        val line = lines[idx]
        val effectivePos = positionMs + offsetMs + userOffsetMs

        if (line.words.isNotEmpty()) {
            val totalChars = line.text.length.coerceAtLeast(1)
            var charOffset = 0
            for (word in line.words) {
                val wordLen = word.text.length
                if (effectivePos < word.startMs) {
                    return (charOffset.toFloat() / totalChars.toFloat()).coerceIn(0f, 1f) to true
                }
                val dur = word.durationMs.coerceAtLeast(1L)
                val wordEnd = word.startMs + dur
                if (effectivePos < wordEnd) {
                    val frac = ((effectivePos - word.startMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    return ((charOffset + frac * wordLen) / totalChars.toFloat()).coerceIn(0f, 1f) to true
                }
                charOffset += wordLen
            }
            return 1f to true
        }

        val estimatedByChars = maxOf(4_000L, line.text.length * 460L).coerceAtMost(9_000L)
        val lineDuration = when {
            line.durationMs > 0L -> line.durationMs.coerceAtLeast(400L)
            idx + 1 < lines.size -> {
                val gap = (lines[idx + 1].timeMs - line.timeMs).coerceAtLeast(400L)
                if (gap <= 9_000L) {
                    (gap * 0.94f).toLong().coerceAtLeast(400L)
                } else {
                    estimatedByChars
                }
            }
            else -> maxOf(3_200L, line.text.length * 420L).coerceIn(2_000L, maxOf(fallbackDurationMs, 6_000L))
        }
        val progress = ((effectivePos - line.timeMs).toFloat() / lineDuration.toFloat()).coerceIn(0f, 1f)
        return progress to false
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
    private val INLINE_WORD_TAG_REGEX = Regex("""<(\d{1,3}):(\d{1,2})(?:[.:,](\d{1,3}))?>""")
    private val FILE_EXT_REGEX = Regex("""\.(mp3|flac|wav|ape|m4a|aac|ogg|wma)$""", RegexOption.IGNORE_CASE)
    private val BRACKET_NOISE_REGEX = Regex("""[\(\[（【](?:live|伴奏|纯音乐|dj版?|remix|完整版|无损|hq|sq|feat\.?[^)\]）】]*)[\)\]）】]""", RegexOption.IGNORE_CASE)

    // NetEase YRC word-by-word format: [lineStartMs,lineDurationMs](wordStartMs,wordDurMs,0)text...
    private val YRC_LINE_REGEX = Regex("""^\[(\d+),(\d+)\](.+)$""")
    private val YRC_WORD_REGEX = Regex("""\((\d+),(\d+),\d+\)([^\(]*)""")

    // Kugou KRC word-by-word format: [lineStartMs,lineDurationMs]<wordOffsetMs,wordDurMs,0>text...
    private val KRC_WORD_REGEX = Regex("""<(\d+),(\d+),\d+>([^<]*)""")
    private val KRC_XOR_KEY = intArrayOf(
        0x40, 0x47, 0x61, 0x77, 0x5E, 0x32, 0x74, 0x47,
        0x51, 0x36, 0x31, 0x2D, 0xCE, 0xD2, 0x6E, 0x69
    )

    // Empty bracket / JSON / placeholder noise (e.g. "[]", "{}", "()", "null")
    private val NOISE_ONLY_REGEX = Regex("""^[\[\]\{\}\(\)（）【】「」『』<>·•\-_=~—…\s]+$""")

    // Pure-Kotlin JSON timed-lyric patterns (Android ICU requires escaped braces \{ \})
    private val JSON_OBJECT_REGEX = Regex("""\{[^\{\}]*\}""")
    private val JSON_TIME_REGEX = Regex(""""(?:time|startTime)"\s*:\s*"?(\d+)"?""")
    private val JSON_TEXT_REGEX = Regex(""""(?:text|content)"\s*:\s*"((?:\\.|[^"\\])*)"""")

    /**
     * Decodes raw encrypted Kugou KRC bytes (after Base64 decoding):
     * verifies 4-byte "krc1" header, XORs payload with the 16-byte KRC key, and Zlib-inflates to UTF-8.
     */
    fun decodeKrcBytes(encryptedBytes: ByteArray): String? {
        if (encryptedBytes.size <= 4) return null
        // Check "krc1" magic header
        if (encryptedBytes[0] != 0x6B.toByte() ||
            encryptedBytes[1] != 0x72.toByte() ||
            encryptedBytes[2] != 0x63.toByte() ||
            encryptedBytes[3] != 0x31.toByte()
        ) {
            return null
        }
        val payloadLen = encryptedBytes.size - 4
        val xored = ByteArray(payloadLen)
        for (i in 0 until payloadLen) {
            xored[i] = (encryptedBytes[i + 4].toInt() xor KRC_XOR_KEY[i and 0x0F]).toByte()
        }
        val inflater = java.util.zip.Inflater()
        return try {
            inflater.setInput(xored)
            val out = java.io.ByteArrayOutputStream(payloadLen * 2)
            val buf = ByteArray(2048)
            while (!inflater.finished()) {
                val count = inflater.inflate(buf)
                if (count > 0) {
                    out.write(buf, 0, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            val text = out.toString("UTF-8").removePrefix("\uFEFF")
            text.takeIf { it.isNotBlank() }
        } catch (_: Throwable) {
            null
        } finally {
            inflater.end()
        }
    }

    /**
     * Returns true for empty strings, empty JSON containers ("[]", "{}"), "null", or punctuation-only lines.
     */
    fun isEmptyOrNoisePlaceholder(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return true
        val t = raw.trim()
        if (t.isEmpty()) return true
        if (t.equals("null", ignoreCase = true) ||
            t.equals("undefined", ignoreCase = true) ||
            t.equals("none", ignoreCase = true)
        ) {
            return true
        }
        return NOISE_ONLY_REGEX.matches(t)
    }

    fun isTimedLrc(raw: String?): Boolean {
        if (isEmptyOrNoisePlaceholder(raw)) return false
        val trimmed = raw!!.trim()
        if (TIMESTAMP_REGEX.containsMatchIn(trimmed)) return true
        if (trimmed.lineSequence().any { YRC_LINE_REGEX.matches(it.trim()) }) return true
        val first = trimmed.first()
        if ((first == '[' || first == '{') && parseJsonTimedLines(trimmed).isNotEmpty()) {
            return true
        }
        return false
    }

    fun parse(rawLrc: String?, sourceName: String = ""): ParsedLyrics {
        if (isEmptyOrNoisePlaceholder(rawLrc)) return ParsedLyrics(emptyList(), 0L, sourceName)
        val trimmed = rawLrc!!.trim().removePrefix("\uFEFF")
        if (trimmed.isEmpty()) return ParsedLyrics(emptyList(), 0L, sourceName)

        // 1. Try Kugou KRC word-by-word format ([start,dur]<offset,dur,0>word)
        val krcResult = parseKrcLines(trimmed)
        if (krcResult.first.isNotEmpty()) {
            return ParsedLyrics(sortAndMerge(krcResult.first), krcResult.second, sourceName)
        }

        // 2. Try NetEase YRC word-by-word format ([start,dur](wordStart,dur,0)word)
        val yrcResult = parseYrcLines(trimmed)
        if (yrcResult.first.isNotEmpty()) {
            return ParsedLyrics(sortAndMerge(yrcResult.first), yrcResult.second, sourceName)
        }

        // 3. Try JSON timed lyrics when payload looks like a JSON array/object
        val first = trimmed.first()
        if (first == '[' || first == '{') {
            val jsonLines = parseJsonTimedLines(trimmed)
            if (jsonLines.isNotEmpty()) {
                return ParsedLyrics(sortAndMerge(jsonLines), 0L, sourceName)
            }
        }

        // 3. Normalize literal escaped newlines and packed single-line LRC from players like Kugou / Kuwo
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

            val bodyWithoutLineTags = TIMESTAMP_REGEX.replace(lineTrimmed, "")
            val hasInlineWordTags = INLINE_WORD_TAG_REGEX.containsMatchIn(bodyWithoutLineTags)
            val cleanText = INLINE_WORD_TAG_REGEX.replace(bodyWithoutLineTags, "").trim()
            if (isEmptyOrNoisePlaceholder(cleanText)) return@forEach

            for (m in matches) {
                val totalMs = parseMinuteSecondMatch(m)
                val words = if (hasInlineWordTags && matches.size == 1) {
                    parseEnhancedInlineWords(bodyWithoutLineTags, totalMs)
                } else {
                    emptyList()
                }
                entries.add(LyricLine(totalMs, cleanText, 0L, words))
            }
        }

        if (entries.isEmpty()) return ParsedLyrics(emptyList(), offsetMs, sourceName)
        return ParsedLyrics(sortAndMerge(entries), offsetMs, sourceName)
    }

    private fun parseMinuteSecondMatch(m: MatchResult): Long {
        val min = m.groupValues[1].toLongOrNull() ?: 0L
        val sec = m.groupValues[2].toLongOrNull() ?: 0L
        val fracStr = m.groupValues.getOrNull(3).orEmpty()
        val ms = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> fracStr.substring(0, 3).toLongOrNull() ?: 0L
        }
        return min * 60_000L + sec * 1_000L + ms
    }

    private fun parseKrcLines(raw: String): Pair<List<LyricLine>, Long> {
        if (!raw.contains('<')) return emptyList<LyricLine>() to 0L
        val normalized = raw
            .replace("\\r\\n", "\n")
            .replace("\\n", "\n")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        var offsetMs = 0L
        val out = ArrayList<LyricLine>()
        normalized.lineSequence().forEach { line ->
            val t = line.trim()
            if (t.isEmpty()) return@forEach
            OFFSET_REGEX.find(t)?.let { match ->
                offsetMs = match.groupValues[1].toLongOrNull() ?: 0L
                return@forEach
            }
            val m = YRC_LINE_REGEX.matchEntire(t) ?: return@forEach
            val lineStart = m.groupValues[1].toLongOrNull() ?: return@forEach
            val lineDur = m.groupValues[2].toLongOrNull() ?: 0L
            val body = m.groupValues[3]
            if (!body.contains('<')) return@forEach
            val words = ArrayList<LyricWord>()
            val fullText = StringBuilder()
            for (wm in KRC_WORD_REGEX.findAll(body)) {
                val wOffset = wm.groupValues[1].toLongOrNull() ?: continue
                val wDur = wm.groupValues[2].toLongOrNull() ?: 0L
                val wText = wm.groupValues[3]
                if (wText.isEmpty()) continue
                words.add(LyricWord(lineStart + wOffset, wDur, wText))
                fullText.append(wText)
            }
            val joined = fullText.toString().trim()
            if (!isEmptyOrNoisePlaceholder(joined) && words.isNotEmpty()) {
                out.add(LyricLine(lineStart, joined, lineDur, words))
            }
        }
        return out to offsetMs
    }

    private fun parseYrcLines(raw: String): Pair<List<LyricLine>, Long> {
        if (!raw.contains('(')) return emptyList<LyricLine>() to 0L
        val normalized = raw
            .replace("\\r\\n", "\n")
            .replace("\\n", "\n")
            .replace("\r\n", "\n")
            .replace('\r', '\n')
        var offsetMs = 0L
        val out = ArrayList<LyricLine>()
        normalized.lineSequence().forEach { line ->
            val t = line.trim()
            if (t.isEmpty()) return@forEach
            OFFSET_REGEX.find(t)?.let { match ->
                offsetMs = match.groupValues[1].toLongOrNull() ?: 0L
                return@forEach
            }
            val m = YRC_LINE_REGEX.matchEntire(t) ?: return@forEach
            val lineStart = m.groupValues[1].toLongOrNull() ?: return@forEach
            val lineDur = m.groupValues[2].toLongOrNull() ?: 0L
            val body = m.groupValues[3]
            val words = ArrayList<LyricWord>()
            val fullText = StringBuilder()
            for (wm in YRC_WORD_REGEX.findAll(body)) {
                val wStart = wm.groupValues[1].toLongOrNull() ?: continue
                val wDur = wm.groupValues[2].toLongOrNull() ?: 0L
                val wText = wm.groupValues[3]
                if (wText.isEmpty()) continue
                words.add(LyricWord(wStart, wDur, wText))
                fullText.append(wText)
            }
            val joined = fullText.toString().trim()
            if (!isEmptyOrNoisePlaceholder(joined) && words.isNotEmpty()) {
                out.add(LyricLine(lineStart, joined, lineDur, words))
            }
        }
        return out to offsetMs
    }

    private fun parseEnhancedInlineWords(body: String, lineStartMs: Long): List<LyricWord> {
        val matches = INLINE_WORD_TAG_REGEX.findAll(body).toList()
        if (matches.isEmpty()) return emptyList()
        val rawSegments = ArrayList<Pair<Long, String>>()
        val leading = body.substring(0, matches.first().range.first).trimStart()
        if (leading.isNotEmpty()) {
            rawSegments.add(lineStartMs to leading)
        }
        for (i in matches.indices) {
            val tagMs = parseMinuteSecondMatch(matches[i])
            val startIdx = matches[i].range.last + 1
            val endIdx = if (i + 1 < matches.size) matches[i + 1].range.first else body.length
            var seg = body.substring(startIdx, endIdx)
            if (i == matches.lastIndex) seg = seg.trimEnd()
            if (seg.isNotEmpty()) {
                rawSegments.add(tagMs to seg)
            }
        }
        if (rawSegments.isEmpty()) return emptyList()
        val words = ArrayList<LyricWord>(rawSegments.size)
        for (i in rawSegments.indices) {
            val (wStart, wText) = rawSegments[i]
            val wDur = if (i + 1 < rawSegments.size) {
                (rawSegments[i + 1].first - wStart).coerceAtLeast(80L)
            } else {
                maxOf(350L, wText.length * 260L)
            }
            words.add(LyricWord(wStart, wDur, wText))
        }
        return words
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
            if (!isEmptyOrNoisePlaceholder(unescaped)) {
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
