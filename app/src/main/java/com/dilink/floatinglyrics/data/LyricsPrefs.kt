package com.dilink.floatinglyrics.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DualColorPreset(
    val name: String,
    val primaryColor: Int,
    val secondaryColor: Int
)

data class LyricsConfig(
    val overlayEnabled: Boolean = false,
    val fontSizeSp: Float = 28f,
    val secondaryFontSizeSp: Float = 20f,
    val textColor: Int = 0xFFFFFFFF.toInt(),
    val secondaryTextColor: Int = 0xFFBAE6FD.toInt(),
    val headerTextColor: Int = 0xCCFFFFFF.toInt(),
    val headerFontSizeSp: Float = 14f,
    val headerBold: Boolean = false,
    val strokeEnabled: Boolean = true,
    val strokeColor: Int = 0xFF000000.toInt(),
    val strokeWidthDp: Float = 2.5f,
    val bgAlphaPercent: Int = 52,
    val lyricLineCount: Int = 2,
    val showSongInfo: Boolean = true,
    val textGravity: Int = GRAVITY_CENTER,
    val lyricTransitionEffect: Int = EFFECT_SLIDE_UP,
    val karaokeEnabled: Boolean = false,
    val karaokeHighlightColor: Int = 0xFF38BDF8.toInt(),
    val preferredLyricSource: Int = SOURCE_AUTO,
    val locked: Boolean = false,
    val hideWhenPaused: Boolean = false,
    val hideOnPanorama: Boolean = true,
    val autoStartOnBoot: Boolean = true,
    val keepAliveEnabled: Boolean = true,
    val onlineLyricsEnabled: Boolean = true,
    val themeMode: Int = THEME_FOLLOW_SYSTEM,
    // Normalized coordinates (0.0f..1.0f) stored independently for BYD DiPad Landscape & Portrait
    val posXLand: Float = 0.50f,
    val posYLand: Float = 0.08f,
    val posXPort: Float = 0.50f,
    val posYPort: Float = 0.10f,
    val maxWidthPercent: Int = 74,
    val overlayHeightDp: Int = 0,
    val lyricOffsetMs: Long = 0L,
    val letterSpacingEm: Float = 0.0f,
    val lineSpacingDp: Float = 4.0f,
    val didixiaAvoidEnabled: Boolean = false,
    val didixiaOffsetDp: Float = 0.0f,
    val didixiaGapWidthDp: Float = 72.0f
) {
    val twoLineMode: Boolean get() = lyricLineCount >= 2

    companion object {
        const val GRAVITY_LEFT = 0
        const val GRAVITY_CENTER = 1
        const val GRAVITY_RIGHT = 2

        const val THEME_FOLLOW_SYSTEM = 0
        const val THEME_DARK = 1
        const val THEME_LIGHT = 2

        const val EFFECT_FLIP_3D = 0
        const val EFFECT_FADE = 1
        const val EFFECT_SLIDE_UP = 2
        const val EFFECT_SCALE_POP = 3
        const val EFFECT_GLIDE_HORIZONTAL = 4
        const val EFFECT_SPRING_DROP = 5

        const val SOURCE_AUTO = 0
        const val SOURCE_EMBEDDED = 1
        const val SOURCE_LOCAL = 2
        const val SOURCE_NETEASE = 3
        const val SOURCE_LRCCX = 4
        const val SOURCE_LRCLIB = 5
        const val SOURCE_KUGOU = 6
        const val SOURCE_KUGOU_LRC = 7

        fun sourceShortLabel(mode: Int): String = when (mode) {
            SOURCE_EMBEDDED -> "车机内嵌"
            SOURCE_LOCAL -> "本地/U盘"
            SOURCE_NETEASE -> "网易云YRC"
            SOURCE_LRCCX -> "LRC.CX"
            SOURCE_LRCLIB -> "LRCLIB"
            SOURCE_KUGOU -> "酷狗KRC"
            SOURCE_KUGOU_LRC -> "酷狗LRC"
            else -> "自动优先"
        }

        fun sourceFullLabel(mode: Int): String = when (mode) {
            SOURCE_EMBEDDED -> "车机内嵌 LRC（离线备选）"
            SOURCE_LOCAL -> "本地 / U 盘 .lrc 歌词库"
            SOURCE_NETEASE -> "网易云逐字 YRC（逐字备选）"
            SOURCE_LRCCX -> "普通 LRC（LRC.CX 在线）"
            SOURCE_LRCLIB -> "普通 LRC（LRCLIB 在线）"
            SOURCE_KUGOU -> "酷狗逐字 KRC（酷狗主力推荐）"
            SOURCE_KUGOU_LRC -> "普通 LRC（酷狗逐行）"
            else -> "自动优先（开KTV优先逐字KRC/YRC）"
        }

        const val MIN_LYRIC_LINES = 1
        const val MAX_LYRIC_LINES = 5

        const val MIN_FONT_SP = 16f
        const val MAX_FONT_SP = 52f

        const val MIN_SECONDARY_FONT_SP = 12f
        const val MAX_SECONDARY_FONT_SP = 44f

        const val MIN_HEADER_FONT_SP = 10f
        const val MAX_HEADER_FONT_SP = 28f

        const val MIN_OVERLAY_HEIGHT_DP = 60
        const val MAX_OVERLAY_HEIGHT_DP = 320

        const val MIN_POS_Y = -0.05f
        const val MAX_POS_Y = 1.0f

        const val MIN_STROKE_DP = 1.0f
        const val MAX_STROKE_DP = 6.0f

        const val MIN_LETTER_SPACING_EM = 0.0f
        const val MAX_LETTER_SPACING_EM = 0.40f

        const val MIN_LINE_SPACING_DP = 0.0f
        const val MAX_LINE_SPACING_DP = 32.0f

        const val MIN_DIDIXIA_OFFSET_DP = -400.0f
        const val MAX_DIDIXIA_OFFSET_DP = 400.0f

        const val MIN_DIDIXIA_GAP_DP = 32.0f
        const val MAX_DIDIXIA_GAP_DP = 200.0f

        val PRESET_COLORS = intArrayOf(
            0xFFFFFFFF.toInt(), // 纯净白
            0xFFE2E8F0.toInt(), // 冰川银
            0xFFFFD166.toInt(), // 星耀金
            0xFFFDE047.toInt(), // 晨光黄
            0xFF38BDF8.toInt(), // 冰河青
            0xFF2DD4BF.toInt(), // 薄荷青
            0xFF4ADE80.toInt(), // 清新绿
            0xFFFB923C.toInt(), // 活力橙
            0xFFF472B6.toInt(), // 樱花粉
            0xFFC084FC.toInt()  // 星云紫
        )

        val PRESET_SECONDARY_COLORS = intArrayOf(
            0xFFBAE6FD.toInt(), // 冰雾蓝
            0xFFCBD5E1.toInt(), // 柔雾灰
            0xFFFDE68A.toInt(), // 暖香金
            0xFFE0F2FE.toInt(), // 天空浅蓝
            0xFFCCFBF1.toInt(), // 浅薄荷
            0xFFDCFCE7.toInt(), // 柔芽绿
            0xFFFED7AA.toInt(), // 浅杏橙
            0xFFFCE7F3.toInt(), // 柔樱粉
            0xFFEDE9FE.toInt(), // 浅薰衣草
            0xFFFFFFFF.toInt()  // 纯白
        )

        val DUAL_COLOR_PRESETS = listOf(
            DualColorPreset("极简白蓝", 0xFFFFFFFF.toInt(), 0xFFBAE6FD.toInt()),
            DualColorPreset("星耀鎏金", 0xFFFFD166.toInt(), 0xFFFDE68A.toInt()),
            DualColorPreset("冰河极光", 0xFF38BDF8.toInt(), 0xFFE0F2FE.toInt()),
            DualColorPreset("日落琥珀", 0xFFFB923C.toInt(), 0xFFFED7AA.toInt()),
            DualColorPreset("森系薄荷", 0xFF4ADE80.toInt(), 0xFFDCFCE7.toInt()),
            DualColorPreset("霓虹樱粉", 0xFFF472B6.toInt(), 0xFFFCE7F3.toInt()),
            DualColorPreset("星云紫电", 0xFFC084FC.toInt(), 0xFFEDE9FE.toInt()),
            DualColorPreset("赛博青金", 0xFF2DD4BF.toInt(), 0xFFFDE047.toInt())
        )

        val PRESET_STROKE_COLORS = intArrayOf(
            0xFF000000.toInt(), // 纯黑描边
            0xFF0F172A.toInt(), // 深海蓝黑
            0xFF0284C7.toInt(), // 极光青蓝
            0xFFDC2626.toInt(), // 炽热绯红
            0xFF7C3AED.toInt(), // 星夜紫罗兰
            0xFFFFFFFF.toInt()  // 纯白描边（深色字用）
        )
    }
}

