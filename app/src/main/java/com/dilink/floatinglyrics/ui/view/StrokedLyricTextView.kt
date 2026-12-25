package com.dilink.floatinglyrics.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import androidx.appcompat.widget.AppCompatTextView
import kotlin.math.roundToInt

/**
 * High-legibility automotive lyric text view with customizable rounded outer stroke,
 * configurable line spacing, upward min-height latching, and first-line "迪迪虾避让"
 * inline gap rendering for BYD's top-center voice assistant avatar.
 */
class StrokedLyricTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatTextView(context, attrs, defStyleAttr) {

    var strokeEnabled: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var strokeColor: Int = 0xFF000000.toInt()
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /**
     * Exact outer border thickness in pixels. When > 0, the Paint stroke width is doubled
     * because Android centers strokes on the glyph outline.
     */
    var strokeWidthPx: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var strokeWidthFactor: Float = 0.14f

    var preserveMinHeight: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) {
                    latchedMinHeight = 0
                }
                requestLayout()
            }
        }

    var extraLineSpacingPx: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                setLineSpacing(value, 1.0f)
                invalidatePlan()
                requestLayout()
                invalidate()
            }
        }

    var didixiaAvoidEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidatePlan()
                requestLayout()
                invalidate()
            }
        }

    var didixiaOffsetPx: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                invalidatePlan()
                requestLayout()
                invalidate()
            }
        }

    var didixiaGapWidthPx: Float = 0f
        set(value) {
            if (field != value) {
                field = value
                invalidatePlan()
                requestLayout()
                invalidate()
            }
        }

    var showDidixiaGuide: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var karaokeEnabled: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var karaokeHighlightColor: Int = 0xFF38BDF8.toInt()
        set(value) {
            if (field != value) {
                field = value
                if (karaokeEnabled && karaokeProgress >= 0f) {
                    invalidate()
                }
            }
        }

    /**
     * KTV word-by-word highlight progress in [0f..1f]; negative (< 0f) disables sweep for this line.
     */
    var karaokeProgress: Float = -1f
        set(value) {
            val clamped = if (value < 0f) -1f else value.coerceIn(0f, 1f)
            if (kotlin.math.abs(field - clamped) >= 0.002f || (field < 0f) != (clamped < 0f)) {
                field = clamped
                if (karaokeEnabled) {
                    invalidate()
                }
            }
        }

    private var isDrawingStroke = false
    private var latchedMinHeight = 0
    private var lastWidthForLatch = 0

    // Cached DidixiaGapLayout plan to avoid recomputation across measure/draw passes
    private var lastPlan: DidixiaGapLayout.LayoutResult? = null
    private var lastPlanText: String = ""
    private var lastPlanContentW: Float = -1f
    private var lastPlanTextSize: Float = -1f
    private var lastPlanLetterSpacing: Float = -1f
    private var lastPlanTypeface: Typeface? = null
    private var lastPlanGravity: Int = -1
    private var lastPlanMaxLines: Int = -1
    private var lastPlanOffsetPx: Float = Float.NaN
    private var lastPlanGapWidthPx: Float = Float.NaN

    // Pre-allocated preview guide drawing primitives (zero allocations in onDraw)
    private val guideRect = RectF()
    private val guideCornerRadiusPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, 6f, resources.displayMetrics
    )
    private val guideNarrowThresholdPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, 38f, resources.displayMetrics
    )
    private val guidePadVPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, 2f, resources.displayMetrics
    )
    private val guideFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x3338BDF8
    }
    private val guideStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xCC38BDF8.toInt()
        strokeWidth = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 1.2f, resources.displayMetrics
        )
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }
    private val guideTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE67DD3FC.toInt()
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 10f, resources.displayMetrics
        )
        isFakeBoldText = true
    }

    private fun invalidatePlan() {
        lastPlan = null
    }

    fun resetMinHeightLatch() {
        latchedMinHeight = 0
        invalidatePlan()
        requestLayout()
    }

    override fun invalidate() {
        if (!isDrawingStroke) {
            super.invalidate()
        }
    }

    private fun resolveEffectiveStrokeWidth(): Float {
        return if (strokeWidthPx > 0f) {
            strokeWidthPx * 2f
        } else {
            (textSize * strokeWidthFactor).coerceIn(2.5f, 10f)
        }
    }

    private fun resolveDidixiaAlign(): Int {
        val hGrav = gravity and Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK
        return when (hGrav) {
            Gravity.START, Gravity.LEFT -> DidixiaGapLayout.ALIGN_LEFT
            Gravity.END, Gravity.RIGHT -> DidixiaGapLayout.ALIGN_RIGHT
            else -> DidixiaGapLayout.ALIGN_CENTER
        }
    }

    private fun buildDidixiaPlan(contentWidth: Float): DidixiaGapLayout.LayoutResult {
        val normalized = text?.toString().orEmpty().replace('\r', ' ').replace('\n', ' ')
        val curTextSize = paint.textSize
        val curLetterSpacing = paint.letterSpacing
        val curTypeface = paint.typeface
        val curAlign = resolveDidixiaAlign()
        val curMaxLines = maxLines.coerceIn(1, 2)

        val cached = lastPlan
        if (cached != null &&
            lastPlanText == normalized &&
            lastPlanContentW == contentWidth &&
            lastPlanTextSize == curTextSize &&
            lastPlanLetterSpacing == curLetterSpacing &&
            lastPlanTypeface == curTypeface &&
            lastPlanGravity == curAlign &&
            lastPlanMaxLines == curMaxLines &&
            lastPlanOffsetPx == didixiaOffsetPx &&
            lastPlanGapWidthPx == didixiaGapWidthPx
        ) {
            return cached
        }

        val result = if (normalized.isEmpty() || contentWidth <= 0f) {
            DidixiaGapLayout.LayoutResult(emptyList(), 0f, 0f, false, false)
        } else {
            val rawWidths = FloatArray(normalized.length)
            paint.getTextWidths(normalized, rawWidths)

            val starts = ArrayList<Int>(normalized.length)
            val widths = ArrayList<Float>(normalized.length)
            var i = 0
            while (i < normalized.length) {
                val cp = normalized.codePointAt(i)
                var count = Character.charCount(cp)
                var w = 0f
                for (j in 0 until count) {
                    w += rawWidths[i + j]
                }
                while (i + count < normalized.length) {
                    val nextCp = normalized.codePointAt(i + count)
                    val nextType = Character.getType(nextCp)
                    val isCombining = nextType == Character.NON_SPACING_MARK.toInt() ||
                        nextType == Character.ENCLOSING_MARK.toInt() ||
                        nextCp in 0xFE00..0xFE0F ||
                        nextCp in 0xE0100..0xE01EF
                    if (!isCombining) break
                    val nextCount = Character.charCount(nextCp)
                    for (j in 0 until nextCount) {
                        w += rawWidths[i + count + j]
                    }
                    count += nextCount
                }
                starts.add(i)
                widths.add(w)
                i += count
            }

            val ellipsisW = paint.measureText("…")
            DidixiaGapLayout.layout(
                text = normalized,
                unitStarts = starts.toIntArray(),
                unitWidths = widths.toFloatArray(),
                contentWidth = contentWidth,
                align = curAlign,
                gapCenterX = contentWidth / 2f + didixiaOffsetPx,
                gapWidth = didixiaGapWidthPx,
                maxLines = curMaxLines,
                ellipsisWidth = ellipsisW
            )
        }

        lastPlan = result
        lastPlanText = normalized
        lastPlanContentW = contentWidth
        lastPlanTextSize = curTextSize
        lastPlanLetterSpacing = curLetterSpacing
        lastPlanTypeface = curTypeface
        lastPlanGravity = curAlign
        lastPlanMaxLines = curMaxLines
        lastPlanOffsetPx = didixiaOffsetPx
        lastPlanGapWidthPx = didixiaGapWidthPx
        return result
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        if (widthSize != lastWidthForLatch) {
            lastWidthForLatch = widthSize
            latchedMinHeight = 0
        }

        if (!didixiaAvoidEnabled || MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            if (preserveMinHeight) {
                if (measuredHeight > latchedMinHeight) {
                    latchedMinHeight = measuredHeight
                } else if (latchedMinHeight > measuredHeight) {
                    val clampedH = resolveSize(latchedMinHeight, heightMeasureSpec)
                    setMeasuredDimension(measuredWidth, clampedH)
                }
            }
            return
        }

        val contentW = (widthSize - paddingLeft - paddingRight).coerceAtLeast(1).toFloat()
        val plan = buildDidixiaPlan(contentW)
        val fm = paint.fontMetricsInt
        val lineCount = plan.lines.size.coerceAtLeast(1)
        val lineAdvance = (fm.descent - fm.ascent) + extraLineSpacingPx.roundToInt()
        val naturalH = paddingTop + paddingBottom + (fm.bottom - fm.top) + (lineCount - 1) * lineAdvance
        var finalH = resolveSize(naturalH, heightMeasureSpec)

        if (preserveMinHeight) {
            if (finalH > latchedMinHeight) {
                latchedMinHeight = finalH
            } else if (latchedMinHeight > finalH) {
                finalH = resolveSize(latchedMinHeight, heightMeasureSpec)
            }
        }
        setMeasuredDimension(widthSize, finalH)
    }

    override fun onDraw(canvas: Canvas) {
        val activeKaraoke = karaokeEnabled && karaokeProgress >= 0f && !text.isNullOrEmpty()

        if (!didixiaAvoidEnabled) {
            if (!strokeEnabled && !activeKaraoke || text.isNullOrEmpty()) {
                super.onDraw(canvas)
                return
            }

            val originalColor = currentTextColor
            val paint = paint

            if (strokeEnabled) {
                val originalStyle = paint.style
                val originalStrokeWidth = paint.strokeWidth
                val originalJoin = paint.strokeJoin
                val originalCap = paint.strokeCap
                val effectiveStrokeWidth = resolveEffectiveStrokeWidth()

                isDrawingStroke = true
                paint.style = Paint.Style.STROKE
                paint.strokeJoin = Paint.Join.ROUND
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeWidth = effectiveStrokeWidth
                setTextColor(strokeColor)
                super.onDraw(canvas)

                paint.style = originalStyle
                paint.strokeWidth = originalStrokeWidth
                paint.strokeJoin = originalJoin
                paint.strokeCap = originalCap
                setTextColor(originalColor)
                isDrawingStroke = false
            }

            // Base fill (unsung text color)
            super.onDraw(canvas)

            // KTV sung highlight fill clipped progressively across 1-2 layout lines
            if (activeKaraoke && karaokeProgress > 0f) {
                val textLayout = layout
                if (textLayout != null && textLayout.lineCount > 0) {
                    var totalW = 0f
                    for (i in 0 until textLayout.lineCount) {
                        totalW += textLayout.getLineWidth(i)
                    }
                    if (totalW > 0f) {
                        val targetW = totalW * karaokeProgress.coerceIn(0f, 1f)
                        val availH = height - extendedPaddingTop - extendedPaddingBottom
                        val layoutH = textLayout.height
                        val vOffset = when (gravity and Gravity.VERTICAL_GRAVITY_MASK) {
                            Gravity.CENTER_VERTICAL -> ((availH - layoutH) / 2f).coerceAtLeast(0f)
                            Gravity.BOTTOM -> (availH - layoutH).coerceAtLeast(0).toFloat()
                            else -> 0f
                        }
                        var consumedW = 0f
                        isDrawingStroke = true
                        setTextColor(karaokeHighlightColor)
                        for (i in 0 until textLayout.lineCount) {
                            if (consumedW >= targetW) break
                            val lineW = textLayout.getLineWidth(i)
                            if (lineW <= 0f) continue
                            val clipW = (targetW - consumedW).coerceIn(0f, lineW)
                            val lineLeft = paddingLeft + textLayout.getLineLeft(i)
                            val lineTop = extendedPaddingTop + vOffset + textLayout.getLineTop(i) - 4f
                            val lineBottom = extendedPaddingTop + vOffset + textLayout.getLineBottom(i) + 4f
                            canvas.save()
                            canvas.clipRect(lineLeft, lineTop, lineLeft + clipW, lineBottom)
                            super.onDraw(canvas)
                            canvas.restore()
                            consumedW += lineW
                        }
                        setTextColor(originalColor)
                        isDrawingStroke = false
                    }
                }
            }
            return
        }

        val contentW = (width - paddingLeft - paddingRight).coerceAtLeast(1).toFloat()
        val plan = buildDidixiaPlan(contentW)
        val fm = paint.fontMetricsInt
        val lineAdvance = (fm.descent - fm.ascent) + extraLineSpacingPx.roundToInt()
        val lineHeightPx = (fm.bottom - fm.top).toFloat()

        // Preview-only translucent indicator showing the reserved "迪迪虾" avatar zone
        if (showDidixiaGuide && plan.gapActive && (plan.gapRight - plan.gapLeft) > 4f) {
            guideRect.set(
                paddingLeft + plan.gapLeft,
                paddingTop + guidePadVPx,
                paddingLeft + plan.gapRight,
                paddingTop + lineHeightPx - guidePadVPx
            )
            canvas.drawRoundRect(guideRect, guideCornerRadiusPx, guideCornerRadiusPx, guideFillPaint)
            canvas.drawRoundRect(guideRect, guideCornerRadiusPx, guideCornerRadiusPx, guideStrokePaint)
            val gfm = guideTextPaint.fontMetrics
            val guideTextY = guideRect.centerY() - (gfm.ascent + gfm.descent) / 2f
            val label = if (guideRect.width() < guideNarrowThresholdPx) "避让" else "迪迪虾"
            canvas.drawText(label, guideRect.centerX(), guideTextY, guideTextPaint)
        }

        if (plan.lines.isEmpty()) return

        val paint = paint
        val originalStyle = paint.style
        val originalStrokeWidth = paint.strokeWidth
        val originalJoin = paint.strokeJoin
        val originalCap = paint.strokeCap
        val originalColor = paint.color
        val originalAlign = paint.textAlign
        val baseY0 = (paddingTop - fm.top).toFloat()

        paint.textAlign = Paint.Align.LEFT

        if (strokeEnabled) {
            paint.style = Paint.Style.STROKE
            paint.strokeJoin = Paint.Join.ROUND
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeWidth = resolveEffectiveStrokeWidth()
            paint.color = strokeColor
            for (lineIndex in plan.lines.indices) {
                val baselineY = baseY0 + lineIndex * lineAdvance
                val segments = plan.lines[lineIndex].segments
                for (segIndex in segments.indices) {
                    val seg = segments[segIndex]
                    canvas.drawText(seg.text, paddingLeft + seg.x, baselineY, paint)
                }
            }
        }

        paint.style = Paint.Style.FILL
        paint.color = currentTextColor
        for (lineIndex in plan.lines.indices) {
            val baselineY = baseY0 + lineIndex * lineAdvance
            val segments = plan.lines[lineIndex].segments
            for (segIndex in segments.indices) {
                val seg = segments[segIndex]
                canvas.drawText(seg.text, paddingLeft + seg.x, baselineY, paint)
            }
        }

        // KTV sung highlight fill skipping the Didixia gap cleanly
        if (activeKaraoke && karaokeProgress > 0f) {
            var totalSegW = 0f
            for (lineIndex in plan.lines.indices) {
                val segments = plan.lines[lineIndex].segments
                for (segIndex in segments.indices) {
                    totalSegW += segments[segIndex].width
                }
            }
            if (totalSegW > 0f) {
                val targetW = totalSegW * karaokeProgress.coerceIn(0f, 1f)
                var consumedW = 0f
                paint.style = Paint.Style.FILL
                paint.color = karaokeHighlightColor
                outer@ for (lineIndex in plan.lines.indices) {
                    val baselineY = baseY0 + lineIndex * lineAdvance
                    val segments = plan.lines[lineIndex].segments
                    for (segIndex in segments.indices) {
                        if (consumedW >= targetW) break@outer
                        val seg = segments[segIndex]
                        val segLeft = paddingLeft + seg.x
                        if (consumedW + seg.width <= targetW) {
                            canvas.drawText(seg.text, segLeft, baselineY, paint)
                        } else {
                            val clipW = (targetW - consumedW).coerceIn(0f, seg.width)
                            canvas.save()
                            canvas.clipRect(segLeft, baselineY + fm.top, segLeft + clipW, baselineY + fm.bottom)
                            canvas.drawText(seg.text, segLeft, baselineY, paint)
                            canvas.restore()
                        }
                        consumedW += seg.width
                    }
                }
            }
        }

        paint.style = originalStyle
        paint.strokeWidth = originalStrokeWidth
        paint.strokeJoin = originalJoin
        paint.strokeCap = originalCap
        paint.color = originalColor
        paint.textAlign = originalAlign
    }
}
