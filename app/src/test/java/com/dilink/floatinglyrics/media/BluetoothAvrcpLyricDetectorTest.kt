package com.dilink.floatinglyrics.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BluetoothAvrcpLyricDetectorTest {

    @Test
    fun detectsPackedArtistAndSongImmediatelyOnFirstBluetoothLyricLine() {
        val detector = BluetoothAvrcpLyricDetector()
        val r1 = detector.inspect(
            packageName = "com.android.bluetooth",
            title = "故事的小黄花",
            artist = "周杰伦 - 晴天",
            album = "叶惠美",
            positionMs = 12_000L,
            durationMs = 269_000L,
            nowElapsedMs = 10_000L
        )
        assertNotNull(r1)
        assertTrue(r1!!.isLiveLyricMode)
        assertEquals("故事的小黄花", r1.liveLyricLine)
        assertEquals("周杰伦 - 晴天", r1.songHeaderText)

        val r2 = detector.inspect(
            packageName = "com.android.bluetooth",
            title = "从出生那年就飘着",
            artist = "周杰伦 - 晴天",
            album = "叶惠美",
            positionMs = 15_500L,
            durationMs = 269_000L,
            nowElapsedMs = 13_500L
        )
        assertNotNull(r2)
        assertEquals("从出生那年就飘着", r2!!.liveLyricLine)
        assertEquals(r1.trackIdentityKey, r2.trackIdentityKey)
    }

    @Test
    fun detectsRapidTitleChangesWithUnpackedArtistAndAlbum() {
        val detector = BluetoothAvrcpLyricDetector()
        // First line looks like regular metadata when artist doesn't pack " - "
        val r1 = detector.inspect(
            packageName = "com.android.bluetooth",
            title = "故事的小黄花",
            artist = "周杰伦",
            album = "晴天",
            positionMs = 12_000L,
            durationMs = 269_000L,
            nowElapsedMs = 10_000L
        )
        assertNull(r1)

        // Second line arrives 3.5s later with same artist/album/duration -> live lyric mode!
        val r2 = detector.inspect(
            packageName = "com.android.bluetooth",
            title = "从出生那年就飘着",
            artist = "周杰伦",
            album = "晴天",
            positionMs = 15_500L,
            durationMs = 269_000L,
            nowElapsedMs = 13_500L
        )
        assertNotNull(r2)
        assertTrue(r2!!.isLiveLyricMode)
        assertEquals("从出生那年就飘着", r2.liveLyricLine)
        assertEquals("晴天 · 周杰伦", r2.songHeaderText)
    }

    @Test
    fun doesNotFalselyFlagNormalSongSkipWithDifferentDurationOrAlbum() {
        val detector = BluetoothAvrcpLyricDetector()
        val r1 = detector.inspect(
            packageName = "com.android.bluetooth",
            title = "晴天",
            artist = "周杰伦",
            album = "叶惠美",
            positionMs = 0L,
            durationMs = 269_000L,
            nowElapsedMs = 10_000L
        )
        assertNull(r1)

        // Genuine track skip to another song by the same artist (different album & duration)
        val r2 = detector.inspect(
            packageName = "com.android.bluetooth",
            title = "七里香",
            artist = "周杰伦",
            album = "七里香",
            positionMs = 0L,
            durationMs = 299_000L,
            nowElapsedMs = 15_000L
        )
        assertNull(r2)
    }

    @Test
    fun ignoresNonBluetoothPackages() {
        val detector = BluetoothAvrcpLyricDetector()
        val res = detector.inspect(
            packageName = "com.kugou.android.auto",
            title = "第一句歌词",
            artist = "周杰伦 - 晴天",
            album = "",
            positionMs = 10_000L,
            durationMs = 269_000L,
            nowElapsedMs = 10_000L
        )
        assertNull(res)
    }

    @Test
    fun detectsKugouBroadcastCompactCjkArtistSongAndIgnoresAsciiHyphenArtist() {
        val detector = BluetoothAvrcpLyricDetector()
        val kugouRes = detector.inspect(
            packageName = "broadcast:com.android.music.metachanged",
            title = "夜静谧 窗纱微微亮",
            artist = "霍尊-卷珠帘",
            album = "",
            positionMs = 1_000L,
            durationMs = 272_000L,
            nowElapsedMs = 20_000L,
            forceInspect = true
        )
        assertNotNull(kugouRes)
        assertEquals("霍尊-卷珠帘", kugouRes!!.songHeaderText)
        assertEquals("夜静谧 窗纱微微亮", kugouRes.liveLyricLine)

        val asciiDetector = BluetoothAvrcpLyricDetector()
        val asciiRes = asciiDetector.inspect(
            packageName = "broadcast:com.android.music.metachanged",
            title = "给我一个理由忘记",
            artist = "A-Lin",
            album = "",
            positionMs = 1_000L,
            durationMs = 250_000L,
            nowElapsedMs = 30_000L,
            forceInspect = true
        )
        assertNull(asciiRes)
    }
}
