package com.dilink.floatinglyrics.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.dilink.floatinglyrics.LyricsApp
import com.dilink.floatinglyrics.R
import com.dilink.floatinglyrics.data.LyricsConfig
import com.dilink.floatinglyrics.data.LyricsPrefs
import com.dilink.floatinglyrics.databinding.ActivityMainBinding
import com.dilink.floatinglyrics.lyrics.LocalLyricsLibrary
import com.dilink.floatinglyrics.media.LyricDisplayState
import com.dilink.floatinglyrics.media.MediaRepository
import com.dilink.floatinglyrics.service.CarNotificationListenerService
import com.dilink.floatinglyrics.service.FloatingLyricService
import com.dilink.floatinglyrics.service.KeepAliveManager
import com.dilink.floatinglyrics.util.BydSystemProbe
import com.dilink.floatinglyrics.util.PanoramaStateReader
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var isUpdatingUi = false
    private val dualPresetViews = mutableListOf<Pair<com.dilink.floatinglyrics.data.DualColorPreset, View>>()
    private val swatchViews = mutableListOf<Pair<Int, View>>()
    private val secondarySwatchViews = mutableListOf<Pair<Int, View>>()
    private val karaokeSwatchViews = mutableListOf<Pair<Int, View>>()
    private val headerSwatchViews = mutableListOf<Pair<Int, View>>()
    private val strokeSwatchViews = mutableListOf<Pair<Int, View>>()
    private var effectButtons: List<Pair<Int, com.google.android.material.button.MaterialButton>> = emptyList()
    private var lastPreviewBgAlpha = -1
    private var lastPreviewPrimaryText = ""
    private var pendingLocalScan = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Foreground notification permission handled gracefully */ }

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && pendingLocalScan) {
            pendingLocalScan = false
            runLocalLyricsScanDialog()
        } else if (!granted) {
            pendingLocalScan = false
            Toast.makeText(this, "未授予存储权限，无法扫描本地/U盘 .lrc 歌词", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LyricsPrefs.init(this)
        MediaRepository.init(this)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupDualColorPresets()
        setupColorSwatches()
        setupSecondaryColorSwatches()
        setupKaraokeColorSwatches()
        setupHeaderColorSwatches()
        setupStrokeColorSwatches()
        bindInteractions()
        observeState()
        requestPostNotificationsIfNeeded()

        if (LyricsPrefs.config.value.overlayEnabled && Settings.canDrawOverlays(this)) {
            FloatingLyricService.start(this)
            KeepAliveManager.syncKeepAliveSchedule(this)
        }
    }

    override fun onResume() {
        super.onResume()
        MediaRepository.startChannels(this)
        MediaRepository.tickWatchdog(this)
        CarNotificationListenerService.requestRebindIfPermitted(this)
        refreshPermissionStatus()
        if (pendingLocalScan && hasStoragePermission()) {
            pendingLocalScan = false
            runLocalLyricsScanDialog()
        }
    }

    private fun requestPostNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun setupDualColorPresets() {
        val row = binding.paneControls.dualPresetRow
        row.removeAllViews()
        dualPresetViews.clear()

        val dotSize = dpToPx(16f).roundToInt()
        val padH = dpToPx(11f).roundToInt()
        val padV = dpToPx(7f).roundToInt()
        val marginEndPx = dpToPx(8f).roundToInt()
        val textColorPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val dotBorder = ContextCompat.getColor(this, R.color.stroke_card)

        for (preset in LyricsConfig.DUAL_COLOR_PRESETS) {
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(padH, padV, padH, padV)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = marginEndPx }
                setOnClickListener {
                    LyricsPrefs.update {
                        it.copy(
                            textColor = preset.primaryColor,
                            secondaryTextColor = preset.secondaryColor
                        )
                    }
                }
            }
            val dot1 = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dotSize, dotSize)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(preset.primaryColor)
                    setStroke(dpToPx(1f).roundToInt().coerceAtLeast(1), dotBorder)
                }
            }
            val dot2 = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                    marginStart = -dpToPx(5f).roundToInt()
                    marginEnd = dpToPx(6f).roundToInt()
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(preset.secondaryColor)
                    setStroke(dpToPx(1f).roundToInt().coerceAtLeast(1), dotBorder)
                }
            }
            val label = TextView(this).apply {
                text = preset.name
                setTextColor(textColorPrimary)
                textSize = 12f
            }
            chip.addView(dot1)
            chip.addView(dot2)
            chip.addView(label)
            row.addView(chip)
            dualPresetViews.add(preset to chip)
        }
    }

    private fun setupColorSwatches() {
        val row = binding.paneControls.colorSwatchRow
        row.removeAllViews()
        swatchViews.clear()

        val sizePx = dpToPx(38f).roundToInt()
        val marginEndPx = dpToPx(10f).roundToInt()

        for (color in LyricsConfig.PRESET_COLORS) {
            val v = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = marginEndPx
                }
                setOnClickListener {
                    LyricsPrefs.update { it.copy(textColor = color) }
                }
            }
            row.addView(v)
            swatchViews.add(color to v)
        }
    }

    private fun setupSecondaryColorSwatches() {
        val row = binding.paneControls.secondaryColorSwatchRow
        row.removeAllViews()
        secondarySwatchViews.clear()

        val sizePx = dpToPx(38f).roundToInt()
        val marginEndPx = dpToPx(10f).roundToInt()

        for (color in LyricsConfig.PRESET_SECONDARY_COLORS) {
            val v = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = marginEndPx
                }
                setOnClickListener {
                    LyricsPrefs.update { it.copy(secondaryTextColor = color) }
                }
            }
            row.addView(v)
            secondarySwatchViews.add(color to v)
        }
    }

    private fun setupKaraokeColorSwatches() {
        val row = binding.paneControls.karaokeColorSwatchRow
        row.removeAllViews()
        karaokeSwatchViews.clear()

        val sizePx = dpToPx(38f).roundToInt()
        val marginEndPx = dpToPx(10f).roundToInt()

        for (color in LyricsConfig.PRESET_COLORS) {
            val v = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = marginEndPx
                }
                setOnClickListener {
                    LyricsPrefs.update { it.copy(karaokeHighlightColor = color, karaokeEnabled = true) }
                }
            }
            row.addView(v)
            karaokeSwatchViews.add(color to v)
        }
    }

    private fun setupHeaderColorSwatches() {
        val row = binding.paneControls.headerColorSwatchRow
        row.removeAllViews()
        headerSwatchViews.clear()

        val sizePx = dpToPx(38f).roundToInt()
        val marginEndPx = dpToPx(10f).roundToInt()

        for (color in LyricsConfig.PRESET_COLORS) {
            val v = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = marginEndPx
                }
                setOnClickListener {
                    LyricsPrefs.update { cfg ->
                        // Preserve current header alpha when clicking an RGB preset swatch
                        val curAlpha = Color.alpha(cfg.headerTextColor).coerceAtLeast(160)
                        val argb = Color.argb(curAlpha, Color.red(color), Color.green(color), Color.blue(color))
                        cfg.copy(headerTextColor = argb)
                    }
                }
            }
            row.addView(v)
            headerSwatchViews.add(color to v)
        }
    }

    private fun setupStrokeColorSwatches() {
        val row = binding.paneControls.strokeColorSwatchRow
        row.removeAllViews()
        strokeSwatchViews.clear()

        val sizePx = dpToPx(38f).roundToInt()
        val marginEndPx = dpToPx(10f).roundToInt()

        for (color in LyricsConfig.PRESET_STROKE_COLORS) {
            val v = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    marginEnd = marginEndPx
                }
                setOnClickListener {
                    LyricsPrefs.update { it.copy(strokeColor = color, strokeEnabled = true) }
                }
            }
            row.addView(v)
            strokeSwatchViews.add(color to v)
        }
    }

    private fun updateDualPresetSelection(primaryColor: Int, secondaryColor: Int) {
        val accentColor = ContextCompat.getColor(this, R.color.accent_primary)
        val borderColor = ContextCompat.getColor(this, R.color.stroke_card)
        val cardElevated = ContextCompat.getColor(this, R.color.bg_card_elevated)
        val cardBg = ContextCompat.getColor(this, R.color.bg_card)
        val strokeSel = dpToPx(2f).roundToInt().coerceAtLeast(2)
        val strokeNorm = dpToPx(1f).roundToInt().coerceAtLeast(1)

        dualPresetViews.forEach { (preset, view) ->
            val selected = preset.primaryColor == primaryColor && preset.secondaryColor == secondaryColor
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpToPx(20f)
                setColor(if (selected) cardElevated else cardBg)
                setStroke(if (selected) strokeSel else strokeNorm, if (selected) accentColor else borderColor)
            }
        }
    }

    private fun updateColorSwatchSelection(selectedColor: Int) {
        updateSwatchListSelection(swatchViews, selectedColor)
    }

    private fun updateSecondaryColorSwatchSelection(selectedColor: Int) {
        updateSwatchListSelection(secondarySwatchViews, selectedColor)
    }

    private fun updateKaraokeColorSwatchSelection(selectedColor: Int) {
        updateSwatchListSelection(karaokeSwatchViews, selectedColor)
    }

    private fun updateHeaderColorSwatchSelection(selectedColor: Int) {
        updateSwatchListSelection(headerSwatchViews, selectedColor)
    }

    private fun updateEffectButtonSelection(selectedEffect: Int) {
        val accent = ContextCompat.getColor(this, R.color.accent_primary)
        val onPrimary = ContextCompat.getColor(this, R.color.accent_on_primary)
        val textPrimary = ContextCompat.getColor(this, R.color.text_primary)
        val strokeColor = ContextCompat.getColor(this, R.color.stroke_card)

        effectButtons.forEach { (effectId, btn) ->
            val selected = effectId == selectedEffect
            btn.setBackgroundColor(if (selected) accent else Color.TRANSPARENT)
            btn.setTextColor(if (selected) onPrimary else textPrimary)
            btn.strokeColor = android.content.res.ColorStateList.valueOf(if (selected) accent else strokeColor)
        }
    }

    private fun updateStrokeColorSwatchSelection(selectedColor: Int) {
        updateSwatchListSelection(strokeSwatchViews, selectedColor)
    }

    private fun updateSwatchListSelection(views: List<Pair<Int, View>>, selectedColor: Int) {
        val strokeSelected = dpToPx(3.5f).roundToInt()
        val strokeNormal = dpToPx(1.5f).roundToInt()
        val accentColor = ContextCompat.getColor(this, R.color.accent_primary)
        val borderColor = ContextCompat.getColor(this, R.color.stroke_card)

        views.forEach { (color, view) ->
            val selected = (color and 0x00FFFFFF) == (selectedColor and 0x00FFFFFF)
            view.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(
                    if (selected) strokeSelected else strokeNormal,
                    if (selected) accentColor else borderColor
                )
            }
            view.scaleX = if (selected) 1.10f else 1.0f
            view.scaleY = if (selected) 1.10f else 1.0f
        }
    }

    private fun bindInteractions() {
        val status = binding.paneStatus
        val ctrl = binding.paneControls

        // Master Floating Lyrics Switch
        status.switchMasterOverlay.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            if (isChecked) {
                if (!Settings.canDrawOverlays(this)) {
                    isUpdatingUi = true
                    status.switchMasterOverlay.isChecked = false
                    isUpdatingUi = false
                    Toast.makeText(this, "请先授予「悬浮窗权限」后再开启", Toast.LENGTH_LONG).show()
                    openOverlayPermissionSettings()
                    return@setOnCheckedChangeListener
                }
                LyricsPrefs.update { it.copy(overlayEnabled = true) }
                FloatingLyricService.start(this)
                KeepAliveManager.syncKeepAliveSchedule(this)
                if (!CarNotificationListenerService.isPermissionGranted(this)) {
                    Toast.makeText(this, "悬浮窗已开启 · 四通道监听已就绪", Toast.LENGTH_SHORT).show()
                }
            } else {
                LyricsPrefs.update { it.copy(overlayEnabled = false) }
                KeepAliveManager.syncKeepAliveSchedule(this)
                FloatingLyricService.stop(this)
            }
            refreshPermissionStatus()
        }

        // Demo preview toggle
        status.btnDemoPreview.setOnClickListener {
            val currentlyDemo = MediaRepository.snapshot.value.isDemoMode
            if (!currentlyDemo) {
                if (Settings.canDrawOverlays(this) && !LyricsPrefs.config.value.overlayEnabled) {
                    LyricsPrefs.update { it.copy(overlayEnabled = true) }
                    FloatingLyricService.start(this)
                    KeepAliveManager.syncKeepAliveSchedule(this)
                }
                MediaRepository.setDemoMode(true)
            } else {
                MediaRepository.setDemoMode(false)
            }
        }

        status.btnNextCandidate.setOnClickListener { anchor ->
            showLyricSourceDropdown(anchor)
        }

        // Time offset nudge
        status.btnOffsetMinus.setOnClickListener {
            LyricsPrefs.update { it.copy(lyricOffsetMs = (it.lyricOffsetMs - 500L).coerceAtLeast(-15_000L)) }
        }
        status.btnOffsetPlus.setOnClickListener {
            LyricsPrefs.update { it.copy(lyricOffsetMs = (it.lyricOffsetMs + 500L).coerceAtMost(15_000L)) }
        }
        status.btnOffsetReset.setOnClickListener {
            LyricsPrefs.update { it.copy(lyricOffsetMs = 0L) }
        }

        // Permissions, 4-Channel Config & Auto-Start / Keep-Alive
        status.btnGrantOverlay.setOnClickListener { openOverlayPermissionSettings() }
        status.btnGrantNotif.setOnClickListener { openChannelConfigDialog() }
        status.btnGrantAutoStart.setOnClickListener { openAutoStartMenuDialog() }
        status.btnDiagnostics.setOnClickListener { showDiagnosticsDialog() }

        // Font size controls
        ctrl.sliderFontSize.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                LyricsPrefs.update { it.copy(fontSizeSp = value) }
            }
        }
        ctrl.btnFontDecrease.setOnClickListener {
            LyricsPrefs.update { cfg ->
                cfg.copy(fontSizeSp = (cfg.fontSizeSp - 2f).coerceAtLeast(LyricsConfig.MIN_FONT_SP))
            }
        }
        ctrl.btnFontIncrease.setOnClickListener {
            LyricsPrefs.update { cfg ->
                cfg.copy(fontSizeSp = (cfg.fontSizeSp + 2f).coerceAtMost(LyricsConfig.MAX_FONT_SP))
            }
        }
        ctrl.sliderSecondaryFontSize.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                LyricsPrefs.update { it.copy(secondaryFontSizeSp = value) }
            }
        }
        ctrl.sliderLetterSpacing.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                LyricsPrefs.update { it.copy(letterSpacingEm = value.roundToInt() / 100f) }
            }
        }
        ctrl.sliderLineSpacing.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                LyricsPrefs.update { it.copy(lineSpacingDp = value) }
            }
        }

        // Didixia first-line voice avatar avoidance controls
        ctrl.switchDidixiaAvoid.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) {
                LyricsPrefs.update { it.copy(didixiaAvoidEnabled = isChecked) }
            }
        }
        ctrl.sliderDidixiaOffset.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                LyricsPrefs.update { it.copy(didixiaOffsetDp = value) }
            }
        }
        ctrl.btnDidixiaOffsetLeft.setOnClickListener {
            LyricsPrefs.update { cfg ->
                cfg.copy(
                    didixiaOffsetDp = (cfg.didixiaOffsetDp - 5f)
                        .coerceAtLeast(LyricsConfig.MIN_DIDIXIA_OFFSET_DP)
                )
            }
        }
        ctrl.btnDidixiaOffsetReset.setOnClickListener {
            LyricsPrefs.update { it.copy(didixiaOffsetDp = 0f) }
        }
        ctrl.btnDidixiaOffsetRight.setOnClickListener {
            LyricsPrefs.update { cfg ->
                cfg.copy(
                    didixiaOffsetDp = (cfg.didixiaOffsetDp + 5f)
                        .coerceAtMost(LyricsConfig.MAX_DIDIXIA_OFFSET_DP)
                )
            }
        }
        ctrl.sliderDidixiaGapWidth.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                LyricsPrefs.update { it.copy(didixiaGapWidthDp = value) }
            }
        }
        status.tvPreviewPrimary.addOnLayoutChangeListener { v, left, _, right, _, oldLeft, _, oldRight, _ ->
            val newW = right - left
            val oldW = oldRight - oldLeft
            if (newW > 0 && newW != oldW) {
                val cfg = LyricsPrefs.config.value
                if (cfg.didixiaAvoidEnabled) {
                    v.post { updatePreviewDidixiaMetrics(cfg) }
                }
            }
        }

        // Position presets
        ctrl.btnPosTopCenter.setOnClickListener { updateCurrentOrientationPos(0.50f, 0.06f) }
        ctrl.btnPosTopLeft.setOnClickListener { updateCurrentOrientationPos(0.10f, 0.06f) }
        ctrl.btnPosMiddle.setOnClickListener { updateCurrentOrientationPos(0.50f, 0.45f) }
        ctrl.btnPosBottom.setOnClickListener { updateCurrentOrientationPos(0.50f, 0.88f) }

        // Position X / Y / Width sliders
        ctrl.sliderPosX.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                val normX = (value / 100f).coerceIn(0f, 1f)
                val isLand = isLandscape()
                LyricsPrefs.update { cfg ->
                    if (isLand) cfg.copy(posXLand = normX) else cfg.copy(posXPort = normX)
                }
            }
        }
        ctrl.sliderPosY.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                val normY = (value / 100f).coerceIn(LyricsConfig.MIN_POS_Y, LyricsConfig.MAX_POS_Y)
                val isLand = isLandscape()
                LyricsPrefs.update { cfg ->
                    if (isLand) cfg.copy(posYLand = normY) else cfg.copy(posYPort = normY)
                }
            }
        }
        ctrl.sliderWidth.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                LyricsPrefs.update { it.copy(maxWidthPercent = value.roundToInt()) }
            }
        }
        ctrl.sliderOverlayHeight.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                val snapped = value.roundToInt()
                val heightDp = if (snapped < LyricsConfig.MIN_OVERLAY_HEIGHT_DP) 0 else snapped
                LyricsPrefs.update { it.copy(overlayHeightDp = heightDp) }
            }
        }

        // Lock position switch
        ctrl.switchLockPosition.setOnCheckedChangeListener { _, isChecked ->
            if (isUpdatingUi) return@setOnCheckedChangeListener
            LyricsPrefs.update { it.copy(locked = isChecked) }
            Toast.makeText(
                this,
                if (isChecked) getString(R.string.locked_toast) else getString(R.string.unlocked_toast),
                Toast.LENGTH_SHORT
            ).show()
        }

        // Multi-line count (1-5 lines)
        ctrl.toggleLineCount.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || isUpdatingUi) return@addOnButtonCheckedListener
            val count = when (checkedId) {
                R.id.btnLines1 -> 1
                R.id.btnLines2 -> 2
                R.id.btnLines3 -> 3
                R.id.btnLines4 -> 4
                R.id.btnLines5 -> 5
                else -> 2
            }
            LyricsPrefs.update { it.copy(lyricLineCount = count) }
        }

        // Custom RGBA color pickers (primary, secondary, header, stroke)
        ctrl.btnPickPrimaryColor.setOnClickListener {
            val cur = LyricsPrefs.config.value.textColor
            ColorPickerDialog.show(
                context = this,
                title = "当前播放歌词颜色 (RGBA)",
                initialColor = cur,
                sampleText = "当前播放歌词效果预览"
            ) { picked ->
                LyricsPrefs.update { it.copy(textColor = picked) }
            }
        }
        ctrl.btnPickSecondaryColor.setOnClickListener {
            val cur = LyricsPrefs.config.value.secondaryTextColor
            ColorPickerDialog.show(
                context = this,
                title = "待播放歌词颜色 (RGBA)",
                initialColor = cur,
                sampleText = "下一句待播放歌词预告效果"
            ) { picked ->
                LyricsPrefs.update { it.copy(secondaryTextColor = picked) }
            }
        }
        ctrl.switchKaraoke.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) {
                LyricsPrefs.update { it.copy(karaokeEnabled = isChecked) }
                if (isChecked &&
                    LyricsPrefs.config.value.preferredLyricSource == LyricsConfig.SOURCE_AUTO &&
                    !MediaRepository.displayState.value.isWordTimedKaraoke
                ) {
                    MediaRepository.retryLyricLookup(forceRefresh = false)
                }
            }
        }
        ctrl.btnPickKaraokeColor.setOnClickListener {
            val cur = LyricsPrefs.config.value.karaokeHighlightColor
            ColorPickerDialog.show(
                context = this,
                title = "KTV 已唱高亮颜色 (RGBA)",
                initialColor = cur,
                sampleText = "KTV 逐字高亮扫光颜色预览"
            ) { picked ->
                LyricsPrefs.update { it.copy(karaokeHighlightColor = picked, karaokeEnabled = true) }
            }
        }
        ctrl.btnPickHeaderColor.setOnClickListener {
            val cur = LyricsPrefs.config.value.headerTextColor
            ColorPickerDialog.show(
                context = this,
                title = "歌名与歌手颜色 (RGBA)",
                initialColor = cur,
                sampleText = "♪ 歌名与歌手标题预览"
            ) { picked ->
                LyricsPrefs.update { it.copy(headerTextColor = picked) }
            }
        }
        ctrl.btnPickStrokeColor.setOnClickListener {
            val cur = LyricsPrefs.config.value.strokeColor
            ColorPickerDialog.show(
                context = this,
                title = "文本外描边颜色 (RGBA)",
                initialColor = cur,
                sampleText = "外描边色彩预览"
            ) { picked ->
                LyricsPrefs.update { it.copy(strokeColor = picked, strokeEnabled = true) }
            }
        }

        // Style, Header & Text Stroke controls
        ctrl.toggleGravity.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || isUpdatingUi) return@addOnButtonCheckedListener
            val gravity = when (checkedId) {
                R.id.btnGravityLeft -> LyricsConfig.GRAVITY_LEFT
                R.id.btnGravityRight -> LyricsConfig.GRAVITY_RIGHT
                else -> LyricsConfig.GRAVITY_CENTER
            }
            LyricsPrefs.update { it.copy(textGravity = gravity) }
        }

        ctrl.sliderBgAlpha.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                LyricsPrefs.update { it.copy(bgAlphaPercent = value.roundToInt()) }
            }
        }

        ctrl.switchShowSongInfo.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) LyricsPrefs.update { it.copy(showSongInfo = isChecked) }
        }
        ctrl.sliderHeaderFontSize.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                LyricsPrefs.update { it.copy(headerFontSizeSp = value) }
            }
        }
        ctrl.switchHeaderBold.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) LyricsPrefs.update { it.copy(headerBold = isChecked) }
        }
        ctrl.switchStroke.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) LyricsPrefs.update { it.copy(strokeEnabled = isChecked) }
        }
        ctrl.sliderStrokeWidth.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                LyricsPrefs.update { it.copy(strokeWidthDp = value) }
            }
        }

        // 6 Popular Lyric Transition Effects
        effectButtons = listOf(
            LyricsConfig.EFFECT_FLIP_3D to ctrl.btnEffectFlip3d,
            LyricsConfig.EFFECT_FADE to ctrl.btnEffectFade,
            LyricsConfig.EFFECT_SLIDE_UP to ctrl.btnEffectSlideUp,
            LyricsConfig.EFFECT_SCALE_POP to ctrl.btnEffectScalePop,
            LyricsConfig.EFFECT_GLIDE_HORIZONTAL to ctrl.btnEffectGlide,
            LyricsConfig.EFFECT_SPRING_DROP to ctrl.btnEffectSpringDrop
        )
        effectButtons.forEach { (effectId, btn) ->
            btn.setOnClickListener {
                LyricsPrefs.update { it.copy(lyricTransitionEffect = effectId) }
                triggerPreviewEffectDemo(effectId)
            }
        }
        ctrl.btnPreviewEffect.setOnClickListener {
            triggerPreviewEffectDemo(LyricsPrefs.config.value.lyricTransitionEffect)
        }

        // BYD DiLink settings
        ctrl.toggleThemeMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked || isUpdatingUi) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.btnThemeDark -> LyricsConfig.THEME_DARK
                R.id.btnThemeLight -> LyricsConfig.THEME_LIGHT
                else -> LyricsConfig.THEME_FOLLOW_SYSTEM
            }
            if (LyricsPrefs.config.value.themeMode != mode) {
                LyricsPrefs.update { it.copy(themeMode = mode) }
                LyricsApp.applyNightMode(mode)
            }
        }

        ctrl.switchHidePaused.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) LyricsPrefs.update { it.copy(hideWhenPaused = isChecked) }
        }
        ctrl.switchAutoBoot.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) {
                LyricsPrefs.update { it.copy(autoStartOnBoot = isChecked) }
                refreshPermissionStatus()
            }
        }
        ctrl.switchHideOnPano.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) {
                LyricsPrefs.update { it.copy(hideOnPanorama = isChecked) }
                FloatingLyricService.sync(this)
            }
        }
        ctrl.switchKeepAlive.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) {
                LyricsPrefs.update { it.copy(keepAliveEnabled = isChecked) }
                KeepAliveManager.syncKeepAliveSchedule(this)
                refreshPermissionStatus()
            }
        }
        ctrl.switchOnlineLyrics.setOnCheckedChangeListener { _, isChecked ->
            if (!isUpdatingUi) {
                LyricsPrefs.update { it.copy(onlineLyricsEnabled = isChecked) }
                if (isChecked) MediaRepository.retryLyricLookup()
            }
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    LyricsPrefs.config.collectLatest { cfg ->
                        renderConfig(cfg)
                        renderPreview(MediaRepository.displayState.value, cfg)
                    }
                }
                launch {
                    MediaRepository.displayState.collectLatest { state ->
                        renderPreview(state, LyricsPrefs.config.value)
                    }
                }
                launch {
                    MediaRepository.snapshot.collectLatest { snap ->
                        binding.paneStatus.btnDemoPreview.text =
                            if (snap.isDemoMode) "停止模拟预览" else "开启模拟预览"
                        val summary = if (snap.title.isNotBlank()) {
                            val artistPart = if (snap.artist.isNotBlank()) " - ${snap.artist}" else ""
                            "当前曲目：${snap.title}$artistPart（来源：${snap.appLabel.ifBlank { snap.sourceChannel }}）"
                        } else {
                            "当前曲目：等待车机自带音乐播放…"
                        }
                        binding.paneStatus.tvTrackSummary.text = summary
                    }
                }
                launch {
                    MediaRepository.channelStatus.collectLatest {
                        refreshPermissionStatus()
                    }
                }
                launch {
                    MediaRepository.listenerConnected.collectLatest {
                        refreshPermissionStatus()
                    }
                }
                launch {
                    while (true) {
                        MediaRepository.refreshDisplayState()
                        val cfg = LyricsPrefs.config.value
                        if (cfg.karaokeEnabled) {
                            renderPreview(MediaRepository.displayState.value, cfg)
                            kotlinx.coroutines.delay(45L)
                        } else {
                            kotlinx.coroutines.delay(300L)
                        }
                    }
                }
            }
        }
    }

    private fun renderConfig(cfg: LyricsConfig) {
        isUpdatingUi = true
        val status = binding.paneStatus
        val ctrl = binding.paneControls

        status.switchMasterOverlay.isChecked = cfg.overlayEnabled && Settings.canDrawOverlays(this)
        val offsetSec = cfg.lyricOffsetMs / 1000.0
        status.tvOffsetLabel.text = String.format(Locale.US, "歌词时间偏移：%+.1fs", offsetSec)

        ctrl.tvFontSizeValue.text = "${cfg.fontSizeSp.roundToInt()} sp"
        ctrl.sliderFontSize.value = cfg.fontSizeSp.coerceIn(LyricsConfig.MIN_FONT_SP, LyricsConfig.MAX_FONT_SP)

        val secSp = cfg.secondaryFontSizeSp.roundToInt()
            .coerceIn(LyricsConfig.MIN_SECONDARY_FONT_SP.toInt(), LyricsConfig.MAX_SECONDARY_FONT_SP.toInt())
        ctrl.sliderSecondaryFontSize.value = secSp.toFloat()
        ctrl.tvSecondaryFontSizeValue.text = "$secSp sp"

        // Snap typography and Didixia sliders to exact integer multiples of stepSize
        val lsSteps = ((cfg.letterSpacingEm * 100f / 2f).roundToInt() * 2).coerceIn(0, 40)
        ctrl.sliderLetterSpacing.value = lsSteps.toFloat()
        ctrl.tvLetterSpacingValue.text = String.format(Locale.US, "%.2f em", lsSteps / 100f)

        val lineSp = cfg.lineSpacingDp.roundToInt().coerceIn(0, 32)
        ctrl.sliderLineSpacing.value = lineSp.toFloat()
        ctrl.tvLineSpacingValue.text = "$lineSp dp"

        val isLand = isLandscape()
        val xPct = ((if (isLand) cfg.posXLand else cfg.posXPort) * 100f).roundToInt().coerceIn(0, 100)
        val yPct = ((if (isLand) cfg.posYLand else cfg.posYPort) * 100f).roundToInt().coerceIn(-5, 100)
        ctrl.sliderPosX.value = xPct.toFloat()
        ctrl.tvPosXValue.text = "$xPct%"
        ctrl.sliderPosY.value = yPct.toFloat()
        ctrl.tvPosYValue.text = "$yPct%"

        ctrl.sliderWidth.value = cfg.maxWidthPercent.toFloat().coerceIn(45f, 95f)
        ctrl.tvWidthValue.text = "${cfg.maxWidthPercent}%"

        val heightSliderVal = if (cfg.overlayHeightDp <= 0) {
            50
        } else {
            ((cfg.overlayHeightDp / 10f).roundToInt() * 10)
                .coerceIn(LyricsConfig.MIN_OVERLAY_HEIGHT_DP, LyricsConfig.MAX_OVERLAY_HEIGHT_DP)
        }
        ctrl.sliderOverlayHeight.value = heightSliderVal.toFloat()
        ctrl.tvOverlayHeightValue.text = if (cfg.overlayHeightDp <= 0) "自动固定" else "${heightSliderVal} dp"

        ctrl.switchLockPosition.isChecked = cfg.locked

        // Didixia first-line avoidance controls
        ctrl.switchDidixiaAvoid.isChecked = cfg.didixiaAvoidEnabled
        ctrl.didixiaOptionsContainer.visibility = if (cfg.didixiaAvoidEnabled) View.VISIBLE else View.GONE
        val offsetSnap = ((cfg.didixiaOffsetDp / 5f).roundToInt() * 5).coerceIn(-400, 400)
        ctrl.sliderDidixiaOffset.value = offsetSnap.toFloat()
        ctrl.tvDidixiaOffsetValue.text = if (offsetSnap == 0) {
            "0 dp"
        } else {
            String.format(Locale.US, "%+d dp", offsetSnap)
        }
        val gapSnap = ((cfg.didixiaGapWidthDp / 4f).roundToInt() * 4).coerceIn(32, 200)
        ctrl.sliderDidixiaGapWidth.value = gapSnap.toFloat()
        ctrl.tvDidixiaGapWidthValue.text = "$gapSnap dp"
        val targetRowLabel = if (cfg.showSongInfo) "顶部歌名行" else "首行歌词"
        ctrl.tvDidixiaHint.text = String.format(
            Locale.US,
            "当前避让目标：%s · 留白约 %.1f 个汉字宽（偏移基于悬浮框水平中心）",
            targetRowLabel,
            gapSnap / cfg.fontSizeSp.coerceAtLeast(16f)
        )

        updateDualPresetSelection(cfg.textColor, cfg.secondaryTextColor)
        updateColorSwatchSelection(cfg.textColor)
        updateSecondaryColorSwatchSelection(cfg.secondaryTextColor)
        updateKaraokeColorSwatchSelection(cfg.karaokeHighlightColor)
        updateHeaderColorSwatchSelection(cfg.headerTextColor)
        ctrl.btnPickPrimaryColor.text = ColorPickerDialog.formatShortRgbaBadge(cfg.textColor)
        ctrl.btnPickSecondaryColor.text = ColorPickerDialog.formatShortRgbaBadge(cfg.secondaryTextColor)
        ctrl.switchKaraoke.isChecked = cfg.karaokeEnabled
        ctrl.karaokeOptionsContainer.visibility = if (cfg.karaokeEnabled) View.VISIBLE else View.GONE
        ctrl.btnPickKaraokeColor.text = ColorPickerDialog.formatShortRgbaBadge(cfg.karaokeHighlightColor)
        ctrl.btnPickHeaderColor.text = ColorPickerDialog.formatShortRgbaBadge(cfg.headerTextColor)

        val lineBtnId = when (cfg.lyricLineCount) {
            1 -> R.id.btnLines1
            2 -> R.id.btnLines2
            3 -> R.id.btnLines3
            4 -> R.id.btnLines4
            else -> R.id.btnLines5
        }
        if (ctrl.toggleLineCount.checkedButtonId != lineBtnId) {
            ctrl.toggleLineCount.check(lineBtnId)
        }

        val gravBtnId = when (cfg.textGravity) {
            LyricsConfig.GRAVITY_LEFT -> R.id.btnGravityLeft
            LyricsConfig.GRAVITY_RIGHT -> R.id.btnGravityRight
            else -> R.id.btnGravityCenter
        }
        if (ctrl.toggleGravity.checkedButtonId != gravBtnId) {
            ctrl.toggleGravity.check(gravBtnId)
        }

        ctrl.sliderBgAlpha.value = cfg.bgAlphaPercent.toFloat().coerceIn(0f, 85f)
        ctrl.tvBgAlphaValue.text = "${cfg.bgAlphaPercent}%"

        // Song header style sync
        ctrl.switchShowSongInfo.isChecked = cfg.showSongInfo
        ctrl.headerOptionsContainer.visibility = if (cfg.showSongInfo) View.VISIBLE else View.GONE
        val headerSp = cfg.headerFontSizeSp.roundToInt()
            .coerceIn(LyricsConfig.MIN_HEADER_FONT_SP.toInt(), LyricsConfig.MAX_HEADER_FONT_SP.toInt())
        ctrl.sliderHeaderFontSize.value = headerSp.toFloat()
        ctrl.tvHeaderFontSizeValue.text = "$headerSp sp"
        ctrl.switchHeaderBold.isChecked = cfg.headerBold

        // Text stroke config sync (snap to exact 0.5f step so Material Slider never throws)
        ctrl.switchStroke.isChecked = cfg.strokeEnabled
        ctrl.strokeOptionsContainer.visibility = if (cfg.strokeEnabled) View.VISIBLE else View.GONE
        val snappedStroke = (((cfg.strokeWidthDp * 2f).roundToInt()) / 2f)
            .coerceIn(LyricsConfig.MIN_STROKE_DP, LyricsConfig.MAX_STROKE_DP)
        ctrl.sliderStrokeWidth.value = snappedStroke
        ctrl.tvStrokeWidthValue.text = String.format(Locale.US, "%.1f dp", snappedStroke)
        updateStrokeColorSwatchSelection(cfg.strokeColor)
        ctrl.btnPickStrokeColor.text = ColorPickerDialog.formatShortRgbaBadge(cfg.strokeColor)

        updateEffectButtonSelection(cfg.lyricTransitionEffect)

        val themeBtnId = when (cfg.themeMode) {
            LyricsConfig.THEME_DARK -> R.id.btnThemeDark
            LyricsConfig.THEME_LIGHT -> R.id.btnThemeLight
            else -> R.id.btnThemeAuto
        }
        if (ctrl.toggleThemeMode.checkedButtonId != themeBtnId) {
            ctrl.toggleThemeMode.check(themeBtnId)
        }

        ctrl.switchHidePaused.isChecked = cfg.hideWhenPaused
        ctrl.switchAutoBoot.isChecked = cfg.autoStartOnBoot
        ctrl.switchHideOnPano.isChecked = cfg.hideOnPanorama
        ctrl.switchKeepAlive.isChecked = cfg.keepAliveEnabled
        ctrl.switchOnlineLyrics.isChecked = cfg.onlineLyricsEnabled
        isUpdatingUi = false
    }

    private fun triggerPreviewEffectDemo(effect: Int) {
        val status = binding.paneStatus
        val currentText = status.tvPreviewPrimary.text?.toString().orEmpty()
            .ifBlank { "比亚迪车机平板悬浮歌词预览" }
        LyricTransitionAnimator.applyPrimaryTransition(
            view = status.tvPreviewPrimary,
            newText = currentText,
            effect = effect,
            animateNow = true
        )
    }

    private fun updatePreviewDidixiaMetrics(cfg: LyricsConfig) {
        val status = binding.paneStatus
        val refWidth = maxOf(status.tvPreviewPrimary.width, status.tvPreviewHeader.width)
        val estOverlayW = (resources.displayMetrics.widthPixels * cfg.maxWidthPercent / 100f)
            .coerceAtLeast(dpToPx(260f))
        val offsetRatio = if (refWidth > 0) {
            (refWidth / estOverlayW).coerceIn(0.45f, 1.0f)
        } else {
            0.65f
        }
        val offsetPx = dpToPx(cfg.didixiaOffsetDp) * offsetRatio
        status.tvPreviewHeader.didixiaOffsetPx = offsetPx
        status.tvPreviewPrimary.didixiaOffsetPx = offsetPx
    }

    private fun showLyricSourceDropdown(anchor: View) {
        val popup = androidx.appcompat.widget.PopupMenu(this, anchor)
        val curMode = LyricsPrefs.config.value.preferredLyricSource
        val modes = listOf(
            LyricsConfig.SOURCE_AUTO,
            LyricsConfig.SOURCE_KUGOU,
            LyricsConfig.SOURCE_NETEASE,
            LyricsConfig.SOURCE_KUGOU_LRC,
            LyricsConfig.SOURCE_LRCCX,
            LyricsConfig.SOURCE_LRCLIB,
            LyricsConfig.SOURCE_EMBEDDED,
            LyricsConfig.SOURCE_LOCAL
        )
        modes.forEachIndexed { idx, mode ->
            val prefix = if (mode == curMode) "✓ " else "   "
            popup.menu.add(0, mode, idx, "$prefix${LyricsConfig.sourceFullLabel(mode)}")
        }
        val state = MediaRepository.displayState.value
        val nextCandId = 1001
        var actionOrder = modes.size
        if (state.candidateCount > 1) {
            popup.menu.add(
                1,
                nextCandId,
                actionOrder++,
                "⇄ 切换同源下一候选 (${state.candidateIndex + 1}/${state.candidateCount})"
            )
        }
        val rematchId = 1000
        popup.menu.add(1, rematchId, actionOrder, "↻ 重新匹配当前歌曲歌词")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                nextCandId -> {
                    MediaRepository.switchToNextCandidate()
                    Toast.makeText(this, "已切换同源下一份歌词候选", Toast.LENGTH_SHORT).show()
                    true
                }
                rematchId -> {
                    MediaRepository.retryLyricLookup(forceRefresh = true)
                    Toast.makeText(this, "正在重新联网匹配当前歌曲歌词…", Toast.LENGTH_SHORT).show()
                    true
                }
                else -> {
                    val chosenMode = item.itemId
                    LyricsPrefs.update { it.copy(preferredLyricSource = chosenMode) }
                    MediaRepository.applyPreferredSource(chosenMode)
                    Toast.makeText(
                        this,
                        "已切换歌词源：${LyricsConfig.sourceShortLabel(chosenMode)}",
                        Toast.LENGTH_SHORT
                    ).show()
                    true
                }
            }
        }
        popup.show()
    }

    private fun renderPreview(state: LyricDisplayState, cfg: LyricsConfig) {
        val status = binding.paneStatus
        val ktvBadgeSuffix = if (cfg.karaokeEnabled && state.karaokeProgress >= 0f) {
            if (state.isWordTimedKaraoke) " · KTV真逐字" else " · KTV扫光"
        } else {
            ""
        }
        status.tvSourceBadge.text = "${state.sourceLabel}$ktvBadgeSuffix"
        status.btnNextCandidate.text = "歌词源：${LyricsConfig.sourceShortLabel(cfg.preferredLyricSource)} ▾"

        val gravity = when (cfg.textGravity) {
            LyricsConfig.GRAVITY_LEFT -> Gravity.START
            LyricsConfig.GRAVITY_RIGHT -> Gravity.END
            else -> Gravity.CENTER_HORIZONTAL
        }

        val previewScale = 0.78f
        val baseStrokePx = dpToPx(cfg.strokeWidthDp) * previewScale
        val lineSpacingPreviewPx = dpToPx(cfg.lineSpacingDp) * previewScale
        val primaryTopMarginPx = (dpToPx((cfg.lineSpacingDp * 0.5f).coerceAtLeast(2f)) * previewScale).roundToInt()
        val secondaryTopMarginPx = lineSpacingPreviewPx.roundToInt()
        val previewGapPx = dpToPx(cfg.didixiaGapWidthDp) * previewScale
        val headerVisible = cfg.showSongInfo

        status.tvPreviewHeader.apply {
            visibility = if (headerVisible) View.VISIBLE else View.GONE
            this.gravity = gravity
            letterSpacing = cfg.letterSpacingEm * 0.5f
            didixiaAvoidEnabled = cfg.didixiaAvoidEnabled && headerVisible
            didixiaGapWidthPx = previewGapPx
            showDidixiaGuide = headerVisible
            strokeEnabled = cfg.strokeEnabled
            strokeColor = cfg.strokeColor
            strokeWidthPx = baseStrokePx * 0.65f
            setTextColor(cfg.headerTextColor)
            typeface = if (cfg.headerBold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextSize(TypedValue.COMPLEX_UNIT_SP, (cfg.headerFontSizeSp * previewScale).coerceIn(9f, 24f))
            text = state.songHeader.ifBlank { "♪ 比亚迪车机自带音乐 · 顶部歌名行" }
        }

        val targetPreviewText = state.primaryLine.ifBlank { "比亚迪车机平板悬浮歌词预览" }
        status.tvPreviewPrimary.apply {
            this.gravity = gravity
            letterSpacing = cfg.letterSpacingEm
            extraLineSpacingPx = lineSpacingPreviewPx
            (layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                if (lp.topMargin != primaryTopMarginPx) {
                    lp.topMargin = primaryTopMarginPx
                    layoutParams = lp
                }
            }
            didixiaAvoidEnabled = cfg.didixiaAvoidEnabled && !headerVisible
            didixiaGapWidthPx = previewGapPx
            showDidixiaGuide = !headerVisible
            strokeEnabled = cfg.strokeEnabled
            strokeColor = cfg.strokeColor
            strokeWidthPx = baseStrokePx
            setTextColor(cfg.textColor)
            karaokeEnabled = cfg.karaokeEnabled
            karaokeHighlightColor = cfg.karaokeHighlightColor
            karaokeProgress = if (cfg.karaokeEnabled) {
                if (state.hasActiveTrack) {
                    state.karaokeProgress
                } else {
                    (android.os.SystemClock.elapsedRealtime() % 3_600L) / 3_600f
                }
            } else {
                -1f
            }
            setTextSize(TypedValue.COMPLEX_UNIT_SP, (cfg.fontSizeSp * previewScale).coerceIn(14f, 36f))
            if (targetPreviewText != lastPreviewPrimaryText) {
                val hadPrev = lastPreviewPrimaryText.isNotEmpty()
                lastPreviewPrimaryText = targetPreviewText
                LyricTransitionAnimator.applyPrimaryTransition(
                    view = this,
                    newText = targetPreviewText,
                    effect = cfg.lyricTransitionEffect,
                    animateNow = hadPrev
                )
            }
        }

        updatePreviewDidixiaMetrics(cfg)

        val previewUpcomingViews = listOf(
            status.tvPreviewSecondary,
            status.tvPreviewSecondary2,
            status.tvPreviewSecondary3,
            status.tvPreviewSecondary4
        )
        val previewFallbacks = listOf(
            "下一句歌词自动预告 · 支持自由拖动",
            "第三行歌词预览 · 支持 1-5 行展示",
            "第四行歌词预览 · 渐变透明层次感",
            "第五行歌词预览 · 行车一眼全掌握"
        )
        val maxUpcoming = (cfg.lyricLineCount - 1).coerceIn(0, previewUpcomingViews.size)
        val baseSecSp = (cfg.secondaryFontSizeSp * previewScale).coerceIn(9f, 34f)
        val baseSecAlpha = Color.alpha(cfg.secondaryTextColor)
        val baseSecR = Color.red(cfg.secondaryTextColor)
        val baseSecG = Color.green(cfg.secondaryTextColor)
        val baseSecB = Color.blue(cfg.secondaryTextColor)
        val alphaSteps = floatArrayOf(1.00f, 0.85f, 0.70f, 0.55f)
        val sizeSteps = floatArrayOf(1.00f, 0.94f, 0.88f, 0.84f)

        previewUpcomingViews.forEachIndexed { idx, tv ->
            val visible = idx < maxUpcoming
            tv.visibility = if (visible) View.VISIBLE else View.GONE
            if (!visible) return@forEachIndexed
            tv.gravity = gravity
            tv.letterSpacing = cfg.letterSpacingEm
            (tv.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                if (lp.topMargin != secondaryTopMarginPx) {
                    lp.topMargin = secondaryTopMarginPx
                    tv.layoutParams = lp
                }
            }
            tv.strokeEnabled = cfg.strokeEnabled
            tv.strokeColor = cfg.strokeColor
            tv.strokeWidthPx = baseStrokePx * 0.80f
            val steppedAlpha = (baseSecAlpha * alphaSteps[idx]).roundToInt().coerceIn(0, 255)
            tv.setTextColor(Color.argb(steppedAlpha, baseSecR, baseSecG, baseSecB))
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, (baseSecSp * sizeSteps[idx]).coerceIn(9f, 34f))
            val lineText = state.upcomingLines.getOrNull(idx)
                ?.takeIf { it.isNotBlank() }
                ?: if (idx == 0 && state.secondaryLine.isNotBlank()) state.secondaryLine else previewFallbacks[idx]
            if (tv.text.toString() != lineText) {
                tv.text = lineText
            }
        }

        if (lastPreviewBgAlpha != cfg.bgAlphaPercent) {
            lastPreviewBgAlpha = cfg.bgAlphaPercent
            status.previewPill.background = if (cfg.bgAlphaPercent <= 0) {
                null
            } else {
                val alpha = (cfg.bgAlphaPercent * 255 / 100f).roundToInt().coerceIn(0, 230)
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpToPx(16f)
                    setColor(Color.argb(alpha, 12, 18, 32))
                    setStroke(1, Color.argb((alpha * 0.35f).roundToInt(), 255, 255, 255))
                }
            }
        }
    }

    private fun refreshPermissionStatus() {
        val status = binding.paneStatus
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasNotifPerm = CarNotificationListenerService.isPermissionGranted(this)
        val ch = MediaRepository.channelStatus.value
        val ignoringBattery = KeepAliveManager.isIgnoringBatteryOptimizations(this)
        val guardOn = KeepAliveManager.isKeepAliveJobScheduled(this)
        val cfg = LyricsPrefs.config.value

        status.tvOverlayPermStatus.text = if (hasOverlay) {
            "已授权 · 可在车机平板任意应用上方显示悬浮歌词"
        } else {
            "未授权 · 点击右侧按钮开启「显示在其他应用上层」"
        }
        status.btnGrantOverlay.text = if (hasOverlay) "已开启" else "去授权"

        status.tvNotifPermStatus.text = when {
            ch.bydStatus.startsWith("已连接") -> "比亚迪中继已连接 · 已同步全车音乐"
            hasNotifPerm && MediaRepository.listenerConnected.value -> "通知使用权已连接 · 通吃所有音乐 App"
            ch.browserConnectedCount > 0 -> "零权限直连 ${ch.browserConnectedCount} 个(${ch.browserConnectedNames}) · 本地LRC ${ch.localLrcCount} 首"
            else -> "四通道待机 · 本地LRC ${ch.localLrcCount} 首 · 点右侧配置或扫描"
        }
        status.btnGrantNotif.text = if (ch.bydStatus.startsWith("已连接") || hasNotifPerm) "已就绪" else "配置通道"

        val batteryTag = if (ignoringBattery) "电池优化=已忽略" else "电池优化=未忽略"
        val guardTag = when {
            cfg.keepAliveEnabled && guardOn -> "定时守护=运行中"
            cfg.keepAliveEnabled -> "定时守护=待开启悬浮窗"
            else -> "定时守护=已关闭"
        }
        val bootTag = if (cfg.autoStartOnBoot) "通电自启=开" else "通电自启=关"
        status.tvAutoStartStatus.text = "$bootTag · $guardTag · $batteryTag"
        status.btnGrantAutoStart.text = if (ignoringBattery) "已配置" else "去配置"
    }

    private fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        runCatching { startActivity(intent) }.onFailure {
            runCatching {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }
    }

    private fun openChannelConfigDialog() {
        val localCount = LocalLyricsLibrary.count(this)
        val options = arrayOf(
            "① 开启「通知使用权」（通吃车机所有音乐 App，含 ADB 命令兜底）",
            "② 扫描车机存储 / U 盘本地 .lrc 歌词（当前已索引 $localCount 首）",
            "③ 重新连接四通道（比亚迪中继 / MediaSession / MediaBrowser / 广播）",
            "④ 一键探测并复制四通道诊断日志"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("音乐四通道与歌词库配置")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openNotificationListenerWithAdbFallback()
                    1 -> startLocalLyricsScanWithPermission()
                    2 -> {
                        MediaRepository.rescanChannels(this)
                        Toast.makeText(this, "已重新扫描并连接全部四个音乐通道", Toast.LENGTH_SHORT).show()
                    }
                    3 -> showDiagnosticsDialog(autoCopy = true)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun openNotificationListenerWithAdbFallback() {
        if (BydSystemProbe.tryOpenNotificationListenerSettings(this)) {
            Toast.makeText(this, "请在列表中找到「车机悬浮歌词」并开启通知使用权", Toast.LENGTH_LONG).show()
            return
        }
        val comp = ComponentName(this, CarNotificationListenerService::class.java).flattenToString()
        val adbCmd = "adb shell cmd notification allow_listener $comp"
        MaterialAlertDialogBuilder(this)
            .setTitle("当前车机隐藏了「通知使用权」页面")
            .setMessage(
                "本应用已自动启用比亚迪中继、零权限 MediaBrowser 直连与音乐广播兜底（蓝牙音乐可直接显示）。\n\n" +
                    "如需通吃车机自带酷狗/网易云/QQ 音乐，可通过 ADB 终端执行以下命令（一次性写入，重启永久生效）：\n\n$adbCmd"
            )
            .setPositiveButton("复制 ADB 命令") { _, _ ->
                copyToClipboard("adb_allow_listener", adbCmd)
                Toast.makeText(this, "ADB 命令已复制", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("打开比亚迪通知设置") { _, _ ->
                val opened = BydSystemProbe.tryOpenBydNotificationOrPermissionSettings(this)
                if (opened == null) {
                    Toast.makeText(this, "车机未开放相关设置页", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun openAutoStartMenuDialog() {
        val options = arrayOf(
            "① 打开比亚迪「应用自启动管理」（关闭禁止后台启动）",
            "② 申请「忽略电池优化」（防止休眠杀进程）",
            "③ 打开应用详情页"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("比亚迪自启动与后台保活配置")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val opened = KeepAliveManager.openBydAutoStartSettings(this)
                        if (opened != null) {
                            Toast.makeText(this, "请允许「车机悬浮歌词」自启动/后台运行", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(this, "未找到比亚迪自启动管理页", Toast.LENGTH_SHORT).show()
                        }
                    }
                    1 -> {
                        val ok = KeepAliveManager.openBatteryOptimizationSettings(this)
                        if (!ok) {
                            Toast.makeText(this, "车机未开放电池优化设置页", Toast.LENGTH_SHORT).show()
                        }
                    }
                    2 -> {
                        runCatching {
                            startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun hasStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager() ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun startLocalLyricsScanWithPermission() {
        if (hasStoragePermission()) {
            runLocalLyricsScanDialog()
            return
        }
        pendingLocalScan = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val allFilesIntent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val launched = runCatching {
                startActivity(allFilesIntent)
                true
            }.getOrDefault(false)
            if (!launched) {
                storagePermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
            } else {
                Toast.makeText(this, "请开启文件访问权限后返回应用自动开始扫描", Toast.LENGTH_LONG).show()
            }
        } else {
            storagePermissionLauncher.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    private fun runLocalLyricsScanDialog() {
        val handle = LocalLyricsLibrary.ScanHandle()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dpToPx(20f).roundToInt()
            setPadding(pad, pad, pad, dpToPx(8f).roundToInt())
        }
        val statusTv = TextView(this).apply {
            text = "正在扫描车机存储与 U 盘 .lrc 文件…"
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            textSize = 14f
        }
        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
        }
        container.addView(statusTv)
        container.addView(
            progressBar,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpToPx(20f).roundToInt()
            ).apply { topMargin = dpToPx(12f).roundToInt() }
        )

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("扫描本地与 U 盘 .lrc 歌词")
            .setView(container)
            .setCancelable(false)
            .setNegativeButton("停止") { _, _ -> handle.cancel() }
            .show()

        lifecycleScope.launch {
            val total = withContext(Dispatchers.IO) {
                LocalLyricsLibrary.scan(this@MainActivity, handle) { progress ->
                    runOnUiThread {
                        statusTv.text = "${progress.phase}（已发现 ${progress.foundCount} 个）"
                    }
                }
            }
            if (dialog.isShowing) dialog.dismiss()
            MediaRepository.onLocalLibraryUpdated(this@MainActivity)
            refreshPermissionStatus()
            Toast.makeText(
                this@MainActivity,
                if (handle.cancelled) "已取消扫描" else "扫描完成：共索引 $total 个 .lrc 歌词文件",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun showDiagnosticsDialog(autoCopy: Boolean = false) {
        val snap = MediaRepository.snapshot.value
        val display = MediaRepository.displayState.value
        val ch = MediaRepository.channelStatus.value
        val logs = MediaRepository.diagnosticLogs.value
        val cfg = LyricsPrefs.config.value

        val lastCrash = com.dilink.floatinglyrics.util.CrashLogger.readLastCrash(this)
        val report = buildString {
            if (!lastCrash.isNullOrBlank()) {
                appendLine("=== 上次异常崩溃记录 ===")
                appendLine(lastCrash.trim())
                appendLine()
            }
            appendLine("=== 四通道媒体监听状态 (v2.8.0) ===")
            appendLine("当前生效源：${ch.activeSourceLabel} | 首选歌词源：${LyricsConfig.sourceShortLabel(cfg.preferredLyricSource)}")
            appendLine("① 比亚迪媒体中继(BydMediaChannel)：${ch.bydStatus}")
            appendLine("② 标准 MediaSession：${ch.sessionStatus}")
            appendLine("③ 零权限 MediaBrowser：${ch.browserStatus}")
            appendLine("④ 传统/车机音乐广播：${ch.broadcastStatus}")
            appendLine()
            appendLine("=== 排版与避让配置 ===")
            val heightLabel = if (cfg.overlayHeightDp <= 0) "自动固定" else "${cfg.overlayHeightDp}dp"
            val ktvLabel = if (cfg.karaokeEnabled) {
                if (display.isWordTimedKaraoke) "开(真逐字)" else "开(扫光)"
            } else {
                "关"
            }
            appendLine(
                "行数=${cfg.lyricLineCount}行 | 特效=${LyricTransitionAnimator.effectLabel(cfg.lyricTransitionEffect)} | " +
                    "KTV=$ktvLabel | 主字号=${cfg.fontSizeSp.roundToInt()}sp | 待播字号=${cfg.secondaryFontSizeSp.roundToInt()}sp | " +
                    "固定高度=$heightLabel | 字间距=${String.format(Locale.US, "%.2f", cfg.letterSpacingEm)}em | " +
                    "行间距=${cfg.lineSpacingDp.roundToInt()}dp | 迪迪虾避让=" +
                    if (cfg.didixiaAvoidEnabled) {
                        "开(偏移${cfg.didixiaOffsetDp.roundToInt()}dp, 宽${cfg.didixiaGapWidthDp.roundToInt()}dp)"
                    } else {
                        "关"
                    }
            )
            appendLine()
            appendLine("=== 自启动与后台保活状态 ===")
            appendLine("悬浮窗权限：${if (Settings.canDrawOverlays(this@MainActivity)) "已授权" else "未授权"}")
            appendLine("前台服务运行中：${FloatingLyricService.isRunning}")
            appendLine("开机/ACC 自启开关：${cfg.autoStartOnBoot} (DirectBoot镜像=${LyricsPrefs.isAutoRestoreEligible(this@MainActivity)})")
            appendLine("定时保活守护开关：${cfg.keepAliveEnabled} (Job已调度=${KeepAliveManager.isKeepAliveJobScheduled(this@MainActivity)})")
            appendLine("忽略电池优化：${KeepAliveManager.isIgnoringBatteryOptimizations(this@MainActivity)}")
            appendLine("360全景避让开关：${cfg.hideOnPanorama} (当前全景=${PanoramaStateReader.isOpen()})")
            appendLine("本地/U盘 .lrc 索引数：${ch.localLrcCount}")
            appendLine()
            appendLine("=== 活跃 MediaSession 详情 ===")
            appendLine(ch.activeSessionSummary)
            appendLine()
            appendLine("=== 零权限 MediaBrowser 详情 ===")
            appendLine(ch.browserDetailedReport)
            appendLine()
            appendLine("=== 当前识别曲目 ===")
            appendLine("歌名：${snap.title.ifBlank { "-" }}")
            appendLine("歌手：${snap.artist.ifBlank { "-" }}")
            appendLine("来源包名：${snap.packageName.ifBlank { "-" }}")
            appendLine("播放状态：${if (snap.isPlaying) "播放中" else "暂停/空闲"}")
            appendLine("进度：${snap.currentPositionMs() / 1000}s / ${snap.durationMs / 1000}s")
            appendLine("歌词来源：${display.sourceLabel}")
            appendLine("播放器内嵌LRC：${if (snap.embeddedLrcLineCount > 0) "已解析 ${snap.embeddedLrcLineCount} 行" else "无"}")
            appendLine("当前显示主行：${display.primaryLine}")
            if (display.secondaryLine.isNotBlank()) {
                appendLine("当前预告下句：${display.secondaryLine}")
            }
            appendLine()
            append(BydSystemProbe.buildDeepProbeReport(this@MainActivity))
            appendLine()
            appendLine("=== 最近日志 ===")
            if (logs.isEmpty()) {
                appendLine("(暂无日志)")
            } else {
                logs.take(20).forEach { appendLine(it) }
            }
        }

        if (autoCopy) {
            copyToClipboard("车机四通道诊断日志", report)
            Toast.makeText(this, "已自动复制完整诊断日志", Toast.LENGTH_LONG).show()
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("比亚迪四通道信号与保活诊断")
            .setMessage(report)
            .setPositiveButton("重新连接四通道") { _, _ ->
                MediaRepository.rescanChannels(this)
                MediaRepository.retryLyricLookup()
            }
            .setNeutralButton("复制诊断日志") { _, _ ->
                copyToClipboard("车机四通道诊断日志", report)
                Toast.makeText(this, "诊断日志已复制", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun copyToClipboard(label: String, content: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, content))
    }

    private fun updateCurrentOrientationPos(normX: Float, normY: Float) {
        val isLand = isLandscape()
        LyricsPrefs.update { cfg ->
            if (isLand) cfg.copy(posXLand = normX, posYLand = normY)
            else cfg.copy(posXPort = normX, posYPort = normY)
        }
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun dpToPx(dp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics)
}