object LyricsPrefs {
    private const val PREF_NAME = "byd_floating_lyrics_prefs"
    private const val BOOT_PREF_NAME = "byd_floating_lyrics_boot_prefs"

    private const val KEY_OVERLAY_ENABLED = "overlay_enabled"
    private const val KEY_FONT_SIZE = "font_size_sp"
    private const val KEY_SECONDARY_FONT_SIZE = "secondary_font_size_sp"
    private const val KEY_TEXT_COLOR = "text_color"
    private const val KEY_SECONDARY_TEXT_COLOR = "secondary_text_color"
    private const val KEY_HEADER_TEXT_COLOR = "header_text_color"
    private const val KEY_HEADER_FONT_SIZE = "header_font_size_sp"
    private const val KEY_HEADER_BOLD = "header_bold"
    private const val KEY_STROKE_ENABLED = "stroke_enabled"
    private const val KEY_STROKE_COLOR = "stroke_color"
    private const val KEY_STROKE_WIDTH_DP = "stroke_width_dp"
    private const val KEY_BG_ALPHA = "bg_alpha_percent"
    private const val KEY_TWO_LINE = "two_line_mode"
    private const val KEY_LYRIC_LINE_COUNT = "lyric_line_count"
    private const val KEY_SHOW_SONG_INFO = "show_song_info"
    private const val KEY_TEXT_GRAVITY = "text_gravity"
    private const val KEY_TRANSITION_EFFECT = "lyric_transition_effect"
    private const val KEY_KARAOKE_ENABLED = "karaoke_enabled"
    private const val KEY_KARAOKE_HIGHLIGHT_COLOR = "karaoke_highlight_color"
    private const val KEY_PREFERRED_LYRIC_SOURCE = "preferred_lyric_source"
    private const val KEY_LOCKED = "locked"
    private const val KEY_HIDE_PAUSED = "hide_when_paused"
    private const val KEY_HIDE_PANORAMA = "hide_on_panorama"
    private const val KEY_AUTO_START = "auto_start_boot"
    private const val KEY_KEEP_ALIVE = "keep_alive_enabled"
    private const val KEY_ONLINE_LYRICS = "online_lyrics_enabled"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_POS_X_LAND = "pos_x_land"
    private const val KEY_POS_Y_LAND = "pos_y_land"
    private const val KEY_POS_X_PORT = "pos_x_port"
    private const val KEY_POS_Y_PORT = "pos_y_port"
    private const val KEY_MAX_WIDTH = "max_width_percent"
    private const val KEY_OVERLAY_HEIGHT_DP = "overlay_height_dp"
    private const val KEY_LYRIC_OFFSET = "lyric_offset_ms"
    private const val KEY_LETTER_SPACING_EM = "letter_spacing_em"
    private const val KEY_LINE_SPACING_DP = "line_spacing_dp"
    private const val KEY_DIDIXIA_AVOID_ENABLED = "didixia_avoid_enabled"
    private const val KEY_DIDIXIA_OFFSET_DP = "didixia_offset_dp"
    private const val KEY_DIDIXIA_GAP_WIDTH_DP = "didixia_gap_width_dp"

