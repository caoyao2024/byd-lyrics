package com.dilink.floatinglyrics.lyrics

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

import com.dilink.floatinglyrics.data.LyricsConfig

data class LyricCandidate(
    val source: String,
    val matchedTitle: String,
    val matchedArtist: String,
    val rawLrc: String
)

class LyricsFetcher(context: Context) {
    private val appContext = context.applicationContext
    private val cacheDir = File(appContext.filesDir, "lyrics_cache").apply {
        if (!exists()) mkdirs()
    }

    suspend fun fetchCandidates(
        rawTitle: String,
        rawArtist: String,
        durationMs: Long,
        allowOnline: Boolean,
        preferredSource: Int = LyricsConfig.SOURCE_AUTO,
        onLog: (String) -> Unit
    ): List<LyricCandidate> = withContext(Dispatchers.IO) {
        val (title, artist) = LrcParser.normalizeTrackInfo(rawTitle, rawArtist)
        if (title.isBlank()) return@withContext emptyList()

        val results = mutableListOf<LyricCandidate>()
        val cacheKey = buildCacheKey(title, artist)
        val cachedFile = File(cacheDir, "$cacheKey.lrc")

        // When user explicitly chose a specific source, query that exact source directly
        if (preferredSource != LyricsConfig.SOURCE_AUTO && preferredSource != LyricsConfig.SOURCE_EMBEDDED) {
            when (preferredSource) {
                LyricsConfig.SOURCE_LOCAL -> {
                    runCatching {
                        val localRaw = LocalLyricsLibrary.find(appContext, rawTitle, rawArtist)
                            ?: LocalLyricsLibrary.find(appContext, title, artist)
                        if (!localRaw.isNullOrBlank()) {
                            val parsed = LrcParser.parse(localRaw)
                            if (LrcParser.isQualityAcceptable(parsed.lines, title, durationMs, checkDuration = true)) {
                                onLog("指定本地/U盘 .lrc 命中: $title")
                                results.add(LyricCandidate("本地/U盘 .lrc 库", title, artist, localRaw))
                            }
                        } else {
                            onLog("本地/U盘 .lrc 库未找到: $title")
                        }
                    }
                }
                LyricsConfig.SOURCE_NETEASE -> if (allowOnline) {
                    runCatching {
                        val netease = fetchFromNetease(title, artist, durationMs)
                        if (netease.isNotEmpty()) {
                            onLog("指定网易云源匹配到 ${netease.size} 份歌词")
                            results.addAll(netease)
                        } else {
                            onLog("指定网易云源未匹配到: $title")
                        }
                    }.onFailure { onLog("网易云歌词源请求失败: ${it.message}") }
                }
                LyricsConfig.SOURCE_LRCCX -> if (allowOnline) {
                    runCatching {
                        val lrccx = fetchFromLrcCx(title, artist, durationMs)
                        if (lrccx != null) {
                            onLog("指定 LRC.CX 源匹配成功: $title")
                            results.add(lrccx)
                        } else {
                            onLog("指定 LRC.CX 源未匹配到: $title")
                        }
                    }.onFailure { onLog("LRC.CX 歌词源请求失败: ${it.message}") }
                }
                LyricsConfig.SOURCE_LRCLIB -> if (allowOnline) {
                    runCatching {
                        val lrclib = fetchFromLrclib(title, artist, durationMs)
                        if (lrclib.isNotEmpty()) {
                            onLog("指定 LRCLIB 源匹配到 ${lrclib.size} 份歌词")
                            results.addAll(lrclib)
                        } else {
                            onLog("指定 LRCLIB 源未匹配到: $title")
                        }
                    }.onFailure { onLog("LRCLIB 歌词源请求失败: ${it.message}") }
                }
                LyricsConfig.SOURCE_KUGOU -> if (allowOnline) {
                    runCatching {
                        val kugou = fetchFromKugou(title, artist, durationMs)
                        if (kugou.isNotEmpty()) {
                            onLog("指定酷狗源匹配到 ${kugou.size} 份歌词")
                            results.addAll(kugou)
                        } else {
                            onLog("指定酷狗源未匹配到: $title")
                        }
                    }.onFailure { onLog("酷狗歌词源请求失败: ${it.message}") }
                }
            }
            return@withContext results.distinctBy { it.rawLrc.take(120) }
        }

        // 1. Check local persistent cache first (works 100% offline on BYD SIM)
        if (cachedFile.exists()) {
            val cachedText = runCatching { cachedFile.readText() }.getOrNull()
            val parsed = LrcParser.parse(cachedText)
            if (!cachedText.isNullOrBlank() &&
                LrcParser.isQualityAcceptable(parsed.lines, title, durationMs, checkDuration = false)
            ) {
                onLog("命中本地缓存歌词: $title")
                results.add(LyricCandidate("本地LRC缓存", title, artist, cachedText))
            }
        }

        // 2. Check local / USB .lrc library if scanned
        if (LocalLyricsLibrary.count(appContext) > 0) {
            runCatching {
                val localRaw = LocalLyricsLibrary.find(appContext, rawTitle, rawArtist)
                    ?: LocalLyricsLibrary.find(appContext, title, artist)
                if (!localRaw.isNullOrBlank()) {
                    val parsed = LrcParser.parse(localRaw)
                    if (LrcParser.isQualityAcceptable(parsed.lines, title, durationMs, checkDuration = true)) {
                        onLog("命中本地/U盘 .lrc 歌词库: $title")
                        results.add(LyricCandidate("本地/U盘 .lrc 库", title, artist, localRaw))
                    }
                }
            }
        }

        if (!allowOnline) {
            return@withContext results
        }

        // 3. Fast LRC.CX endpoint (from caoyao2024/byd-lyrics)
        runCatching {
            val lrccx = fetchFromLrcCx(title, artist, durationMs)
            if (lrccx != null) {
                onLog("LRC.CX 源匹配成功: $title")
                results.add(lrccx)
            }
        }.onFailure {
            onLog("LRC.CX 歌词源请求失败: ${it.message}")
        }

        // 4. NetEase Cloud Music public lyric API (YRC word-by-word + standard LRC)
        runCatching {
            val netease = fetchFromNetease(title, artist, durationMs)
            if (netease.isNotEmpty()) {
                onLog("网易云源匹配到 ${netease.size} 份歌词")
                results.addAll(netease)
            }
        }.onFailure {
            onLog("网易云歌词源请求失败: ${it.message}")
        }

        // 5. LRCLIB open synced lyrics API (reliable global + Chinese synced LRC)
        runCatching {
            val lrclib = fetchFromLrclib(title, artist, durationMs)
            if (lrclib.isNotEmpty()) {
                onLog("LRCLIB 源匹配到 ${lrclib.size} 份歌词")
                results.addAll(lrclib)
            }
        }.onFailure {
            onLog("LRCLIB 歌词源请求失败: ${it.message}")
        }

        // 6. Kugou public lyric API as secondary Chinese fallback if nothing found yet
        if (results.isEmpty()) {
            runCatching {
                val kugou = fetchFromKugou(title, artist, durationMs)
                if (kugou.isNotEmpty()) {
                    onLog("酷狗源匹配到 ${kugou.size} 份歌词")
                    results.addAll(kugou)
                }
            }.onFailure {
                onLog("酷狗歌词源请求失败: ${it.message}")
            }
        }

        // Deduplicate by content prefix and persist best online hit to local offline cache
        val deduped = results.distinctBy { it.rawLrc.take(120) }
        val firstOnline = deduped.firstOrNull {
            it.source != "本地LRC缓存" && it.source != "本地/U盘 .lrc 库"
        }
        if (firstOnline != null && !cachedFile.exists()) {
            runCatching { cachedFile.writeText(firstOnline.rawLrc) }
        }
        deduped
    }

