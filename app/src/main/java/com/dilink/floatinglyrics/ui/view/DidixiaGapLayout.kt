package com.dilink.floatinglyrics.ui.view

import kotlin.math.abs

/**
 * Pure-Kotlin first-line inline gap layout engine for BYD "迪迪虾" voice avatar avoidance.
 *
 * Splits only the first visual line around a horizontal avoidance band [gapLeft, gapRight]
 * while allowing wrapped overflow on line 2 to use the full content width.
 */
object DidixiaGapLayout {

    const val ALIGN_LEFT = 0
    const val ALIGN_CENTER = 1
    const val ALIGN_RIGHT = 2

    private const val EPS = 0.5f

    data class TextSegment(
        val text: String,
        val x: Float,
        val width: Float
    )

    data class LayoutLine(
        val segments: List<TextSegment>
    )

    data class LayoutResult(
        val lines: List<LayoutLine>,
        val gapLeft: Float,
        val gapRight: Float,
        val gapActive: Boolean,
        val wasSplit: Boolean
    )

    /**
     * Convenience overload splitting text by Unicode code points (keeping UTF-16 surrogate pairs atomic).
     */
    fun layout(
        text: String,
        contentWidth: Float,
        align: Int,
        gapCenterX: Float,
        gapWidth: Float,
        maxLines: Int = 2,
        ellipsisWidth: Float = 0f,
        measureUnit: (String) -> Float
    ): LayoutResult {
        if (text.isEmpty()) {
            return LayoutResult(emptyList(), 0f, 0f, false, false)
        }
        val starts = ArrayList<Int>(text.length)
        val widths = ArrayList<Float>(text.length)
        var idx = 0
        while (idx < text.length) {
            val cp = text.codePointAt(idx)
            val charCount = Character.charCount(cp)
            val unit = text.substring(idx, idx + charCount)
            starts.add(idx)
            widths.add(measureUnit(unit))
            idx += charCount
        }
        return layout(
            text = text,
            unitStarts = starts.toIntArray(),
            unitWidths = widths.toFloatArray(),
            contentWidth = contentWidth,
            align = align,
            gapCenterX = gapCenterX,
            gapWidth = gapWidth,
            maxLines = maxLines,
            ellipsisWidth = ellipsisWidth
        )
    }