    private lateinit var prefs: SharedPreferences
    private var bootPrefs: SharedPreferences? = null
    private val _config = MutableStateFlow(LyricsConfig())
    val config: StateFlow<LyricsConfig> = _config.asStateFlow()

    fun init(context: Context) {
        val appCtx = context.applicationContext
        if (bootPrefs == null) {
            bootPrefs = runCatching {
                appCtx.createDeviceProtectedStorageContext()
                    .getSharedPreferences(BOOT_PREF_NAME, Context.MODE_PRIVATE)
            }.getOrNull()
        }
        if (::prefs.isInitialized) return
        prefs = appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val loaded = load()
        _config.value = loaded
        mirrorBootPrefs(loaded)
    }

    /**
     * Direct-Boot-safe check for CarBootReceiver (LOCKED_BOOT_COMPLETED).
     * Never accesses credential-encrypted storage before unlock.
     */
    fun isAutoRestoreEligible(context: Context): Boolean {
        val bp = getBootPrefs(context) ?: return false
        return bp.getBoolean(KEY_OVERLAY_ENABLED, false) && bp.getBoolean(KEY_AUTO_START, true)
    }

    /**
     * Direct-Boot-safe check for KeepAliveJobService / KeepAliveReceiver / CarNotificationListenerService.
     */
    fun isKeepAliveActive(context: Context): Boolean {
        val bp = getBootPrefs(context) ?: return false
        return bp.getBoolean(KEY_OVERLAY_ENABLED, false) && bp.getBoolean(KEY_KEEP_ALIVE, true)
    }

