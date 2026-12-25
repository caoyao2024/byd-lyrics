package com.dilink.floatinglyrics.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.dilink.floatinglyrics.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.slider.Slider
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Full RGBA color picker dialog (R 0..255, G 0..255, B 0..255, A 0..255 / 0..100%)
 * with live #AARRGGBB HEX input, rgba() readout, quick swatches, and dark cockpit preview.
 */
object ColorPickerDialog {

    private val QUICK_SWATCHES = intArrayOf(
        0xFFFFFFFF.toInt(), 0xCCFFFFFF.toInt(), 0xFFFFD166.toInt(), 0xFF38BDF8.toInt(),
        0xFF2DD4BF.toInt(), 0xFF4ADE80.toInt(), 0xFFFB923C.toInt(), 0xFFF472B6.toInt(),
        0xFFC084FC.toInt(), 0xFFBAE6FD.toInt(), 0xFF94A3B8.toInt(), 0xFF000000.toInt()
    )

    fun show(
        context: Context,
        title: String,
        initialColor: Int,
        sampleText: String = "车机悬浮歌词颜色预览 · Lyric Preview",
        onColorSelected: (Int) -> Unit
    ) {
        val dm = context.resources.displayMetrics
        fun dp(v: Float): Int = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, dm).roundToInt()
        fun dpF(v: Float): Float = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, dm)

        var r = Color.red(initialColor)
        var g = Color.green(initialColor)
        var b = Color.blue(initialColor)
        var a = Color.alpha(initialColor)
        var currentColor = Color.argb(a, r, g, b)
        var syncing = false

        val primaryTextColor = ContextCompat.getColor(context, R.color.text_primary)
        val secondaryTextColor = ContextCompat.getColor(context, R.color.text_secondary)
        val strokeCardColor = ContextCompat.getColor(context, R.color.stroke_card)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(14f), dp(20f), dp(8f))
        }

        // 1. Live cockpit preview banner
        val previewBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(14f)
                setColor(Color.rgb(12, 20, 34))
                setStroke(dp(1f), strokeCardColor)
            }
        }
        val colorDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f)).apply {
                marginEnd = dp(12f)
            }
        }
        val previewTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val previewLabel = TextView(context).apply {
            text = sampleText
            textSize = 15f
            paint.isFakeBoldText = true
            maxLines = 1
        }
        val tvRgbaReadout = TextView(context).apply {
            textSize = 11f
            setTextColor(0xFF9FB0CC.toInt())
            maxLines = 1
        }
        previewTextCol.addView(previewLabel)
        previewTextCol.addView(tvRgbaReadout)
        previewBox.addView(colorDot)
        previewBox.addView(previewTextCol)
        root.addView(previewBox)

        // 2. #AARRGGBB HEX input row
        val hexRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10f) }
        }
        val hexPrefix = TextView(context).apply {
            text = "RGBA / HEX"
            setTextColor(secondaryTextColor)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(dp(82f), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val hexInput = EditText(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setTextColor(primaryTextColor)
            textSize = 14f
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(9))
            setText(formatHexRgba(currentColor))
        }
        hexRow.addView(hexPrefix)
        hexRow.addView(hexInput)
        root.addView(hexRow)

        fun buildChannelRow(label: String, tintColor: Int, init: Int): Triple<LinearLayout, Slider, TextView> {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2f) }
            }
            val tvLabel = TextView(context).apply {
                text = label
                setTextColor(tintColor)
                textSize = 13f
                paint.isFakeBoldText = true
                layoutParams = LinearLayout.LayoutParams(dp(44f), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val slider = Slider(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                valueFrom = 0f
                valueTo = 255f
                stepSize = 1f
                value = init.coerceIn(0, 255).toFloat()
            }
            val tvVal = TextView(context).apply {
                setTextColor(primaryTextColor)
                textSize = 12f
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(dp(52f), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            row.addView(tvLabel)
            row.addView(slider)
            row.addView(tvVal)
            return Triple(row, slider, tvVal)
        }

        val (rRow, sliderR, tvR) = buildChannelRow("R 红", 0xFFEF4444.toInt(), r)
        val (gRow, sliderG, tvG) = buildChannelRow("G 绿", 0xFF22C55E.toInt(), g)
        val (bRow, sliderB, tvB) = buildChannelRow("B 蓝", 0xFF38BDF8.toInt(), b)
        val (aRow, sliderA, tvA) = buildChannelRow("A 透", secondaryTextColor, a)

        root.addView(rRow)
        root.addView(gRow)
        root.addView(bRow)
        root.addView(aRow)

        fun updateVisuals(updateHexText: Boolean) {
            currentColor = Color.argb(a, r, g, b)
            colorDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(currentColor)
                setStroke(dp(2f), Color.WHITE)
            }
            previewLabel.setTextColor(currentColor)
            val alphaPct = (a * 100f / 255f).roundToInt()
            tvRgbaReadout.text = String.format(Locale.US, "rgba(%d, %d, %d, %.2f)", r, g, b, a / 255f)
            tvR.text = "$r"
            tvG.text = "$g"
            tvB.text = "$b"
            tvA.text = "$alphaPct%"
            if (updateHexText) {
                syncing = true
                val hex = formatHexRgba(currentColor)
                if (hexInput.text.toString() != hex) {
                    hexInput.setText(hex)
                    hexInput.setSelection(hex.length)
                }
                syncing = false
            }
        }

        sliderR.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !syncing) {
                r = value.roundToInt().coerceIn(0, 255)
                updateVisuals(updateHexText = true)
            }
        }
        sliderG.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !syncing) {
                g = value.roundToInt().coerceIn(0, 255)
                updateVisuals(updateHexText = true)
            }
        }
        sliderB.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !syncing) {
                b = value.roundToInt().coerceIn(0, 255)
                updateVisuals(updateHexText = true)
            }
        }
        sliderA.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !syncing) {
                a = value.roundToInt().coerceIn(0, 255)
                updateVisuals(updateHexText = true)
            }
        }

        hexInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val raw = s?.toString()?.trim().orEmpty()
                val normalized = if (raw.startsWith("#")) raw else "#$raw"
                if (normalized.length == 7 || normalized.length == 9) {
                    val parsed = runCatching { Color.parseColor(normalized) }.getOrNull() ?: return
                    r = Color.red(parsed)
                    g = Color.green(parsed)
                    b = Color.blue(parsed)
                    a = if (normalized.length == 9) Color.alpha(parsed) else 255
                    syncing = true
                    sliderR.value = r.toFloat()
                    sliderG.value = g.toFloat()
                    sliderB.value = b.toFloat()
                    sliderA.value = a.toFloat()
                    syncing = false
                    updateVisuals(updateHexText = false)
                }
            }
        })

        // 3. Quick swatch grid (2 rows x 6)
        val quickTitle = TextView(context).apply {
            text = "快捷色板"
            setTextColor(secondaryTextColor)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8f) }
        }
        root.addView(quickTitle)

        for (rowIdx in 0..1) {
            val swatchRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8f) }
            }
            for (colIdx in 0 until 6) {
                val color = QUICK_SWATCHES[rowIdx * 6 + colIdx]
                val dot = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(32f), dp(32f)).apply {
                        marginEnd = dp(10f)
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(color)
                        setStroke(dp(1.5f), strokeCardColor)
                    }
                    setOnClickListener {
                        r = Color.red(color)
                        g = Color.green(color)
                        b = Color.blue(color)
                        a = Color.alpha(color)
                        syncing = true
                        sliderR.value = r.toFloat()
                        sliderG.value = g.toFloat()
                        sliderB.value = b.toFloat()
                        sliderA.value = a.toFloat()
                        syncing = false
                        updateVisuals(updateHexText = true)
                    }
                }
                swatchRow.addView(dot)
            }
            root.addView(swatchRow)
        }

        updateVisuals(updateHexText = true)

        val scroll = ScrollView(context).apply { addView(root) }
        MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton("应用颜色") { _, _ -> onColorSelected(currentColor) }
            .setNegativeButton("取消", null)
            .show()
    }

    fun formatHexRgba(color: Int): String {
        val alpha = Color.alpha(color)
        return if (alpha == 255) {
            String.format(Locale.US, "#%06X", color and 0x00FFFFFF)
        } else {
            String.format(Locale.US, "#%08X", color)
        }
    }

    fun formatShortRgbaBadge(color: Int): String {
        val alphaPct = (Color.alpha(color) * 100f / 255f).roundToInt()
        val rgb = String.format(Locale.US, "#%06X", color and 0x00FFFFFF)
        return if (alphaPct >= 100) "RGBA $rgb" else "RGBA $rgb · $alphaPct%"
    }
}