    fun layout(
        text: String,
        unitStarts: IntArray,
        unitWidths: FloatArray,
        contentWidth: Float,
        align: Int,
        gapCenterX: Float,
        gapWidth: Float,
        maxLines: Int = 2,
        ellipsisWidth: Float = 0f
    ): LayoutResult {
        val n = minOf(unitStarts.size, unitWidths.size)
        if (text.isEmpty() || n == 0 || contentWidth <= 0f) {
            return LayoutResult(emptyList(), 0f, 0f, false, false)
        }

        val clampedMaxLines = maxLines.coerceAtLeast(1)
        val prefixW = FloatArray(n + 1)
        for (i in 0 until n) {
            prefixW[i + 1] = prefixW[i] + unitWidths[i].coerceAtLeast(0f)
        }
        val totalW = prefixW[n]

        val effectiveGapW = gapWidth.coerceIn(0f, contentWidth * 0.75f)
        val rawLeft = gapCenterX - effectiveGapW / 2f
        val rawRight = gapCenterX + effectiveGapW / 2f

        if (effectiveGapW <= 0f || rawRight <= 0f || rawLeft >= contentWidth) {
            val lines = wrapWithoutGap(
                text = text,
                unitStarts = unitStarts,
                prefixW = prefixW,
                n = n,
                contentWidth = contentWidth,
                align = align,
                maxLines = clampedMaxLines,
                ellipsisWidth = ellipsisWidth
            )
            return LayoutResult(
                lines = lines,
                gapLeft = 0f,
                gapRight = 0f,
                gapActive = false,
                wasSplit = false
            )
        }

        val gapLeft = rawLeft.coerceIn(0f, contentWidth)
        val gapRight = rawRight.coerceIn(0f, contentWidth)
        val gapActive = gapRight > gapLeft
        if (!gapActive) {
            val lines = wrapWithoutGap(
                text = text,
                unitStarts = unitStarts,
                prefixW = prefixW,
                n = n,
                contentWidth = contentWidth,
                align = align,
                maxLines = clampedMaxLines,
                ellipsisWidth = ellipsisWidth
            )
            return LayoutResult(
                lines = lines,
                gapLeft = gapLeft,
                gapRight = gapRight,
                gapActive = false,
                wasSplit = false
            )
        }

        // No-overlap check: if the natural single line never touches (gapLeft, gapRight), leave it intact.
        if (totalW <= contentWidth + EPS) {
            val natStart = alignedX(totalW, contentWidth, align)
            if (natStart + totalW <= gapLeft + EPS || natStart >= gapRight - EPS) {
                return LayoutResult(
                    lines = listOf(LayoutLine(listOf(TextSegment(text, natStart, totalW)))),
                    gapLeft = gapLeft,
                    gapRight = gapRight,
                    gapActive = true,
                    wasSplit = false
                )
            }
        }

        val leftSlotW = gapLeft
        val rightSlotW = (contentWidth - gapRight).coerceAtLeast(0f)
        val actualGapW = gapRight - gapLeft

        // Case 1: Check whether a single-line split around the gap fits entirely within line 1.
        var bestK = -1
        if (align == ALIGN_LEFT) {
            for (k in n downTo 0) {
                if (prefixW[k] <= leftSlotW + EPS && (totalW - prefixW[k]) <= rightSlotW + EPS) {
                    bestK = k
                    break
                }
            }
        } else if (align == ALIGN_RIGHT) {
            for (k in 0..n) {
                if (prefixW[k] <= leftSlotW + EPS && (totalW - prefixW[k]) <= rightSlotW + EPS) {
                    bestK = k
                    break
                }
            }
        } else {
            val idealStartX = (contentWidth - (totalW + actualGapW)) / 2f
            val targetLeftW = (gapLeft - idealStartX).coerceIn(0f, leftSlotW)
            var bestDist = Float.MAX_VALUE
            var bestIsInterior = false
            for (k in 0..n) {
                val leftW = prefixW[k]
                val rightW = totalW - leftW
                if (leftW <= leftSlotW + EPS && rightW <= rightSlotW + EPS) {
                    val dist = abs(leftW - targetLeftW)
                    val isInterior = k in 1 until n
                    val better = bestK == -1 ||
                        dist < bestDist - EPS ||
                        (abs(dist - bestDist) <= EPS && isInterior && !bestIsInterior)
                    if (better) {
                        bestK = k
                        bestDist = dist
                        bestIsInterior = isInterior
                    }
                }
            }
        }

        if (bestK != -1) {
            val segments = ArrayList<TextSegment>(2)
            if (bestK > 0) {
                val leftText = sliceUnits(text, unitStarts, n, 0, bestK)
                val leftW = prefixW[bestK]
                val leftX = if (align == ALIGN_LEFT) 0f else (gapLeft - leftW).coerceAtLeast(0f)
                segments.add(TextSegment(leftText, leftX, leftW))
            }
            if (bestK < n) {
                val rightText = sliceUnits(text, unitStarts, n, bestK, n)
                val rightW = totalW - prefixW[bestK]
                val rightX = if (align == ALIGN_RIGHT) {
                    (contentWidth - rightW).coerceAtLeast(gapRight)
                } else {
                    gapRight
                }
                segments.add(TextSegment(rightText, rightX, rightW))
            }
            return LayoutResult(
                lines = listOf(LayoutLine(segments)),
                gapLeft = gapLeft,
                gapRight = gapRight,
                gapActive = true,
                wasSplit = true
            )
        }

        // Case 2: Long text that fills line 1 around the gap and wraps overflow to line 2 (full width).
        var leftCount = 0
        for (k in n downTo 0) {
            if (prefixW[k] <= leftSlotW + EPS) {
                leftCount = k
                break
            }
        }
        var line1End = leftCount
        for (j in n downTo leftCount) {
            if ((prefixW[j] - prefixW[leftCount]) <= rightSlotW + EPS) {
                line1End = j
                break
            }
        }

        // Progress guard when even the first unit exceeds both slots.
        if (leftCount == 0 && line1End == 0) {
            if (leftSlotW >= rightSlotW) {
                leftCount = 1
                line1End = 1
            } else {
                line1End = 1
            }
        }

        if (clampedMaxLines <= 1 && line1End < n) {
            val segments = buildEllipsizedLine1(
                text = text,
                unitStarts = unitStarts,
                prefixW = prefixW,
                n = n,
                leftCountInitial = leftCount,
                line1EndInitial = line1End,
                leftSlotW = leftSlotW,
                rightSlotW = rightSlotW,
                gapLeft = gapLeft,
                gapRight = gapRight,
                align = align,
                ellipsisWidth = ellipsisWidth
            )
            return LayoutResult(
                lines = listOf(LayoutLine(segments)),
                gapLeft = gapLeft,
                gapRight = gapRight,
                gapActive = true,
                wasSplit = true
            )
        }

        val line1Segments = ArrayList<TextSegment>(2)
        if (leftCount > 0) {
            val leftText = sliceUnits(text, unitStarts, n, 0, leftCount)
            val leftW = prefixW[leftCount]
            val leftX = if (align == ALIGN_LEFT) 0f else (gapLeft - leftW).coerceAtLeast(0f)
            line1Segments.add(TextSegment(leftText, leftX, leftW))
        }
        if (line1End > leftCount) {
            val rightText = sliceUnits(text, unitStarts, n, leftCount, line1End)
            val rightW = prefixW[line1End] - prefixW[leftCount]
            line1Segments.add(TextSegment(rightText, gapRight, rightW))
        }

        val lines = ArrayList<LayoutLine>(clampedMaxLines)
        lines.add(LayoutLine(line1Segments))

        if (clampedMaxLines >= 2 && line1End < n) {
            var lineStart = line1End
            var remainingLines = clampedMaxLines - 1
            while (lineStart < n && remainingLines > 0) {
                while (lineStart < n - 1 && text[unitStarts[lineStart]] == ' ') {
                    lineStart++
                }
                val isLastAllowed = remainingLines == 1
                val remW = prefixW[n] - prefixW[lineStart]
                if (remW <= contentWidth + EPS) {
                    val segText = sliceUnits(text, unitStarts, n, lineStart, n)
                    lines.add(
                        LayoutLine(
                            listOf(TextSegment(segText, alignedX(remW, contentWidth, align), remW))
                        )
                    )
                    break
                } else if (isLastAllowed) {
                    lines.add(
                        buildEllipsizedFullLine(
                            text = text,
                            unitStarts = unitStarts,
                            prefixW = prefixW,
                            n = n,
                            start = lineStart,
                            contentWidth = contentWidth,
                            align = align,
                            ellipsisWidth = ellipsisWidth
                        )
                    )
                    break
                } else {
                    var end = lineStart
                    for (j in n downTo lineStart + 1) {
                        if ((prefixW[j] - prefixW[lineStart]) <= contentWidth + EPS) {
                            end = j
                            break
                        }
                    }
                    if (end == lineStart) end = lineStart + 1
                    val segText = sliceUnits(text, unitStarts, n, lineStart, end)
                    val segW = prefixW[end] - prefixW[lineStart]
                    lines.add(
                        LayoutLine(
                            listOf(TextSegment(segText, alignedX(segW, contentWidth, align), segW))
                        )
                    )
                    lineStart = end
                    remainingLines--
                }
            }
        }

        return LayoutResult(
            lines = lines,
            gapLeft = gapLeft,
            gapRight = gapRight,
            gapActive = true,
            wasSplit = true
        )
    }