    fun savePreferredToCache(rawTitle: String, rawArtist: String, rawLrc: String) {
        val (title, artist) = LrcParser.normalizeTrackInfo(rawTitle, rawArtist)
        if (title.isBlank() || rawLrc.isBlank()) return
        val cacheFile = File(cacheDir, "${buildCacheKey(title, artist)}.lrc")
        runCatching { cacheFile.writeText(rawLrc) }
    }

    private fun fetchFromLrcCx(title: String, artist: String, durationMs: Long): LyricCandidate? {
        val encodedTitle = URLEncoder.encode(title.trim(), "UTF-8")
        val encodedArtist = URLEncoder.encode(artist.trim(), "UTF-8")
        val url = "https://api.lrc.cx/lyrics?title=$encodedTitle&artist=$encodedArtist"
        val body = httpGet(
            url,
            mapOf(
                "Accept" to "text/plain",
                "User-Agent" to "BydFloatingLyrics/2.0 (Android)"
            )
        ) ?: return null
        val parsed = LrcParser.parse(body)
        if (!LrcParser.isQualityAcceptable(parsed.lines, title, durationMs, checkDuration = true)) {
            return null
        }
        return LyricCandidate("LRC.CX 在线歌词", title, artist, body)
    }

    private fun fetchFromNetease(title: String, artist: String, durationMs: Long): List<LyricCandidate> {
        val keyword = if (artist.isNotBlank()) "$title $artist" else title
        val encoded = URLEncoder.encode(keyword, "UTF-8")
        val searchUrl = "https://music.163.com/api/search/get/web?s=$encoded&type=1&limit=4&offset=0"
        val searchBody = httpGet(
            searchUrl,
            mapOf(
                "Referer" to "https://music.163.com/",
                "User-Agent" to "Mozilla/5.0 (Linux; Android 14; BYD DiLink)"
            )
        ) ?: return emptyList()

        val songs = JSONObject(searchBody)
            .optJSONObject("result")
            ?.optJSONArray("songs") ?: return emptyList()

        val candidates = mutableListOf<LyricCandidate>()
        for (i in 0 until minOf(songs.length(), 3)) {
            val song = songs.optJSONObject(i) ?: continue
            val id = song.optLong("id", 0L)
            if (id <= 0L) continue
            val matchedName = song.optString("name", title)
            val matchedArtist = song.optJSONArray("artists")
                ?.optJSONObject(0)
                ?.optString("name", artist)
                ?: artist

            val lyricUrl = "https://music.163.com/api/song/lyric/new?id=$id&lv=1&kv=1&tv=-1&yv=1"
            val lyricBody = httpGet(
                lyricUrl,
                mapOf(
                    "Referer" to "https://music.163.com/",
                    "User-Agent" to "Mozilla/5.0 (Linux; Android 14; BYD DiLink)"
                )
            ) ?: httpGet(
                "https://music.163.com/api/song/lyric?id=$id&lv=1&kv=1&tv=-1",
                mapOf(
                    "Referer" to "https://music.163.com/",
                    "User-Agent" to "Mozilla/5.0 (Linux; Android 14; BYD DiLink)"
                )
            ) ?: continue

            val jsonObj = JSONObject(lyricBody)
            val yrc = jsonObj.optJSONObject("yrc")?.optString("lyric", "").orEmpty()
            if (yrc.isNotBlank()) {
                val parsedYrc = LrcParser.parse(yrc)
                if (parsedYrc.hasWordTimings &&
                    LrcParser.isQualityAcceptable(parsedYrc.lines, title, durationMs, checkDuration = true)
                ) {
                    candidates.add(LyricCandidate("网易云逐字KTV", matchedName, matchedArtist, yrc))
                    continue
                }
            }

            val lrc = jsonObj
                .optJSONObject("lrc")
                ?.optString("lyric", "")
                .orEmpty()

            val parsed = LrcParser.parse(lrc)
            if (lrc.isNotBlank() &&
                LrcParser.isQualityAcceptable(parsed.lines, title, durationMs, checkDuration = true)
            ) {
                candidates.add(LyricCandidate("网易云在线歌词", matchedName, matchedArtist, lrc))
            }
        }
        return candidates
    }

