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
 * Automotive-friendly HSV + HEX custom color picker dialog with live cockpit preview
 * and quick preset grid. Reusable for primary lyric, secondary lyric, and stroke colors.
 */
object ColorPickerDialog {

    private val QUICK_SWATCHES = intArrayOf(
        0xFFFFFFFF.toInt(), 0xFFFFD166.toInt(), 0xFF38BDF8.toInt(), 0xFF2DD4BF.toInt(),
        0xFF4ADE80.toInt(), 0xFFFB923C.toInt(), 0xFFF472B6.toInt(), 0xFFC084FC.toInt(),
        0xFFEF4444.toInt(), 0xFFFACC15.toInt(), 0xFF94A3B8.toInt(), 0xFF000000.toInt()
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

        val hsv = FloatArray(3)
        Color.colorToHSV(initialColor or 0xFF000000.toInt(), hsv)
        var currentColor = Color.HSVToColor(hsv)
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
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f)).apply {
                marginEnd = dp(12f)
            }
        }
        val previewLabel = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = sampleText
            textSize = 15f
            paint.isFakeBoldText = true
            maxLines = 1
        }
        previewBox.addView(colorDot)
        previewBox.addView(previewLabel)
        root.addView(previewBox)

        // 2. HEX input row
        val hexRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12f) }
        }
        val hexPrefix = TextView(context).apply {
            text = "HEX 色值"
            setTextColor(secondaryTextColor)
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(dp(74f), LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val hexInput = EditText(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setTextColor(primaryTextColor)
            textSize = 14f
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(7))
            setText(formatHex(currentColor))
        }
        hexRow.addView(hexPrefix)
        hexRow.addView(hexInput)
        root.addView(hexRow)

        // 3. Hue rainbow bar + Hue Slider
        val hueBar = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(8f)
            ).apply {
                topMargin = dp(12f)
                bottomMargin = dp(2f)
            }
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    0xFFFF0000.toInt(),
                    0xFFFFFF00.toInt(),
                    0xFF00FF00.toInt(),
                    0xFF00FFFF.toInt(),
                    0xFF0000FF.toInt(),
                    0xFFFF00FF.toInt(),
                    0xFFFF0000.toInt()
                )
            ).apply {
                cornerRadius = dpF(4f)
            }
        }
        root.addView(hueBar)

        lateinit var hueSlider: Slider
        lateinit var satSlider: Slider
        lateinit var valSlider: Slider
        lateinit var tvHueVal: TextView
        lateinit var tvSatVal: TextView
        lateinit var tvValVal: TextView

        fun buildSliderRow(label: String, from: Float, to: Float, init: Float): Triple<LinearLayout, Slider, TextView> {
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
                setTextColor(secondaryTextColor)
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(dp(56f), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val slider = Slider(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                valueFrom = from
                valueTo = to
                stepSize = 1f
                value = init.roundToInt().toFloat().coerceIn(from, to)
            }
            val tvVal = TextView(context).apply {
                setTextColor(primaryTextColor)
                textSize = 12f
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(dp(44f), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            row.addView(tvLabel)
            row.addView(slider)
            row.addView(tvVal)
            return Triple(row, slider, tvVal)
        }

        val (hueRow, hs, hVal) = buildSliderRow("色相 H", 0f, 360f, hsv[0])
        val (satRow, ss, sVal) = buildSliderRow("饱和 S", 0f, 100f, hsv[1] * 100f)
        val (valRow, vs, vVal) = buildSliderRow("明度 V", 0f, 100f, hsv[2] * 100f)
        hueSlider = hs
        satSlider = ss
        valSlider = vs
        tvHueVal = hVal
        tvSatVal = sVal
        tvValVal = vVal

        root.addView(hueRow)
        root.addView(satRow)
        root.addView(valRow)

        fun updateVisuals(updateHexText: Boolean) {
            currentColor = Color.HSVToColor(hsv)
            colorDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(currentColor)
                setStroke(dp(2f), Color.WHITE)
            }
            previewLabel.setTextColor(currentColor)
            tvHueVal.text = "${hsv[0].roundToInt()}°"
            tvSatVal.text = "${(hsv[1] * 100f).roundToInt()}%"
            tvValVal.text = "${(hsv[2] * 100f).roundToInt()}%"
            if (updateHexText) {
                syncing = true
                val hex = formatHex(currentColor)
                if (hexInput.text.toString() != hex) {
                    hexInput.setText(hex)
                    hexInput.setSelection(hex.length)
                }
                syncing = false
            }
        }

        hueSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !syncing) {
                hsv[0] = value.coerceIn(0f, 360f)
                updateVisuals(updateHexText = true)
            }
        }
        satSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !syncing) {
                hsv[1] = (value / 100f).coerceIn(0f, 1f)
                updateVisuals(updateHexText = true)
            }
        }
        valSlider.addOnChangeListener { _, value, fromUser ->
            if (fromUser && !syncing) {
                hsv[2] = (value / 100f).coerceIn(0f, 1f)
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
                if (normalized.length == 7) {
                    val parsed = runCatching { Color.parseColor(normalized) }.getOrNull() ?: return
                    Color.colorToHSV(parsed, hsv)
                    syncing = true
                    hueSlider.value = hsv[0].roundToInt().toFloat().coerceIn(0f, 360f)
                    satSlider.value = (hsv[1] * 100f).roundToInt().toFloat().coerceIn(0f, 100f)
                    valSlider.value = (hsv[2] * 100f).roundToInt().toFloat().coerceIn(0f, 100f)
                    syncing = false
                    updateVisuals(updateHexText = false)
                }
            }
        })

        // 4. Quick color grid (2 rows x 6)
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
                        Color.colorToHSV(color, hsv)
                        syncing = true
                        hueSlider.value = hsv[0].roundToInt().toFloat().coerceIn(0f, 360f)
                        satSlider.value = (hsv[1] * 100f).roundToInt().toFloat().coerceIn(0f, 100f)
                        valSlider.value = (hsv[2] * 100f).roundToInt().toFloat().coerceIn(0f, 100f)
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

    fun formatHex(color: Int): String =
        String.format(Locale.US, "#%06X", color and 0x00FFFFFF)
}