    private fun wrapWithoutGap(
        text: String,
        unitStarts: IntArray,
        prefixW: FloatArray,
        n: Int,
        contentWidth: Float,
        align: Int,
        maxLines: Int,
        ellipsisWidth: Float
    ): List<LayoutLine> {
        val totalW = prefixW[n]
        if (totalW <= contentWidth + EPS) {
            return listOf(
                LayoutLine(
                    listOf(TextSegment(text, alignedX(totalW, contentWidth, align), totalW))
                )
            )
        }
        val lines = ArrayList<LayoutLine>(maxLines)
        var start = 0
        var remaining = maxLines
        while (start < n && remaining > 0) {
            if (start > 0) {
                while (start < n - 1 && text[unitStarts[start]] == ' ') {
                    start++
                }
            }
            val remW = prefixW[n] - prefixW[start]
            if (remW <= contentWidth + EPS) {
                val segText = sliceUnits(text, unitStarts, n, start, n)
                lines.add(
                    LayoutLine(
                        listOf(TextSegment(segText, alignedX(remW, contentWidth, align), remW))
                    )
                )
                break
            } else if (remaining == 1) {
                lines.add(
                    buildEllipsizedFullLine(
                        text = text,
                        unitStarts = unitStarts,
                        prefixW = prefixW,
                        n = n,
                        start = start,
                        contentWidth = contentWidth,
                        align = align,
                        ellipsisWidth = ellipsisWidth
                    )
                )
                break
            } else {
                var end = start
                for (j in n downTo start + 1) {
                    if ((prefixW[j] - prefixW[start]) <= contentWidth + EPS) {
                        end = j
                        break
                    }
                }
                if (end == start) end = start + 1
                val segText = sliceUnits(text, unitStarts, n, start, end)
                val segW = prefixW[end] - prefixW[start]
                lines.add(
                    LayoutLine(
                        listOf(TextSegment(segText, alignedX(segW, contentWidth, align), segW))
                    )
                )
                start = end
                remaining--
            }
        }
        return lines
    }