    private fun fetchFromLrclib(title: String, artist: String, durationMs: Long): List<LyricCandidate> {
        val candidates = mutableListOf<LyricCandidate>()

        if (artist.isNotBlank()) {
            val t = URLEncoder.encode(title, "UTF-8")
            val a = URLEncoder.encode(artist, "UTF-8")
            val durPart = if (durationMs > 10_000L) "&duration=${durationMs / 1000L}" else ""
            val getUrl = "https://lrclib.net/api/get?track_name=$t&artist_name=$a$durPart"
            val body = httpGet(getUrl, mapOf("User-Agent" to "BydFloatingLyrics/2.0 (Android)"))
            if (!body.isNullOrBlank()) {
                val obj = JSONObject(body)
                val synced = obj.optString("syncedLyrics", "")
                val parsed = LrcParser.parse(synced)
                if (synced.isNotBlank() &&
                    LrcParser.isQualityAcceptable(parsed.lines, title, durationMs, checkDuration = true)
                ) {
                    candidates.add(
                        LyricCandidate(
                            "LRCLIB 同步歌词",
                            obj.optString("trackName", title),
                            obj.optString("artistName", artist),
                            synced
                        )
                    )
                }
            }
        }

        if (candidates.isEmpty()) {
            val q = URLEncoder.encode(if (artist.isNotBlank()) "$title $artist" else title, "UTF-8")
            val searchUrl = "https://lrclib.net/api/search?q=$q"
            val body = httpGet(searchUrl, mapOf("User-Agent" to "BydFloatingLyrics/2.0 (Android)"))
            if (!body.isNullOrBlank()) {
                val arr = JSONArray(body)
                for (i in 0 until minOf(arr.length(), 3)) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val synced = obj.optString("syncedLyrics", "")
                    val parsed = LrcParser.parse(synced)
                    if (synced.isNotBlank() &&
                        LrcParser.isQualityAcceptable(parsed.lines, title, durationMs, checkDuration = true)
                    ) {
                        candidates.add(
                            LyricCandidate(
                                "LRCLIB 同步歌词",
                                obj.optString("trackName", title),
                                obj.optString("artistName", artist),
                                synced
                            )
                        )
                    }
                }
            }
        }
        return candidates
    }

    private fun fetchFromKugou(title: String, artist: String, durationMs: Long): List<LyricCandidate> {
        val keyword = URLEncoder.encode(if (artist.isNotBlank()) "$artist-$title" else title, "UTF-8")
        val dur = if (durationMs > 10_000L) durationMs else 240_000L
        val searchUrl = "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=$keyword&duration=$dur"
        val body = httpGet(searchUrl, mapOf("User-Agent" to "Mozilla/5.0")) ?: return emptyList()
        val arr = JSONObject(body).optJSONArray("candidates") ?: return emptyList()

        val candidates = mutableListOf<LyricCandidate>()
        for (i in 0 until minOf(arr.length(), 2)) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id", "")
            val accessKey = item.optString("accesskey", "")
            if (id.isBlank() || accessKey.isBlank()) continue
            val dlUrl = "https://lyrics.kugou.com/download?ver=1&client=pc&id=$id&accesskey=$accessKey&fmt=lrc&charset=utf8"
            val dlBody = httpGet(dlUrl, mapOf("User-Agent" to "Mozilla/5.0")) ?: continue
            val encodedContent = JSONObject(dlBody).optString("content", "")
            if (encodedContent.isBlank()) continue
            val decoded = String(Base64.decode(encodedContent, Base64.DEFAULT), Charsets.UTF_8)
            val parsed = LrcParser.parse(decoded)
            if (LrcParser.isQualityAcceptable(parsed.lines, title, durationMs, checkDuration = true)) {
                candidates.add(
                    LyricCandidate(
                        "酷狗在线歌词",
                        item.optString("song", title),
                        item.optString("singer", artist),
                        decoded
                    )
                )
            }
        }
        return candidates
    }

    private fun httpGet(urlStr: String, headers: Map<String, String> = emptyMap()): String? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4500
            readTimeout = 4500
            instanceFollowRedirects = true
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun buildCacheKey(title: String, artist: String): String {
        val raw = "${title.lowercase()}|${artist.lowercase()}"
        val digest = MessageDigest.getInstance("MD5").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