    private fun getBootPrefs(context: Context): SharedPreferences? {
        bootPrefs?.let { return it }
        return runCatching {
            val ctx = context.applicationContext.createDeviceProtectedStorageContext()
            ctx.getSharedPreferences(BOOT_PREF_NAME, Context.MODE_PRIVATE).also { bootPrefs = it }
        }.getOrNull()
    }

    private fun mirrorBootPrefs(cfg: LyricsConfig) {
        bootPrefs?.edit()
            ?.putBoolean(KEY_OVERLAY_ENABLED, cfg.overlayEnabled)
            ?.putBoolean(KEY_AUTO_START, cfg.autoStartOnBoot)
            ?.putBoolean(KEY_KEEP_ALIVE, cfg.keepAliveEnabled)
            ?.apply()
    }

    private fun load(): LyricsConfig {
        val defaultLines = if (prefs.getBoolean(KEY_TWO_LINE, true)) 2 else 1
        val lineCount = if (prefs.contains(KEY_LYRIC_LINE_COUNT)) {
            prefs.getInt(KEY_LYRIC_LINE_COUNT, defaultLines)
        } else {
            defaultLines
        }.coerceIn(LyricsConfig.MIN_LYRIC_LINES, LyricsConfig.MAX_LYRIC_LINES)

        val primarySp = prefs.getFloat(KEY_FONT_SIZE, 28f)
            .coerceIn(LyricsConfig.MIN_FONT_SP, LyricsConfig.MAX_FONT_SP)
        val defaultSecondarySp = (primarySp * 0.72f)
            .coerceIn(LyricsConfig.MIN_SECONDARY_FONT_SP, LyricsConfig.MAX_SECONDARY_FONT_SP)
        val secondarySp = if (prefs.contains(KEY_SECONDARY_FONT_SIZE)) {
            prefs.getFloat(KEY_SECONDARY_FONT_SIZE, defaultSecondarySp)
        } else {
            defaultSecondarySp
        }.coerceIn(LyricsConfig.MIN_SECONDARY_FONT_SP, LyricsConfig.MAX_SECONDARY_FONT_SP)

        return LyricsConfig(
            overlayEnabled = prefs.getBoolean(KEY_OVERLAY_ENABLED, false),
            fontSizeSp = primarySp,
            secondaryFontSizeSp = secondarySp,
            textColor = prefs.getInt(KEY_TEXT_COLOR, 0xFFFFFFFF.toInt()),
            secondaryTextColor = prefs.getInt(KEY_SECONDARY_TEXT_COLOR, 0xFFBAE6FD.toInt()),
            headerTextColor = prefs.getInt(KEY_HEADER_TEXT_COLOR, 0xCCFFFFFF.toInt()),
            headerFontSizeSp = prefs.getFloat(KEY_HEADER_FONT_SIZE, 14f)
                .coerceIn(LyricsConfig.MIN_HEADER_FONT_SP, LyricsConfig.MAX_HEADER_FONT_SP),
            headerBold = prefs.getBoolean(KEY_HEADER_BOLD, false),
            strokeEnabled = prefs.getBoolean(KEY_STROKE_ENABLED, true),
            strokeColor = prefs.getInt(KEY_STROKE_COLOR, 0xFF000000.toInt()),
            strokeWidthDp = prefs.getFloat(KEY_STROKE_WIDTH_DP, 2.5f)
                .coerceIn(LyricsConfig.MIN_STROKE_DP, LyricsConfig.MAX_STROKE_DP),
            bgAlphaPercent = prefs.getInt(KEY_BG_ALPHA, 52).coerceIn(0, 85),
            lyricLineCount = lineCount,
            showSongInfo = prefs.getBoolean(KEY_SHOW_SONG_INFO, true),
            textGravity = prefs.getInt(KEY_TEXT_GRAVITY, LyricsConfig.GRAVITY_CENTER),
            lyricTransitionEffect = prefs.getInt(KEY_TRANSITION_EFFECT, LyricsConfig.EFFECT_SLIDE_UP)
                .coerceIn(LyricsConfig.EFFECT_FLIP_3D, LyricsConfig.EFFECT_SPRING_DROP),
            karaokeEnabled = prefs.getBoolean(KEY_KARAOKE_ENABLED, false),
            karaokeHighlightColor = prefs.getInt(KEY_KARAOKE_HIGHLIGHT_COLOR, 0xFF38BDF8.toInt()),
            preferredLyricSource = prefs.getInt(KEY_PREFERRED_LYRIC_SOURCE, LyricsConfig.SOURCE_AUTO)
                .coerceIn(LyricsConfig.SOURCE_AUTO, LyricsConfig.SOURCE_KUGOU_LRC),
            locked = prefs.getBoolean(KEY_LOCKED, false),
            hideWhenPaused = prefs.getBoolean(KEY_HIDE_PAUSED, false),
            hideOnPanorama = prefs.getBoolean(KEY_HIDE_PANORAMA, true),
            autoStartOnBoot = prefs.getBoolean(KEY_AUTO_START, true),
            keepAliveEnabled = prefs.getBoolean(KEY_KEEP_ALIVE, true),
            onlineLyricsEnabled = prefs.getBoolean(KEY_ONLINE_LYRICS, true),
            themeMode = prefs.getInt(KEY_THEME_MODE, LyricsConfig.THEME_FOLLOW_SYSTEM),
            posXLand = prefs.getFloat(KEY_POS_X_LAND, 0.50f).coerceIn(0f, 1f),
            posYLand = prefs.getFloat(KEY_POS_Y_LAND, 0.08f).coerceIn(LyricsConfig.MIN_POS_Y, LyricsConfig.MAX_POS_Y),
            posXPort = prefs.getFloat(KEY_POS_X_PORT, 0.50f).coerceIn(0f, 1f),
            posYPort = prefs.getFloat(KEY_POS_Y_PORT, 0.10f).coerceIn(LyricsConfig.MIN_POS_Y, LyricsConfig.MAX_POS_Y),
            maxWidthPercent = prefs.getInt(KEY_MAX_WIDTH, 74).coerceIn(45, 95),
            overlayHeightDp = prefs.getInt(KEY_OVERLAY_HEIGHT_DP, 0).let { raw ->
                if (raw <= 0) 0 else raw.coerceIn(LyricsConfig.MIN_OVERLAY_HEIGHT_DP, LyricsConfig.MAX_OVERLAY_HEIGHT_DP)
            },
            lyricOffsetMs = prefs.getLong(KEY_LYRIC_OFFSET, 0L).coerceIn(-15000L, 15000L),
            letterSpacingEm = prefs.getFloat(KEY_LETTER_SPACING_EM, 0.0f)
                .coerceIn(LyricsConfig.MIN_LETTER_SPACING_EM, LyricsConfig.MAX_LETTER_SPACING_EM),
            lineSpacingDp = prefs.getFloat(KEY_LINE_SPACING_DP, 4.0f)
                .coerceIn(LyricsConfig.MIN_LINE_SPACING_DP, LyricsConfig.MAX_LINE_SPACING_DP),
            didixiaAvoidEnabled = prefs.getBoolean(KEY_DIDIXIA_AVOID_ENABLED, false),
            didixiaOffsetDp = prefs.getFloat(KEY_DIDIXIA_OFFSET_DP, 0.0f)
                .coerceIn(LyricsConfig.MIN_DIDIXIA_OFFSET_DP, LyricsConfig.MAX_DIDIXIA_OFFSET_DP),
            didixiaGapWidthDp = prefs.getFloat(KEY_DIDIXIA_GAP_WIDTH_DP, 72.0f)
                .coerceIn(LyricsConfig.MIN_DIDIXIA_GAP_DP, LyricsConfig.MAX_DIDIXIA_GAP_DP)
        )
    }

