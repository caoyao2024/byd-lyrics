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
        preferWordTimed: Boolean = false,
        forceRefresh: Boolean = false,
        onLog: (String) -> Unit
    ): List<LyricCandidate> = withContext(Dispatchers.IO) {
        val (title, artist) = LrcParser.normalizeTrackInfo(rawTitle, rawArtist)
        if (title.isBlank()) return@withContext emptyList()

        val results = mutableListOf<LyricCandidate>()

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
                LyricsConfig.SOURCE_KUGOU -> {
                    if (!forceRefresh) {
                        readCached(title, artist, BUCKET_KRC, durationMs, "酷狗逐字KRC(缓存)")?.let {
                            onLog("命中酷狗逐字 KRC 缓存: $title")
                            results.add(it)
                        }
                    }
                    if (allowOnline) {
                        runCatching {
                            val kugou = fetchFromKugou(title, artist, durationMs, preferKrc = true)
                            if (kugou.isNotEmpty()) {
                                onLog("指定酷狗 KRC 匹配到 ${kugou.size} 份歌词")
                                results.addAll(kugou)
                                kugou.firstOrNull()?.let { savePreferredToCache(title, artist, it.rawLrc) }
                            } else if (results.isEmpty()) {
                                onLog("指定酷狗 KRC 未匹配到: $title")
                            }
                            Unit
                        }.onFailure { onLog("酷狗 KRC 歌词源请求失败: ${it.message}") }
                    }
                }
                LyricsConfig.SOURCE_KUGOU_LRC -> if (allowOnline) {
                    runCatching {
                        val kugou = fetchFromKugou(title, artist, durationMs, preferKrc = false)
                        if (kugou.isNotEmpty()) {
                            onLog("指定酷狗普通 LRC 匹配到 ${kugou.size} 份歌词")
                            results.addAll(kugou)
                        } else {
                            onLog("指定酷狗普通 LRC 未匹配到: $title")
                        }
                    }.onFailure { onLog("酷狗普通 LRC 请求失败: ${it.message}") }
                }
                LyricsConfig.SOURCE_NETEASE -> {
                    if (!forceRefresh) {
                        readCached(title, artist, BUCKET_YRC, durationMs, "网易云逐字YRC(缓存)")?.let {
                            onLog("命中网易云逐字 YRC 缓存: $title")
                            results.add(it)
                        }
                    }
                    if (allowOnline) {
                        runCatching {
                            val netease = fetchFromNetease(title, artist, durationMs)
                            if (netease.isNotEmpty()) {
                                onLog("指定网易云源匹配到 ${netease.size} 份歌词")
                                results.addAll(netease)
                                netease.firstOrNull()?.let { savePreferredToCache(title, artist, it.rawLrc) }
                            } else if (results.isEmpty()) {
                                onLog("指定网易云源未匹配到: $title")
                            }
                            Unit
                        }.onFailure { onLog("网易云歌词源请求失败: ${it.message}") }
                    }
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
            }
            return@withContext results.distinctBy { it.rawLrc.take(120) }
        }

        // === SOURCE_AUTO ===
        if (preferWordTimed) {
            // KTV ON: prioritize word-timed caches & APIs (Kugou KRC -> NetEase YRC)
            if (!forceRefresh) {
                readCached(title, artist, BUCKET_KRC, durationMs, "酷狗逐字KRC(缓存)")?.let {
                    onLog("命中酷狗逐字 KRC 缓存: $title")
                    results.add(it)
                }
                if (results.isEmpty()) {
                    readCached(title, artist, BUCKET_YRC, durationMs, "网易云逐字YRC(缓存)")?.let {
                        onLog("命中网易云逐字 YRC 缓存: $title")
                        results.add(it)
                    }
                }
            }
            if (results.isEmpty() && allowOnline) {
                runCatching {
                    val kugou = fetchFromKugou(title, artist, durationMs, preferKrc = true)
                    if (kugou.isNotEmpty()) {
                        onLog("自动模式酷狗 KRC 匹配到 ${kugou.size} 份歌词")
                        results.addAll(kugou)
                    }
                }.onFailure { onLog("酷狗 KRC 请求失败: ${it.message}") }

                val hasWordTimedHit = results.any { LrcParser.parse(it.rawLrc).hasWordTimings }
                if (!hasWordTimedHit) {
                    runCatching {
                        val netease = fetchFromNetease(title, artist, durationMs)
                        if (netease.isNotEmpty()) {
                            onLog("自动模式网易云 YRC 匹配到 ${netease.size} 份歌词")
                            results.addAll(netease)
                        }
                    }.onFailure { onLog("网易云歌词源请求失败: ${it.message}") }
                }
            }
            // Move any true word-timed hits (KRC/YRC) to the front
            results.sortByDescending { if (LrcParser.parse(it.rawLrc).hasWordTimings) 1 else 0 }
            if (results.isNotEmpty()) {
                val deduped = results.distinctBy { it.rawLrc.take(120) }
                deduped.firstOrNull()?.takeIf { !it.source.contains("缓存") }?.let {
                    savePreferredToCache(title, artist, it.rawLrc)
                }
                return@withContext deduped
            }
        }

        // Standard / fallback path: offline cache -> local/USB .lrc -> online sources
        if (!forceRefresh) {
            (readCached(title, artist, BUCKET_KRC, durationMs, "酷狗逐字KRC(缓存)")
                ?: readCached(title, artist, BUCKET_YRC, durationMs, "网易云逐字YRC(缓存)")
                ?: readCached(title, artist, BUCKET_LRC, durationMs, "本地LRC缓存"))?.let {
                onLog("命中本地缓存歌词: $title")
                results.add(it)
            }
        }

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
            return@withContext results.distinctBy { it.rawLrc.take(120) }
        }

        // Online priority in Auto mode: Kugou (KRC/LRC) -> LRC.CX -> NetEase -> LRCLIB
        runCatching {
            val kugou = fetchFromKugou(title, artist, durationMs, preferKrc = true)
            if (kugou.isNotEmpty()) {
                onLog("酷狗源匹配到 ${kugou.size} 份歌词")
                results.addAll(kugou)
            }
        }.onFailure { onLog("酷狗歌词源请求失败: ${it.message}") }

        runCatching {
            val lrccx = fetchFromLrcCx(title, artist, durationMs)
            if (lrccx != null) {
                onLog("LRC.CX 源匹配成功: $title")
                results.add(lrccx)
            }
        }.onFailure { onLog("LRC.CX 歌词源请求失败: ${it.message}") }

        runCatching {
            val netease = fetchFromNetease(title, artist, durationMs)
            if (netease.isNotEmpty()) {
                onLog("网易云源匹配到 ${netease.size} 份歌词")
                results.addAll(netease)
            }
        }.onFailure { onLog("网易云歌词源请求失败: ${it.message}") }

        if (results.isEmpty()) {
            runCatching {
                val lrclib = fetchFromLrclib(title, artist, durationMs)
                if (lrclib.isNotEmpty()) {
                    onLog("LRCLIB 源匹配到 ${lrclib.size} 份歌词")
                    results.addAll(lrclib)
                }
            }.onFailure { onLog("LRCLIB 歌词源请求失败: ${it.message}") }
        }

        val deduped = results.distinctBy { it.rawLrc.take(120) }
        val firstOnline = deduped.firstOrNull {
            !it.source.contains("缓存") && it.source != "本地/U盘 .lrc 库"
        }
        if (firstOnline != null) {
            savePreferredToCache(title, artist, firstOnline.rawLrc)
        }
        deduped
    }

    fun savePreferredToCache(rawTitle: String, rawArtist: String, rawLrc: String) {
        val (title, artist) = LrcParser.normalizeTrackInfo(rawTitle, rawArtist)
        if (title.isBlank() || rawLrc.isBlank()) return
        val bucket = detectBucket(rawLrc)
        val cacheFile = File(cacheDir, "${bucket}_${buildCacheKey(title, artist)}.lrc")
        runCatching { cacheFile.writeText(rawLrc) }
    }

    private fun readCached(
        title: String,
        artist: String,
        bucket: String,
        durationMs: Long,
        sourceLabel: String
    ): LyricCandidate? {
        val bucketFile = File(cacheDir, "${bucket}_${buildCacheKey(title, artist)}.lrc")
        val targetFile = when {
            bucketFile.exists() -> bucketFile
            bucket == BUCKET_LRC -> File(cacheDir, "${buildCacheKey(title, artist)}.lrc").takeIf { it.exists() }
            else -> null
        } ?: return null
        val cachedText = runCatching { targetFile.readText() }.getOrNull() ?: return null
        val parsed = LrcParser.parse(cachedText)
        if (bucket == BUCKET_KRC || bucket == BUCKET_YRC) {
            if (!parsed.hasWordTimings) return null
        }
        if (!LrcParser.isQualityAcceptable(parsed.lines, title, durationMs, checkDuration = false)) {
            return null
        }
        return LyricCandidate(sourceLabel, title, artist, cachedText)
    }

    private fun detectBucket(raw: String): String {
        val hasAngle = raw.contains('<') && raw.contains(',')
        val hasParen = raw.contains('(') && raw.contains(',')
        val parsed = LrcParser.parse(raw)
        return when {
            parsed.hasWordTimings && hasAngle -> BUCKET_KRC
            parsed.hasWordTimings && hasParen -> BUCKET_YRC
            else -> BUCKET_LRC
        }
    }

    companion object {
        private const val BUCKET_KRC = "krc"
        private const val BUCKET_YRC = "yrc"
        private const val BUCKET_LRC = "lrc"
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

    private fun fetchFromKugou(
        title: String,
        artist: String,
        durationMs: Long,
        preferKrc: Boolean = true
    ): List<LyricCandidate> {
        val keyword = URLEncoder.encode(if (artist.isNotBlank()) "$artist-$title" else title, "UTF-8")
        val dur = if (durationMs > 10_000L) durationMs else 240_000L
        val searchUrl = "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=$keyword&duration=$dur"
        val body = httpGet(searchUrl, mapOf("User-Agent" to "Mozilla/5.0")) ?: return emptyList()
        val arr = JSONObject(body).optJSONArray("candidates") ?: return emptyList()

        val normTitle = title.trim().lowercase()
        val normArtist = artist.trim().lowercase()
        val scoredItems = mutableListOf<Pair<Double, JSONObject>>()
        for (i in 0 until minOf(arr.length(), 10)) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optString("id", "")
            val accessKey = item.optString("accesskey", "")
            if (id.isBlank() || accessKey.isBlank()) continue
            var score = item.optDouble("score", 0.0) * 0.35
            val itemSong = item.optString("song", "").trim().lowercase()
            val itemSinger = item.optString("singer", "").trim().lowercase()
            val itemDur = item.optLong("duration", 0L)
            if (normTitle.isNotBlank() && itemSong.isNotBlank()) {
                score += when {
                    itemSong == normTitle -> 45.0
                    itemSong.contains(normTitle) || normTitle.contains(itemSong) -> 22.0
                    else -> -10.0
                }
            }
            if (normArtist.isNotBlank() && itemSinger.isNotBlank()) {
                score += when {
                    itemSinger == normArtist -> 30.0
                    itemSinger.contains(normArtist) || normArtist.contains(itemSinger) -> 18.0
                    else -> -8.0
                }
            }
            if (durationMs > 10_000L && itemDur > 10_000L) {
                val diffMs = kotlin.math.abs(itemDur - durationMs)
                score += when {
                    diffMs <= 1_500L -> 55.0
                    diffMs <= 4_000L -> 30.0
                    diffMs <= 8_000L -> 10.0
                    diffMs > 18_000L -> -35.0
                    else -> 0.0
                }
            }
            scoredItems.add(score to item)
        }
        scoredItems.sortByDescending { it.first }

        val candidates = mutableListOf<LyricCandidate>()
        for ((_, item) in scoredItems.take(3)) {
            val id = item.optString("id", "")
            val accessKey = item.optString("accesskey", "")
            val matchedSong = item.optString("song", title)
            val matchedSinger = item.optString("singer", artist)

            var krcAdded = false
            if (preferKrc) {
                val krcUrl = "https://lyrics.kugou.com/download?ver=1&client=pc&id=$id&accesskey=$accessKey&fmt=krc&charset=utf8"
                val krcBody = httpGet(krcUrl, mapOf("User-Agent" to "Mozilla/5.0"))
                val encodedKrc = krcBody?.let { runCatching { JSONObject(it).optString("content", "") }.getOrNull() }.orEmpty()
                if (encodedKrc.isNotBlank()) {
                    val rawBytes = runCatching { Base64.decode(encodedKrc, Base64.DEFAULT) }.getOrNull()
                    val decodedKrc = rawBytes?.let { LrcParser.decodeKrcBytes(it) }
                    if (!decodedKrc.isNullOrBlank()) {
                        val parsedKrc = LrcParser.parse(decodedKrc)
                        if (parsedKrc.hasWordTimings &&
                            LrcParser.isQualityAcceptable(parsedKrc.lines, title, durationMs, checkDuration = true)
                        ) {
                            candidates.add(LyricCandidate("酷狗逐字KRC", matchedSong, matchedSinger, decodedKrc))
                            krcAdded = true
                        }
                    }
                }
            }
            if (krcAdded) continue

            val lrcUrl = "https://lyrics.kugou.com/download?ver=1&client=pc&id=$id&accesskey=$accessKey&fmt=lrc&charset=utf8"
            val lrcBody = httpGet(lrcUrl, mapOf("User-Agent" to "Mozilla/5.0")) ?: continue
            val encodedLrc = runCatching { JSONObject(lrcBody).optString("content", "") }.getOrNull().orEmpty()
            if (encodedLrc.isBlank()) continue
            val decodedLrc = runCatching {
                String(Base64.decode(encodedLrc, Base64.DEFAULT), Charsets.UTF_8)
            }.getOrNull().orEmpty()
            val parsedLrc = LrcParser.parse(decodedLrc)
            if (decodedLrc.isNotBlank() &&
                LrcParser.isQualityAcceptable(parsedLrc.lines, title, durationMs, checkDuration = true)
            ) {
                candidates.add(LyricCandidate("酷狗普通LRC", matchedSong, matchedSinger, decodedLrc))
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
