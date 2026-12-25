package com.dilink.floatinglyrics.lyrics

import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Local & USB drive .lrc lyrics scanner and matcher adapted from caoyao2024/byd-lyrics.
 * - Deduplicates via Os.stat inode keys (dev:ino).
 * - Persists lightweight JSON index in app filesDir.
 * - Auto-decodes UTF-16LE / UTF-16BE / UTF-8 / GB18030 files.
 */
object LocalLyricsLibrary {
    private const val INDEX_FILE = "local_lrc_index.json"
    private const val MAX_DEPTH = 5
    private const val MAX_FILES = 3000
    private const val MAX_FILE_BYTES = 2 * 1024 * 1024L

    private val PRUNE_DIRS = setOf("android", "dcim", "pictures", "movies", "alarms", "ringtones", "notifications", "lost+found")
    private val VERSION_KEYWORDS = listOf("live", "remix", "dj", "伴奏", "纯音乐", "翻唱", "cover", "acoustic", "现场")

    class ScanHandle {
        @Volatile
        var cancelled: Boolean = false
        fun cancel() {
            cancelled = true
        }
    }

    data class ScanProgress(
        val phase: String,
        val foundCount: Int
    )

    private data class IndexedEntry(
        val nameNoExt: String,
        val path: String
    )

    @Volatile
    private var cachedEntries: List<IndexedEntry>? = null

    private fun indexFile(context: Context): File =
        File(context.applicationContext.filesDir, INDEX_FILE)

    fun count(context: Context): Int {
        return loadEntries(context).size
    }

    fun scan(
        context: Context,
        handle: ScanHandle = ScanHandle(),
        onProgress: (ScanProgress) -> Unit = {}
    ): Int {
        val appCtx = context.applicationContext
        val dirs = candidateDirs(appCtx)
        val found = ArrayList<File>()
        val seenInodes = HashSet<String>()

        onProgress(ScanProgress("正在扫描车机存储与 U 盘目录…", 0))
        for (dir in dirs) {
            if (handle.cancelled || found.size >= MAX_FILES) break
            walk(dir, 0, found, seenInodes, handle, onProgress)
        }

        if (handle.cancelled) {
            return count(appCtx)
        }

        val entries = found.map { file ->
            IndexedEntry(
                nameNoExt = stripExt(file.name),
                path = file.absolutePath
            )
        }

        val arr = JSONArray()
        for (entry in entries) {
            arr.put(
                JSONObject().apply {
                    put("n", entry.nameNoExt)
                    put("p", entry.path)
                }
            )
        }
        saveJsonAtomic(appCtx, arr.toString())
        cachedEntries = entries
        onProgress(ScanProgress("扫描完成，已索引 ${entries.size} 个歌词文件", entries.size))
        return entries.size
    }

    fun find(context: Context, title: String, artist: String): String? {
        if (title.isBlank()) return null
        val entries = loadEntries(context)
        if (entries.isEmpty()) return null

        var bestScore = 0
        var bestPath: String? = null
        for (entry in entries) {
            val score = scoreFileName(entry.nameNoExt, title, artist)
            if (score > bestScore) {
                bestScore = score
                bestPath = entry.path
            }
        }
        if (bestScore < 60 || bestPath == null) return null

        val file = File(bestPath)
        if (!file.exists() || !file.canRead()) return null
        return readTextAutoEncoding(file)?.takeIf { LrcParser.isTimedLrc(it) }
    }

