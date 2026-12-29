package com.dilink.floatinglyrics.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserTest {

    @Test
    fun parseStandardAndMultiTimestampLrc() {
        val raw = """
            [ti:晴天]
            [ar:周杰伦]
            [offset:200]
            [00:10.00][01:20.50]故事的小黄花
            [00:14.25]从出生那年就飘着
            [00:18.500]童年的荡秋千<00:19.10>随记忆一直晃到现在
        """.trimIndent()

        val parsed = LrcParser.parse(raw, "TestSource")
        assertEquals(200L, parsed.offsetMs)
        assertEquals(4, parsed.lines.size)
        assertEquals(10_000L, parsed.lines[0].timeMs)
        assertEquals("故事的小黄花", parsed.lines[0].text)
        assertEquals(14_250L, parsed.lines[1].timeMs)
        assertEquals("童年的荡秋千随记忆一直晃到现在", parsed.lines[2].text)
        assertEquals(80_500L, parsed.lines[3].timeMs)
        assertEquals("故事的小黄花", parsed.lines[3].text)

        val (line1, line2) = parsed.getDisplayLines(14_100L) // +200ms offset -> 14_300ms
        assertEquals("从出生那年就飘着", line1)
        assertEquals("童年的荡秋千随记忆一直晃到现在", line2)
    }

    @Test
    fun parseKugouEmbeddedEscapedAndPackedLrc() {
        val kugouRaw = "[00:01.20]第一句歌词\\n[00:05:50]第二句歌词[00:10,250]第三句歌词"
        assertTrue(LrcParser.isTimedLrc(kugouRaw))
        assertFalse(LrcParser.isTimedLrc("这是一句没有时间戳的实时歌词"))

        val parsed = LrcParser.parse(kugouRaw, "直通LRC")
        assertEquals(3, parsed.lines.size)
        assertEquals(1_200L, parsed.lines[0].timeMs)
        assertEquals("第一句歌词", parsed.lines[0].text)
        assertEquals(5_500L, parsed.lines[1].timeMs)
        assertEquals("第二句歌词", parsed.lines[1].text)
        assertEquals(10_250L, parsed.lines[2].timeMs)
        assertEquals("第三句歌词", parsed.lines[2].text)

        val (cur, nxt) = parsed.getDisplayLines(6_000L)
        assertEquals("第二句歌词", cur)
        assertEquals("第三句歌词", nxt)
    }

    @Test
    fun parseJsonTimedLyricsPayload() {
        val jsonRaw = """
            [
              {"time": 1000, "text": "第一句 \"JSON\" 歌词"},
              {"startTime": "4500", "content": "第二句歌词"}
            ]
        """.trimIndent()
        assertTrue(LrcParser.isTimedLrc(jsonRaw))

        val parsed = LrcParser.parse(jsonRaw, "JSON源")
        assertEquals(2, parsed.lines.size)
        assertEquals(1_000L, parsed.lines[0].timeMs)
        assertEquals("第一句 \"JSON\" 歌词", parsed.lines[0].text)
        assertEquals(4_500L, parsed.lines[1].timeMs)
        assertEquals("第二句歌词", parsed.lines[1].text)
    }

    @Test
    fun qualityGuardAcceptsValidAndRejectsGarbledOrWrongDuration() {
        val valid = listOf(
            LyricLine(10_000L, "故事的小黄花"),
            LyricLine(190_000L, "刮风这天我试过握着你手")
        )
        assertTrue(LrcParser.isQualityAcceptable(valid, "晴天", 240_000L, checkDuration = true))

        val garbled = listOf(LyricLine(1_000L, "乱码\uFFFD内容"))
        assertFalse(LrcParser.isQualityAcceptable(garbled, "晴天", 240_000L, checkDuration = false))

        // Duration sanity: song is 240s, last lyric at 400s (> 120%) -> rejected when checkDuration = true
        val tooLong = listOf(LyricLine(10_000L, "测试"), LyricLine(400_000L, "尾句"))
        assertFalse(LrcParser.isQualityAcceptable(tooLong, "测试", 240_000L, checkDuration = true))
        assertTrue(LrcParser.isQualityAcceptable(tooLong, "测试", 240_000L, checkDuration = false))

        // Duration sanity: song is 240s, last lyric at 65s (< 35% and > 60s) -> rejected
        val tooShort = listOf(LyricLine(10_000L, "测试"), LyricLine(65_000L, "尾句"))
        assertFalse(LrcParser.isQualityAcceptable(tooShort, "测试", 240_000L, checkDuration = true))
    }

    @Test
    fun normalizeNoisyCarTrackNames() {
        val (t1, a1) = LrcParser.normalizeTrackInfo("周杰伦 - 稻香.flac", "<unknown>")
        assertEquals("稻香", t1)
        assertEquals("周杰伦", a1)

        val (t2, a2) = LrcParser.normalizeTrackInfo("青花瓷 (Live) - 周杰伦", "周杰伦")
        assertEquals("青花瓷", t2)
        assertEquals("周杰伦", a2)

        val (t3, a3) = LrcParser.normalizeTrackInfo("七里香.mp3", "周杰伦/方文山")
        assertEquals("七里香", t3)
        assertEquals("周杰伦", a3)
        assertTrue(t3.isNotBlank())
    }

    @Test
    fun predictiveLeadTimeTriggersEarlyAndClampsRapidLines() {
        val raw = """
            [00:10.00]第一句
            [00:14.00]第二句
            [00:14.60]快速第三句
        """.trimIndent()
        val parsed = LrcParser.parse(raw)

        // With 370ms lead time, 13.70s (>= 14.00s - 0.37s) pre-triggers line index 1 ("第二句")
        assertEquals(0, parsed.findActiveIndex(13_500L, 0L, 370L))
        assertEquals(1, parsed.findActiveIndex(13_700L, 0L, 370L))

        // Rapid 600ms line (14.00s -> 14.60s) clamps lead time to 35% = 210ms (14.39s), so 14.30s still holds line 1
        assertEquals(1, parsed.findActiveIndex(14_300L, 0L, 370L))
        assertEquals(2, parsed.findActiveIndex(14_420L, 0L, 370L))
    }

    @Test
    fun filtersEmptyJsonBracketsAndNoisePlaceholders() {
        assertTrue(LrcParser.isEmptyOrNoisePlaceholder("[]"))
        assertTrue(LrcParser.isEmptyOrNoisePlaceholder(" [ ] "))
        assertTrue(LrcParser.isEmptyOrNoisePlaceholder("{}"))
        assertTrue(LrcParser.isEmptyOrNoisePlaceholder("null"))
        assertTrue(LrcParser.isEmptyOrNoisePlaceholder("【】"))
        assertFalse(LrcParser.isEmptyOrNoisePlaceholder("故事的小黄花"))

        assertFalse(LrcParser.isTimedLrc("[]"))
        assertTrue(LrcParser.parse("[]").isEmpty)

        val lrcWithEmptyBrackets = """
            [00:01.00][]
            [00:03.00]正常第一句
            [00:06.00]  [ ]  
            [00:09.00]正常第二句
        """.trimIndent()
        val parsed = LrcParser.parse(lrcWithEmptyBrackets)
        assertEquals(2, parsed.lines.size)
        assertEquals("正常第一句", parsed.lines[0].text)
        assertEquals("正常第二句", parsed.lines[1].text)
    }

    @Test
    fun parsesNeteaseYrcWordByWordAndComputesExactKaraokeProgress() {
        val yrc = """
            {"t":0,"c":[{"tx":"作词: "},{"tx":"方文山"}]}
            [10000,2000](10000,500,0)故(10500,500,0)事(11000,500,0)的(11500,500,0)花
            [13000,2000](13000,1000,0)飘(14000,1000,0)着
        """.trimIndent()

        assertTrue(LrcParser.isTimedLrc(yrc))
        val parsed = LrcParser.parse(yrc, "网易云逐字KTV")
        assertTrue(parsed.hasWordTimings)
        assertEquals(2, parsed.lines.size)
        assertEquals("故事的花", parsed.lines[0].text)
        assertEquals(4, parsed.lines[0].words.size)

        val (pStart, isWord0) = parsed.computeKaraokeProgress(10_000L)
        assertTrue(isWord0)
        assertEquals(0.0f, pStart, 0.01f)

        val (pMid, isWordMid) = parsed.computeKaraokeProgress(11_000L)
        assertTrue(isWordMid)
        assertEquals(0.5f, pMid, 0.01f)

        val (pEnd, isWordEnd) = parsed.computeKaraokeProgress(12_100L)
        assertTrue(isWordEnd)
        assertEquals(1.0f, pEnd, 0.01f)
    }

    @Test
    fun computesSmoothLineSweepFallbackForStandardLrc() {
        val raw = """
            [00:10.00]第一句歌词
            [00:14.00]第二句歌词
        """.trimIndent()
        val parsed = LrcParser.parse(raw)
        assertFalse(parsed.hasWordTimings)

        val (p0, isWord0) = parsed.computeKaraokeProgress(10_000L)
        assertFalse(isWord0)
        assertEquals(0.0f, p0, 0.01f)

        val (pMid, _) = parsed.computeKaraokeProgress(11_200L)
        assertTrue(pMid in 0.25f..0.75f)
    }

    @Test
    fun decodesEncryptedKugouKrcBytesAndParsesWordByWord() {
        val plainKrc = """
            [id:${'$'}00000000]
            [ar:测试歌手]
            [ti:测试歌名]
            [offset:0]
            [10000,2000]<0,500,0>夜<500,500,0>静<1000,500,0>谧<1500,500,0>啊
            [13000,1500]<0,750,0>窗<750,750,0>纱
        """.trimIndent()

        // Compress with Zlib
        val deflater = java.util.zip.Deflater()
        deflater.setInput(plainKrc.toByteArray(Charsets.UTF_8))
        deflater.finish()
        val compOut = java.io.ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            if (n > 0) compOut.write(buf, 0, n)
        }
        deflater.end()
        val compressed = compOut.toByteArray()

        // Prepend "krc1" header and XOR with the 16-byte KRC key
        val key = intArrayOf(
            0x40, 0x47, 0x61, 0x77, 0x5E, 0x32, 0x74, 0x47,
            0x51, 0x36, 0x31, 0x2D, 0xCE, 0xD2, 0x6E, 0x69
        )
        val encrypted = ByteArray(4 + compressed.size)
        encrypted[0] = 'k'.code.toByte()
        encrypted[1] = 'r'.code.toByte()
        encrypted[2] = 'c'.code.toByte()
        encrypted[3] = '1'.code.toByte()
        for (i in compressed.indices) {
            encrypted[i + 4] = (compressed[i].toInt() xor key[i and 0x0F]).toByte()
        }

        val decoded = LrcParser.decodeKrcBytes(encrypted)
        assertEquals(plainKrc, decoded)
        assertTrue(LrcParser.isTimedLrc(decoded))

        val parsed = LrcParser.parse(decoded, "酷狗逐字KRC")
        assertTrue(parsed.hasWordTimings)
        assertEquals(2, parsed.lines.size)
        assertEquals("夜静谧啊", parsed.lines[0].text)
        assertEquals(4, parsed.lines[0].words.size)
        assertEquals(10_000L, parsed.lines[0].words[0].startMs)
        assertEquals(10_500L, parsed.lines[0].words[1].startMs)

        val (p0, isWord0) = parsed.computeKaraokeProgress(10_000L)
        assertTrue(isWord0)
        assertEquals(0.0f, p0, 0.01f)

        val (pMid, isWordMid) = parsed.computeKaraokeProgress(11_000L)
        assertTrue(isWordMid)
        assertEquals(0.5f, pMid, 0.01f)

        val (pEnd, isWordEnd) = parsed.computeKaraokeProgress(12_050L)
        assertTrue(isWordEnd)
        assertEquals(1.0f, pEnd, 0.01f)
    }

    @Test
    fun rejectsInvalidKrcHeaderBytesSafely() {
        assertEquals(null, LrcParser.decodeKrcBytes(ByteArray(2)))
        assertEquals(null, LrcParser.decodeKrcBytes("not_krc_data".toByteArray()))
    }
}
