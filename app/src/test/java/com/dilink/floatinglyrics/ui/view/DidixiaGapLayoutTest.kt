package com.dilink.floatinglyrics.ui.view

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DidixiaGapLayoutTest {

    private fun fixedMeasure(charW: Float): (String) -> Float = { charW }

    private fun assertNoOverlapWithGap(result: DidixiaGapLayout.LayoutResult) {
        if (!result.gapActive || result.lines.isEmpty()) return
        for (seg in result.lines.first().segments) {
            val segEnd = seg.x + seg.width
            val overlaps = segEnd > result.gapLeft + 0.5f && seg.x < result.gapRight - 0.5f
            assertFalse(
                "Segment '${seg.text}' [$seg.x, $segEnd] overlapped gap (${result.gapLeft}, ${result.gapRight})",
                overlaps
            )
        }
    }

    @Test
    fun centeredLyricOverlappingCenteredGapSplitsCleanlyOnLine1() {
        val text = "我是歌词我是歌词我是歌词"
        val res = DidixiaGapLayout.layout(
            text = text,
            contentWidth = 500f,
            align = DidixiaGapLayout.ALIGN_CENTER,
            gapCenterX = 250f,
            gapWidth = 60f,
            maxLines = 2,
            ellipsisWidth = 20f,
            measureUnit = fixedMeasure(25f)
        )

        assertTrue(res.gapActive)
        assertTrue(res.wasSplit)
        assertEquals(1, res.lines.size)
        assertEquals(2, res.lines[0].segments.size)
        assertEquals(text, res.lines[0].segments.joinToString("") { it.text })
        assertEquals(220f, res.gapLeft, 0.01f)
        assertEquals(280f, res.gapRight, 0.01f)
        assertEquals("我是歌词我是", res.lines[0].segments[0].text)
        assertEquals("歌词我是歌词", res.lines[0].segments[1].text)
        assertNoOverlapWithGap(res)
    }

    @Test
    fun positiveAndNegativeOffsetsShiftSplitPointWithZeroOverlap() {
        val text = "我是歌词我是歌词我是歌词"
        val leftRes = DidixiaGapLayout.layout(
            text = text,
            contentWidth = 500f,
            align = DidixiaGapLayout.ALIGN_CENTER,
            gapCenterX = 180f,
            gapWidth = 60f,
            measureUnit = fixedMeasure(25f)
        )
        val rightRes = DidixiaGapLayout.layout(
            text = text,
            contentWidth = 500f,
            align = DidixiaGapLayout.ALIGN_CENTER,
            gapCenterX = 320f,
            gapWidth = 60f,
            measureUnit = fixedMeasure(25f)
        )

        assertNoOverlapWithGap(leftRes)
        assertNoOverlapWithGap(rightRes)
        assertTrue(leftRes.wasSplit)
        assertTrue(rightRes.wasSplit)
        assertTrue(leftRes.lines[0].segments[0].text.length < rightRes.lines[0].segments[0].text.length)
        assertEquals(text, leftRes.lines[0].segments.joinToString("") { it.text })
        assertEquals(text, rightRes.lines[0].segments.joinToString("") { it.text })
    }

    @Test
    fun shortCenteredTwoCharLyricSplitsSymmetricallyAroundGap() {
        val res = DidixiaGapLayout.layout(
            text = "晴天",
            contentWidth = 400f,
            align = DidixiaGapLayout.ALIGN_CENTER,
            gapCenterX = 200f,
            gapWidth = 80f,
            measureUnit = fixedMeasure(30f)
        )

        assertTrue(res.gapActive)
        assertTrue(res.wasSplit)
        assertEquals(1, res.lines.size)
        assertEquals(2, res.lines[0].segments.size)
        assertEquals("晴", res.lines[0].segments[0].text)
        assertEquals("天", res.lines[0].segments[1].text)
        assertEquals(130f, res.lines[0].segments[0].x, 0.01f)
        assertEquals(240f, res.lines[0].segments[1].x, 0.01f)
        assertNoOverlapWithGap(res)
    }

    @Test
    fun shortLeftAlignedLyricOutsideGapDoesNotSplit() {
        val res = DidixiaGapLayout.layout(
            text = "晴天",
            contentWidth = 400f,
            align = DidixiaGapLayout.ALIGN_LEFT,
            gapCenterX = 200f,
            gapWidth = 80f,
            measureUnit = fixedMeasure(30f)
        )

        assertTrue(res.gapActive)
        assertFalse(res.wasSplit)
        assertEquals(1, res.lines.size)
        assertEquals(1, res.lines[0].segments.size)
        assertEquals("晴天", res.lines[0].segments[0].text)
        assertEquals(0f, res.lines[0].segments[0].x, 0.01f)
        assertNoOverlapWithGap(res)
    }

    @Test
    fun longLyricWrapsOverflowToFullWidthLine2AndEllipsizesWhenExceedingTwoLines() {
        val twoLineText = "一二三四五六七八九十甲乙丙丁戊己庚辛"
        val res = DidixiaGapLayout.layout(
            text = twoLineText,
            contentWidth = 300f,
            align = DidixiaGapLayout.ALIGN_CENTER,
            gapCenterX = 150f,
            gapWidth = 60f,
            maxLines = 2,
            ellipsisWidth = 20f,
            measureUnit = fixedMeasure(25f)
        )

        assertTrue(res.gapActive)
        assertTrue(res.wasSplit)
        assertEquals(2, res.lines.size)
        assertNoOverlapWithGap(res)
        assertEquals(1, res.lines[1].segments.size)
        assertEquals(twoLineText, res.lines[0].segments.joinToString("") { it.text } + res.lines[1].segments[0].text)

        val overflowText = "一二三四五六七八九十甲乙丙丁戊己庚辛壬癸子丑寅卯辰巳午未申酉"
        val overflowRes = DidixiaGapLayout.layout(
            text = overflowText,
            contentWidth = 300f,
            align = DidixiaGapLayout.ALIGN_CENTER,
            gapCenterX = 150f,
            gapWidth = 60f,
            maxLines = 2,
            ellipsisWidth = 20f,
            measureUnit = fixedMeasure(25f)
        )

        assertEquals(2, overflowRes.lines.size)
        assertNoOverlapWithGap(overflowRes)
        assertTrue(overflowRes.lines[1].segments[0].text.endsWith("…"))
        assertTrue(overflowRes.lines[1].segments[0].width <= 300.5f)
    }

    @Test
    fun gapOutsideContentWidthDisablesAvoidance() {
        val text = "我是歌词我是歌词"
        val res = DidixiaGapLayout.layout(
            text = text,
            contentWidth = 400f,
            align = DidixiaGapLayout.ALIGN_CENTER,
            gapCenterX = 600f,
            gapWidth = 60f,
            measureUnit = fixedMeasure(25f)
        )

        assertFalse(res.gapActive)
        assertFalse(res.wasSplit)
        assertEquals(1, res.lines.size)
        assertEquals(text, res.lines[0].segments[0].text)
    }

    @Test
    fun gapClippingFarLeftEdgeStartsTextAtGapRight() {
        val text = "我是歌词我是歌词"
        val res = DidixiaGapLayout.layout(
            text = text,
            contentWidth = 400f,
            align = DidixiaGapLayout.ALIGN_LEFT,
            gapCenterX = 10f,
            gapWidth = 80f,
            measureUnit = fixedMeasure(25f)
        )

        assertTrue(res.gapActive)
        assertEquals(0f, res.gapLeft, 0.01f)
        assertEquals(50f, res.gapRight, 0.01f)
        assertEquals(1, res.lines.size)
        assertEquals(1, res.lines[0].segments.size)
        assertEquals(50f, res.lines[0].segments[0].x, 0.01f)
        assertEquals(text, res.lines[0].segments[0].text)
        assertNoOverlapWithGap(res)
    }

    @Test
    fun surrogatePairEmojiStringNeverSplitsMidSurrogate() {
        val text = "🎵我是歌词我是歌词🎵"
        val res = DidixiaGapLayout.layout(
            text = text,
            contentWidth = 400f,
            align = DidixiaGapLayout.ALIGN_CENTER,
            gapCenterX = 200f,
            gapWidth = 60f,
            measureUnit = fixedMeasure(30f)
        )

        assertTrue(res.gapActive)
        assertTrue(res.wasSplit)
        assertNoOverlapWithGap(res)
        for (line in res.lines) {
            for (seg in line.segments) {
                for (i in seg.text.indices) {
                    val ch = seg.text[i]
                    if (Character.isHighSurrogate(ch)) {
                        assertTrue(i + 1 < seg.text.length && Character.isLowSurrogate(seg.text[i + 1]))
                    } else if (Character.isLowSurrogate(ch)) {
                        assertTrue(i > 0 && Character.isHighSurrogate(seg.text[i - 1]))
                    }
                }
            }
        }
        assertEquals(text, res.lines.flatMap { it.segments }.joinToString("") { it.text })
    }
}