    private fun buildEllipsizedLine1(
        text: String,
        unitStarts: IntArray,
        prefixW: FloatArray,
        n: Int,
        leftCountInitial: Int,
        line1EndInitial: Int,
        leftSlotW: Float,
        rightSlotW: Float,
        gapLeft: Float,
        gapRight: Float,
        align: Int,
        ellipsisWidth: Float
    ): List<TextSegment> {
        val segments = ArrayList<TextSegment>(2)
        if (line1EndInitial > leftCountInitial && rightSlotW + EPS >= ellipsisWidth) {
            var trimmedEnd = line1EndInitial
            while (trimmedEnd > leftCountInitial &&
                (prefixW[trimmedEnd] - prefixW[leftCountInitial]) + ellipsisWidth > rightSlotW + EPS
            ) {
                trimmedEnd--
            }
            if (leftCountInitial > 0) {
                val leftText = sliceUnits(text, unitStarts, n, 0, leftCountInitial)
                val leftW = prefixW[leftCountInitial]
                val leftX = if (align == ALIGN_LEFT) 0f else (gapLeft - leftW).coerceAtLeast(0f)
                segments.add(TextSegment(leftText, leftX, leftW))
            }
            val rightText = sliceUnits(text, unitStarts, n, leftCountInitial, trimmedEnd) + "…"
            val rightW = (prefixW[trimmedEnd] - prefixW[leftCountInitial]) + ellipsisWidth
            segments.add(TextSegment(rightText, gapRight, rightW))
        } else {
            var trimmedLeft = leftCountInitial
            while (trimmedLeft > 0 && prefixW[trimmedLeft] + ellipsisWidth > leftSlotW + EPS) {
                trimmedLeft--
            }
            val leftText = sliceUnits(text, unitStarts, n, 0, trimmedLeft) + "…"
            val leftW = prefixW[trimmedLeft] + ellipsisWidth
            val leftX = if (align == ALIGN_LEFT) 0f else (gapLeft - leftW).coerceAtLeast(0f)
            segments.add(TextSegment(leftText, leftX, leftW))
        }
        return segments
    }

    private fun buildEllipsizedFullLine(
        text: String,
        unitStarts: IntArray,
        prefixW: FloatArray,
        n: Int,
        start: Int,
        contentWidth: Float,
        align: Int,
        ellipsisWidth: Float
    ): LayoutLine {
        var end = n
        while (end > start && (prefixW[end] - prefixW[start]) + ellipsisWidth > contentWidth + EPS) {
            end--
        }
        val segText = sliceUnits(text, unitStarts, n, start, end) + "…"
        val segW = ((prefixW[end] - prefixW[start]) + ellipsisWidth).coerceAtMost(contentWidth)
        return LayoutLine(
            listOf(TextSegment(segText, alignedX(segW, contentWidth, align), segW))
        )
    }

    private fun alignedX(segWidth: Float, contentWidth: Float, align: Int): Float {
        return when (align) {
            ALIGN_LEFT -> 0f
            ALIGN_RIGHT -> (contentWidth - segWidth).coerceAtLeast(0f)
            else -> ((contentWidth - segWidth) / 2f).coerceAtLeast(0f)
        }
    }

    private fun sliceUnits(
        text: String,
        unitStarts: IntArray,
        n: Int,
        fromUnit: Int,
        toUnit: Int
    ): String {
        if (fromUnit >= toUnit || fromUnit >= n) return ""
        val startChar = unitStarts[fromUnit]
        val endChar = if (toUnit < n) unitStarts[toUnit] else text.length
        return text.substring(startChar, endChar)
    }
}