    fun update(transform: (LyricsConfig) -> LyricsConfig) {
        val next = transform(_config.value)
        _config.value = next
        if (::prefs.isInitialized) {
            val clampedLines = next.lyricLineCount.coerceIn(LyricsConfig.MIN_LYRIC_LINES, LyricsConfig.MAX_LYRIC_LINES)
            val clampedHeight = if (next.overlayHeightDp <= 0) {
                0
            } else {
                next.overlayHeightDp.coerceIn(LyricsConfig.MIN_OVERLAY_HEIGHT_DP, LyricsConfig.MAX_OVERLAY_HEIGHT_DP)
            }
            prefs.edit()
                .putBoolean(KEY_OVERLAY_ENABLED, next.overlayEnabled)
                .putFloat(KEY_FONT_SIZE, next.fontSizeSp.coerceIn(LyricsConfig.MIN_FONT_SP, LyricsConfig.MAX_FONT_SP))
                .putFloat(
                    KEY_SECONDARY_FONT_SIZE,
                    next.secondaryFontSizeSp.coerceIn(LyricsConfig.MIN_SECONDARY_FONT_SP, LyricsConfig.MAX_SECONDARY_FONT_SP)
                )
                .putInt(KEY_TEXT_COLOR, next.textColor)
                .putInt(KEY_SECONDARY_TEXT_COLOR, next.secondaryTextColor)
                .putInt(KEY_HEADER_TEXT_COLOR, next.headerTextColor)
                .putFloat(
                    KEY_HEADER_FONT_SIZE,
                    next.headerFontSizeSp.coerceIn(LyricsConfig.MIN_HEADER_FONT_SP, LyricsConfig.MAX_HEADER_FONT_SP)
                )
                .putBoolean(KEY_HEADER_BOLD, next.headerBold)
                .putBoolean(KEY_STROKE_ENABLED, next.strokeEnabled)
                .putInt(KEY_STROKE_COLOR, next.strokeColor)
                .putFloat(
                    KEY_STROKE_WIDTH_DP,
                    next.strokeWidthDp.coerceIn(LyricsConfig.MIN_STROKE_DP, LyricsConfig.MAX_STROKE_DP)
                )
                .putInt(KEY_BG_ALPHA, next.bgAlphaPercent.coerceIn(0, 85))
                .putBoolean(KEY_TWO_LINE, clampedLines >= 2)
                .putInt(KEY_LYRIC_LINE_COUNT, clampedLines)
                .putBoolean(KEY_SHOW_SONG_INFO, next.showSongInfo)
                .putInt(KEY_TEXT_GRAVITY, next.textGravity)
                .putInt(
                    KEY_TRANSITION_EFFECT,
                    next.lyricTransitionEffect.coerceIn(LyricsConfig.EFFECT_FLIP_3D, LyricsConfig.EFFECT_SPRING_DROP)
                )
                .putBoolean(KEY_KARAOKE_ENABLED, next.karaokeEnabled)
                .putInt(KEY_KARAOKE_HIGHLIGHT_COLOR, next.karaokeHighlightColor)
                .putInt(
                    KEY_PREFERRED_LYRIC_SOURCE,
                    next.preferredLyricSource.coerceIn(LyricsConfig.SOURCE_AUTO, LyricsConfig.SOURCE_KUGOU)
                )
                .putBoolean(KEY_LOCKED, next.locked)
                .putBoolean(KEY_HIDE_PAUSED, next.hideWhenPaused)
                .putBoolean(KEY_HIDE_PANORAMA, next.hideOnPanorama)
                .putBoolean(KEY_AUTO_START, next.autoStartOnBoot)
                .putBoolean(KEY_KEEP_ALIVE, next.keepAliveEnabled)
                .putBoolean(KEY_ONLINE_LYRICS, next.onlineLyricsEnabled)
                .putInt(KEY_THEME_MODE, next.themeMode)
                .putFloat(KEY_POS_X_LAND, next.posXLand.coerceIn(0f, 1f))
                .putFloat(KEY_POS_Y_LAND, next.posYLand.coerceIn(LyricsConfig.MIN_POS_Y, LyricsConfig.MAX_POS_Y))
                .putFloat(KEY_POS_X_PORT, next.posXPort.coerceIn(0f, 1f))
                .putFloat(KEY_POS_Y_PORT, next.posYPort.coerceIn(LyricsConfig.MIN_POS_Y, LyricsConfig.MAX_POS_Y))
                .putInt(KEY_MAX_WIDTH, next.maxWidthPercent.coerceIn(45, 95))
                .putInt(KEY_OVERLAY_HEIGHT_DP, clampedHeight)
                .putLong(KEY_LYRIC_OFFSET, next.lyricOffsetMs.coerceIn(-15000L, 15000L))
                .putFloat(
                    KEY_LETTER_SPACING_EM,
                    next.letterSpacingEm.coerceIn(
                        LyricsConfig.MIN_LETTER_SPACING_EM,
                        LyricsConfig.MAX_LETTER_SPACING_EM
                    )
                )
                .putFloat(
                    KEY_LINE_SPACING_DP,
                    next.lineSpacingDp.coerceIn(
                        LyricsConfig.MIN_LINE_SPACING_DP,
                        LyricsConfig.MAX_LINE_SPACING_DP
                    )
                )
                .putBoolean(KEY_DIDIXIA_AVOID_ENABLED, next.didixiaAvoidEnabled)
                .putFloat(
                    KEY_DIDIXIA_OFFSET_DP,
                    next.didixiaOffsetDp.coerceIn(
                        LyricsConfig.MIN_DIDIXIA_OFFSET_DP,
                        LyricsConfig.MAX_DIDIXIA_OFFSET_DP
                    )
                )
                .putFloat(
                    KEY_DIDIXIA_GAP_WIDTH_DP,
                    next.didixiaGapWidthDp.coerceIn(
                        LyricsConfig.MIN_DIDIXIA_GAP_DP,
                        LyricsConfig.MAX_DIDIXIA_GAP_DP
                    )
                )
                .apply()
        }
        mirrorBootPrefs(next)
    }
}