    fun normalizeForMatch(text: String): String {
        val lower = text.lowercase(Locale.ROOT)
        val sb = StringBuilder(lower.length)
        for (ch in lower) {
            if (Character.isLetterOrDigit(ch)) {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun scoreFileName(fileNameNoExt: String, title: String, artist: String): Int {
        val normFile = normalizeForMatch(fileNameNoExt)
        val normTitle = normalizeForMatch(title)
        if (normFile.isEmpty() || normTitle.isEmpty()) return 0

        val normArtist = normalizeForMatch(artist)
        var score: Int

        when {
            normFile == normTitle -> score = 80
            normArtist.isNotEmpty() && (normFile == normArtist + normTitle || normFile == normTitle + normArtist) -> score = 110
            normFile.contains(normTitle) && normArtist.isNotEmpty() && normFile.contains(normArtist) -> score = 95
            normFile.contains(normTitle) -> {
                val lenGap = (normFile.length - normTitle.length).coerceAtLeast(0)
                score = if (lenGap <= 4) 76 else 62
            }
            else -> return 0
        }

        val lowerFile = fileNameNoExt.lowercase(Locale.ROOT)
        val lowerTitle = title.lowercase(Locale.ROOT)
        for (kw in VERSION_KEYWORDS) {
            val inFile = lowerFile.contains(kw)
            val inTitle = lowerTitle.contains(kw)
            if (inFile && !inTitle) score -= 18
            else if (inFile && inTitle) score += 8
        }

        return score.coerceAtLeast(0)
    }

    private fun loadEntries(context: Context): List<IndexedEntry> {
        cachedEntries?.let { return it }
        val loaded = runCatching {
            val file = indexFile(context)
            if (!file.exists() || file.length() <= 0L) return@runCatching emptyList()
            val arr = JSONArray(file.readText(StandardCharsets.UTF_8))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val n = obj.optString("n", "")
                    val p = obj.optString("p", "")
                    if (n.isNotEmpty() && p.isNotEmpty()) add(IndexedEntry(n, p))
                }
            }
        }.getOrDefault(emptyList())
        cachedEntries = loaded
        return loaded
    }

    private fun candidateDirs(context: Context): List<File> {
        val paths = LinkedHashSet<String>()
        runCatching {
            val ext = Environment.getExternalStorageDirectory()
            if (ext != null) {
                val base = ext.absolutePath
                paths.add(base)
                listOf(
                    "Music", "music", "Download", "Downloads", "下载", "音乐",
                    "qqmusic", "qqmusic/song", "kgmusic", "kgmusic/download",
                    "netease/cloudmusic", "netease/cloudmusic/Music",
                    "kugou", "KuGou", "bydmusic", "byd", "Lyrics", "lyrics"
                ).forEach { sub -> paths.add("$base/$sub") }
            }
        }
        runCatching {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                arrayOf("_data"),
                null,
                null,
                null
            )?.use { c ->
                while (c.moveToNext() && paths.size < 400) {
                    val p = c.getString(0) ?: continue
                    val parent = File(p).parentFile
                    if (parent != null && parent.exists()) {
                        paths.add(parent.absolutePath)
                    }
                }
            }
        }
        runCatching {
            File("/storage").listFiles()?.forEach { f ->
                if (f != null && f.isDirectory && f.canRead()) {
                    val lower = f.name.lowercase(Locale.ROOT)
                    if (lower != "emulated" && lower != "self") {
                        paths.add(f.absolutePath)
                    }
                }
            }
        }

        val out = ArrayList<File>()
        val seenInodes = HashSet<String>()
        for (p in paths) {
            val dir = File(p)
            if (dir.isDirectory && dir.canRead() && seenInodes.add(inodeKey(dir))) {
                out.add(dir)
            }
        }
        return out
    }

    private fun walk(
        dir: File,
        depth: Int,
        out: MutableList<File>,
        seenInodes: MutableSet<String>,
        handle: ScanHandle,
        onProgress: (ScanProgress) -> Unit
    ) {
        if (depth > MAX_DEPTH || out.size >= MAX_FILES || handle.cancelled) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (out.size >= MAX_FILES || handle.cancelled) return
            if (child.isDirectory) {
                val lower = child.name.lowercase(Locale.ROOT)
                if (lower.startsWith(".") || lower in PRUNE_DIRS) continue
                walk(child, depth + 1, out, seenInodes, handle, onProgress)
            } else {
                val lower = child.name.lowercase(Locale.ROOT)
                if (lower.endsWith(".lrc") && child.length() in 1..MAX_FILE_BYTES) {
                    if (seenInodes.add(inodeKey(child))) {
                        out.add(child)
                        if (out.size % 50 == 0) {
                            onProgress(ScanProgress("正在扫描：${dir.name}", out.size))
                        }
                    }
                }
            }
        }
    }

    private fun inodeKey(file: File): String = runCatching {
        val st = Os.stat(file.absolutePath)
        "${st.st_dev}:${st.st_ino}"
    }.getOrDefault("p:${file.absolutePath}")

    private fun stripExt(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0) name.substring(0, dot) else name
    }

    private fun readTextAutoEncoding(file: File): String? = runCatching {
        val data = file.readBytes()
        if (data.size >= 2) {
            val b0 = data[0].toInt() and 0xFF
            val b1 = data[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) {
                return@runCatching String(data, 2, data.size - 2, StandardCharsets.UTF_16LE)
            }
            if (b0 == 0xFE && b1 == 0xFF) {
                return@runCatching String(data, 2, data.size - 2, StandardCharsets.UTF_16BE)
            }
        }
        val off = if (data.size >= 3 &&
            (data[0].toInt() and 0xFF) == 0xEF &&
            (data[1].toInt() and 0xFF) == 0xBB &&
            (data[2].toInt() and 0xFF) == 0xBF
        ) 3 else 0
        try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(data, off, data.size - off))
                .toString()
        } catch (_: CharacterCodingException) {
            String(data, off, data.size - off, Charset.forName("GB18030"))
        }
    }.getOrNull()

    private fun saveJsonAtomic(context: Context, json: String) {
        runCatching {
            val target = indexFile(context)
            val tmp = File(target.parentFile, "$INDEX_FILE.tmp")
            tmp.writeText(json, StandardCharsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(json, StandardCharsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
