package com.dilink.floatinglyrics.channels

import com.dilink.floatinglyrics.data.LyricsConfig
import com.dilink.floatinglyrics.lyrics.LocalLyricsLibrary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BydV2ArchitectureTest {

    @Test
    fun lyricsConfigDefaultsEnablePanoramaKeepAliveAutoStartAndTextStroke() {
        val cfg = LyricsConfig()
        assertTrue(cfg.hideOnPanorama)
        assertTrue(cfg.keepAliveEnabled)
        assertTrue(cfg.autoStartOnBoot)
        assertTrue(cfg.strokeEnabled)
        assertEquals(0xFF000000.toInt(), cfg.strokeColor)
        assertEquals(2.5f, cfg.strokeWidthDp, 0.001f)
        assertEquals(6, LyricsConfig.PRESET_STROKE_COLORS.size)
        assertEquals(10, LyricsConfig.PRESET_COLORS.size)
        assertEquals(10, LyricsConfig.PRESET_SECONDARY_COLORS.size)
        assertEquals(8, LyricsConfig.DUAL_COLOR_PRESETS.size)
        assertEquals(0xFFBAE6FD.toInt(), cfg.secondaryTextColor)
        assertEquals(0xCCFFFFFF.toInt(), cfg.headerTextColor)
        assertEquals(14.0f, cfg.headerFontSizeSp, 0.001f)
        assertEquals(false, cfg.headerBold)
        assertEquals(2, cfg.lyricLineCount)
        assertEquals(LyricsConfig.EFFECT_SLIDE_UP, cfg.lyricTransitionEffect)
        assertEquals(20.0f, cfg.secondaryFontSizeSp, 0.001f)
        assertEquals(0, cfg.overlayHeightDp)
        assertEquals(20.0f, cfg.overlayPaddingHDp, 0.001f)
        assertEquals(12.0f, cfg.overlayPaddingVDp, 0.001f)
        assertEquals(0.0f, cfg.letterSpacingEm, 0.001f)
        assertEquals(4.0f, cfg.lineSpacingDp, 0.001f)
        assertEquals(false, cfg.didixiaAvoidEnabled)
        assertEquals(0.0f, cfg.didixiaOffsetDp, 0.001f)
        assertEquals(72.0f, cfg.didixiaGapWidthDp, 0.001f)
        assertTrue(cfg.secondaryFontSizeSp in LyricsConfig.MIN_SECONDARY_FONT_SP..LyricsConfig.MAX_SECONDARY_FONT_SP)
        assertTrue(cfg.overlayPaddingHDp in LyricsConfig.MIN_OVERLAY_PADDING_H_DP..LyricsConfig.MAX_OVERLAY_PADDING_H_DP)
        assertTrue(cfg.overlayPaddingVDp in LyricsConfig.MIN_OVERLAY_PADDING_V_DP..LyricsConfig.MAX_OVERLAY_PADDING_V_DP)
        assertTrue(cfg.letterSpacingEm in LyricsConfig.MIN_LETTER_SPACING_EM..LyricsConfig.MAX_LETTER_SPACING_EM)
        assertTrue(cfg.lineSpacingDp in LyricsConfig.MIN_LINE_SPACING_DP..LyricsConfig.MAX_LINE_SPACING_DP)
        assertTrue(cfg.didixiaOffsetDp in LyricsConfig.MIN_DIDIXIA_OFFSET_DP..LyricsConfig.MAX_DIDIXIA_OFFSET_DP)
        assertTrue(cfg.didixiaGapWidthDp in LyricsConfig.MIN_DIDIXIA_GAP_DP..LyricsConfig.MAX_DIDIXIA_GAP_DP)
    }

    @Test
    fun localLyricsLibraryNormalizationAndScoringPreferExactMatchAndPenalizeVersionMismatch() {
        assertEquals("周杰伦晴天", LocalLyricsLibrary.normalizeForMatch("周杰伦 - 晴天!"))

        val exactArtistTitle = LocalLyricsLibrary.scoreFileName("周杰伦 - 晴天", "晴天", "周杰伦")
        val titleOnly = LocalLyricsLibrary.scoreFileName("晴天", "晴天", "周杰伦")
        val liveMismatch = LocalLyricsLibrary.scoreFileName("周杰伦 - 晴天 (Live)", "晴天", "周杰伦")

        assertTrue(exactArtistTitle > titleOnly)
        assertTrue(exactArtistTitle > liveMismatch)
    }

    @Test
    fun bydMediaChannelConstantsMatchDiLinkRelayContract() {
        assertEquals("com.byd.mediacontroller", BydMediaChannel.PKG)
        assertEquals("com.byd.mediacontroller.thirdapp.controller", BydMediaChannel.ACTION)
        assertEquals("com.byd.mediacontroller.sdk.IMediaControllerSdkInterface", BydMediaChannel.IFACE)
        assertEquals("com.byd.mediacontroller.sdk.IMediaControllerSdkListener", BydMediaChannel.LISTENER_IFACE)
    }
}
