package com.dilink.floatinglyrics.media

import kotlin.math.abs

/**
 * Detects and cleanly separates Bluetooth AVRCP "live lyrics in title" mode.
 *
 * Mainstream phone music players (Kugou, QQ Music, NetEase, Kuwo, Apple Music car lyrics, etc.)
 * commonly transmit synchronized Bluetooth car lyrics by overwriting MediaMetadata.METADATA_KEY_TITLE
 * with the current lyric line while packing "Artist - Song" (or artist + album) into ARTIST/ALBUM.
 *
 * Without detection, every lyric line looks like a brand-new song, triggering online LRC searches
 * and causing the secondary line to flicker between "正在匹配同步歌词…" and "作者 - 歌名".
 */
class BluetoothAvrcpLyricDetector {

    data class DetectionResult(
        val isLiveLyricMode: Boolean,
        val songHeaderText: String,
        val liveLyricLine: String,
        val trackIdentityKey: String
    )

    private var prevPkg: String = ""
    private var prevTitle: String = ""
    private var prevArtist: String = ""
    private var prevAlbum: String = ""
    private var prevDurationMs: Long = 0L
    private var prevUpdateElapsedMs: Long = 0L
    private var sameSongTitleChangeCount: Int = 0
    private var confirmedLiveLyricMode: Boolean = false

    fun reset() {
        prevPkg = ""
        prevTitle = ""
        prevArtist = ""
        prevAlbum = ""
        prevDurationMs = 0L
        prevUpdateElapsedMs = 0L
        sameSongTitleChangeCount = 0
        confirmedLiveLyricMode = false
    }

    fun inspect(
        packageName: String,
        title: String,
        artist: String,
        album: String,
        positionMs: Long,
        durationMs: Long,
        nowElapsedMs: Long,
        forceInspect: Boolean = false
    ): DetectionResult? {
        if (!forceInspect && !isBluetoothPackage(packageName)) {
            if (prevPkg.isNotBlank()) reset()
            return null
        }

        val cleanTitle = title.trim()
        val cleanArtist = artist.trim()
        val cleanAlbum = album.trim()
        if (cleanTitle.isBlank()) return null

        val durationChanged = durationMs > 0L && prevDurationMs > 0L && abs(durationMs - prevDurationMs) > 2_500L
        val artistChanged = cleanArtist.isNotBlank() && prevArtist.isNotBlank() && cleanArtist != prevArtist
        val albumChanged = cleanAlbum.isNotBlank() && prevAlbum.isNotBlank() && cleanAlbum != prevAlbum
        val isNewSongContext = packageName != prevPkg || artistChanged || albumChanged || durationChanged

        if (isNewSongContext) {
            sameSongTitleChangeCount = 0
            confirmedLiveLyricMode = false
        } else if (prevTitle.isNotBlank() && cleanTitle != prevTitle) {
            // Same artist/album/duration, but title changed!
            val withinRapidWindow = (nowElapsedMs - prevUpdateElapsedMs) in 0L..35_000L
            val midSongChange = positionMs >= 3_500L || (durationMs > 0L && durationMs == prevDurationMs)
            if (cleanArtist.isNotBlank() && (withinRapidWindow || midSongChange)) {
                sameSongTitleChangeCount++
                confirmedLiveLyricMode = true
            }
        }

        // Heuristic 1: Artist already packs "歌手 - 歌名" or compact CJK "歌手-歌名" (e.g. Kugou "霍尊-卷珠帘")
        val artistPacksSongAndSinger = looksLikePackedArtistAndSong(cleanArtist, cleanTitle)
        if (artistPacksSongAndSinger) {
            confirmedLiveLyricMode = true
        }

        // Heuristic 2: Title itself contains LRC tag or classic lyric markers while artist is present
        if (cleanArtist.isNotBlank() && (cleanTitle.contains(" - ") && cleanAlbum.isBlank()).not()) {
            if (cleanTitle.startsWith("词：") || cleanTitle.startsWith("曲：") || cleanTitle.startsWith("作词") || cleanTitle.startsWith("作曲")) {
                confirmedLiveLyricMode = true
            }
        }

        prevPkg = packageName
        prevTitle = cleanTitle
        prevArtist = cleanArtist
        prevAlbum = cleanAlbum
        if (durationMs > 0L) prevDurationMs = durationMs
        prevUpdateElapsedMs = nowElapsedMs

        if (!confirmedLiveLyricMode) {
            return null
        }

        val header = buildStableHeader(cleanArtist, cleanAlbum)
        val identityKey = "bt_live|${cleanArtist}|${cleanAlbum}|${durationMs / 5_000L}"
        return DetectionResult(
            isLiveLyricMode = true,
            songHeaderText = header,
            liveLyricLine = cleanTitle,
            trackIdentityKey = identityKey
        )
    }

    private fun isBluetoothPackage(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return lower.contains("bluetooth") || lower.contains("avrcp")
    }

    private fun looksLikePackedArtistAndSong(artist: String, title: String): Boolean {
        if (artist.isBlank() || artist == title) return false
        val spacedSeparators = listOf(" - ", " — ", " – ", " / ", " | ", "｜")
        for (sep in spacedSeparators) {
            val idx = artist.indexOf(sep)
            if (idx > 0 && idx + sep.length < artist.length) {
                val left = artist.substring(0, idx).trim()
                val right = artist.substring(idx + sep.length).trim()
                if (left.isNotEmpty() && right.isNotEmpty()) {
                    return true
                }
            }
        }
        // Compact CJK hyphen format (e.g. Kugou broadcast "霍尊-卷珠帘"), excluding ASCII names like "A-Lin" / "G-Dragon"
        val hyphenIdx = artist.indexOf('-')
        if (hyphenIdx >= 2 && hyphenIdx + 1 < artist.length) {
            val left = artist.substring(0, hyphenIdx).trim()
            val right = artist.substring(hyphenIdx + 1).trim()
            if (left.length >= 2 && right.isNotEmpty() && (containsCjk(left) || containsCjk(right))) {
                return true
            }
        }
        return false
    }

    private fun containsCjk(text: String): Boolean {
        for (ch in text) {
            if (ch in '\u4E00'..'\u9FFF') return true
        }
        return false
    }

    private fun buildStableHeader(artist: String, album: String): String {
        if (artist.isBlank() && album.isBlank()) return ""
        val hasPackedSep = artist.contains(" - ") || artist.contains(" — ") ||
            artist.contains(" / ") || artist.contains("｜") ||
            (artist.contains('-') && containsCjk(artist))
        return when {
            hasPackedSep -> artist
            album.isNotBlank() && artist.isNotBlank() && !album.equals(artist, ignoreCase = true) -> "$album · $artist"
            artist.isNotBlank() -> artist
            else -> album
        }
    }
}
