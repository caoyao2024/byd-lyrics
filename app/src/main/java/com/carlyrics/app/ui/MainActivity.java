package com.carlyrics.app.ui;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.carlyrics.app.lyrics.LocalLyricsLibrary;
import com.carlyrics.app.lyrics.LyricsPrefs;
import com.carlyrics.app.lyrics.MediaSessionChannel;
import com.carlyrics.app.service.LyricsNotificationListener;
import com.carlyrics.app.service.LyricsService;

/**
 * Car-friendly dark cockpit control center, permission guide, live channel diagnostics,
 * and floating lyrics customization UI.
 */
public class MainActivity extends Activity {
    private static final int REQ_STORAGE = 4001;
    private static final int REQ_NOTIF = 4002;

    private static final int[] PALETTE = {
            0xFFFFFFFF, 0xFFE2E8F0, 0xFF94A3B8, 0xFFCBD5E1,
            0xFFFF4D4F, 0xFF31C27C, 0xFF2CA2F9, 0xFF22D3EE,
            0xFFFACC15, 0xFFFFB347, 0xFFFF7EB3, 0xFFA78BFA,
            0xFF34D399, 0xFFFB923C, 0xFF0F172A, 0xFF000000
    };

    private static final String[] PRESET_NAMES = {
            "经典白灰", "网易云红", "QQ 音乐绿", "酷狗天空蓝",
            "落日暖橙", "樱花粉韵", "赛博青紫", "流金岁月"
    };
    private static final int[][] PRESET_COLORS = {
            {0xFFFFFFFF, 0xFF94A3B8},
            {0xFFFF4D4F, 0xFFE5E7EB},
            {0xFF31C27C, 0xFFE2E8F0},
            {0xFF2CA2F9, 0xFFCBD5E1},
            {0xFFFFB347, 0xFFFDE68A},
            {0xFFFF7EB3, 0xFFFBCFE8},
            {0xFF22D3EE, 0xFFA78BFA},
            {0xFFFACC15, 0xFFF5F5F4}
    };

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private LyricsPrefs.Style style;
    private boolean bindingUi = false;

    private Switch masterSwitch;
    private Switch demoSwitch;
    private TextView diagSummaryTv;
    private TextView diagChannelsTv;
    private TextView overlayBadgeTv;
    private TextView notifBadgeTv;
    private TextView storageBadgeTv;
    private TextView linesValueTv;
    private TextView effectValueTv;
    private TextView lockValueTv;
    private View textColorChip;
    private View otherColorChip;
    private View bgColorChip;
    private View strokeColorChip;

    private LocalLyricsLibrary.Handle scanHandle;
    private boolean pendingScanAfterPerm;

    private final Runnable diagTicker = new Runnable() {
        @Override
        public void run() {
            refreshDiagnostics();
            uiHandler.postDelayed(this, 1000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        style = LyricsPrefs.load(this);
        setContentView(buildRootView());
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            try {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            } catch (Throwable ignored) {
            }
        }
        if (style.enabled && Settings.canDrawOverlays(this)) {
            LyricsService.start(this);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        style = LyricsPrefs.load(this);
        syncSwitchesAndBadges();
        refreshDiagnostics();
        uiHandler.removeCallbacks(diagTicker);
        uiHandler.post(diagTicker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        uiHandler.removeCallbacks(diagTicker);
    }

    private View buildRootView() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFF0B1120);
        scroll.setFillViewport(true);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        container.setPadding(pad, dp(20), pad, dp(32));

        // 1. Header & Master Control Card
        container.addView(buildHeroCard(), cardLp());

        // 2. Live Channel Diagnostics Card
        container.addView(buildDiagnosticsCard(), cardLp());

        // 3. BYD Permission & Local Scan Card
        container.addView(buildPermissionsCard(), cardLp());

        // 4. Display & Behavior Card
        container.addView(buildDisplayCard(), cardLp());

        // 5. Appearance, Layout & Colors Card
        container.addView(buildAppearanceCard(), cardLp());

        scroll.addView(container, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return scroll;
    }

    private LinearLayout buildHeroCard() {
        LinearLayout card = makeCard();

        TextView title = new TextView(this);
        title.setText("车机悬浮歌词");
        title.setTextColor(0xFFF8FAFC);
        title.setTextSize(22f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title);

        TextView sub = new TextView(this);
        sub.setText("比亚迪 DiLink 适配 · 中控大屏悬浮 · 双色配色与热门动效");
        sub.setTextColor(0xFF94A3B8);
        sub.setTextSize(13f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = dp(4);
        subLp.bottomMargin = dp(14);
        card.addView(sub, subLp);

        card.addView(makeDivider());

        masterSwitch = new Switch(this);
        card.addView(makeSwitchRow("开启桌面悬浮歌词", "启动前台服务并监听音乐播放", masterSwitch,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        if (bindingUi) return;
                        if (isChecked && !Settings.canDrawOverlays(MainActivity.this)) {
                            bindingUi = true;
                            masterSwitch.setChecked(false);
                            bindingUi = false;
                            toast("请先授予「悬浮窗权限」");
                            openOverlaySettings();
                            return;
                        }
                        style.enabled = isChecked;
                        LyricsPrefs.save(MainActivity.this, style);
                        if (isChecked) {
                            LyricsService.start(MainActivity.this);
                        } else {
                            LyricsService.stop(MainActivity.this);
                        }
                        refreshDiagnostics();
                    }
                }));

        card.addView(makeDivider());

        demoSwitch = new Switch(this);
        card.addView(makeSwitchRow("演示预览模式", "未播放音乐时立即弹出示例歌词，方便拖动位置与调样式", demoSwitch,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        if (bindingUi) return;
                        if (isChecked && !Settings.canDrawOverlays(MainActivity.this)) {
                            bindingUi = true;
                            demoSwitch.setChecked(false);
                            bindingUi = false;
                            toast("请先授予「悬浮窗权限」");
                            openOverlaySettings();
                            return;
                        }
                        style.demoMode = isChecked;
                        if (isChecked && !style.enabled) {
                            style.enabled = true;
                            bindingUi = true;
                            masterSwitch.setChecked(true);
                            bindingUi = false;
                        }
                        LyricsPrefs.save(MainActivity.this, style);
                        if (style.enabled) {
                            LyricsService.sync(MainActivity.this);
                        }
                        refreshDiagnostics();
                    }
                }));

        return card;
    }

    private LinearLayout buildDiagnosticsCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("实时状态与四通道诊断"));

        diagSummaryTv = new TextView(this);
        diagSummaryTv.setTextColor(0xFF38BDF8);
        diagSummaryTv.setTextSize(14.5f);
        diagSummaryTv.setLineSpacing(0f, 1.3f);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = dp(8);
        card.addView(diagSummaryTv, sLp);

        diagChannelsTv = new TextView(this);
        diagChannelsTv.setTextColor(0xFF94A3B8);
        diagChannelsTv.setTextSize(12.5f);
        diagChannelsTv.setLineSpacing(0f, 1.35f);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cLp.topMargin = dp(8);
        card.addView(diagChannelsTv, cLp);

        return card;
    }

    private LinearLayout buildPermissionsCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("比亚迪车机权限与本地歌词库"));

        overlayBadgeTv = makeBadge("检测中");
        card.addView(makeActionRow("1. 悬浮窗权限（必须）",
                "用于在中控大屏显示歌词悬浮窗", overlayBadgeTv,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openOverlaySettings();
                    }
                }));

        card.addView(makeDivider());

        notifBadgeTv = makeBadge("检测中");
        card.addView(makeActionRow("2. 通知使用权（推荐，通吃所有音乐 App）",
                "通过标准 MediaSession 读取歌名与精准进度（无签名主力方案）", notifBadgeTv,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openNotificationListenerSettings();
                    }
                }));

        card.addView(makeDivider());

        TextView autoBadge = makeBadge("去设置 ›");
        styleBadge(autoBadge, 0xFF38BDF8, 0x2238BDF8);
        card.addView(makeActionRow("3. 比亚迪开机自启动管理",
                "注意：比亚迪该页是「禁止后台启动」，请把本应用开关设为关闭", autoBadge,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        openBydAutoStartSettings();
                    }
                }));

        card.addView(makeDivider());

        storageBadgeTv = makeBadge("未扫描");
        card.addView(makeActionRow("4. 扫描本地与 U 盘 .lrc 歌词",
                "离线匹配内置存储及外挂 U 盘歌词文件（点击立即扫描）", storageBadgeTv,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        startLocalScan();
                    }
                }));

        return card;
    }

    private LinearLayout buildDisplayCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("显示模式与交互控制"));

        effectValueTv = makeValueLabel("");
        card.addView(makeActionRow("歌词动效", "支持卡拉OK逐字、渐变流光、缩放弹跳、呼吸发光等", effectValueTv,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showEffectPicker();
                    }
                }));

        card.addView(makeDivider());

        linesValueTv = makeValueLabel("");
        card.addView(makeActionRow("歌词显示行数", "点击循环切换 1 / 2 / 3 / 5 行", linesValueTv,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (style.lineCount == 1) style.lineCount = 2;
                        else if (style.lineCount == 2) style.lineCount = 3;
                        else if (style.lineCount == 3) style.lineCount = 5;
                        else style.lineCount = 1;
                        LyricsPrefs.save(MainActivity.this, style);
                        syncSwitchesAndBadges();
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        card.addView(makeDivider());

        lockValueTv = makeValueLabel("");
        card.addView(makeActionRow("悬浮窗锁定状态", "锁定后点击完全穿透，不遮挡底层地图操作", lockValueTv,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        style.locked = !style.locked;
                        LyricsPrefs.save(MainActivity.this, style);
                        syncSwitchesAndBadges();
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        card.addView(makeDivider());

        Switch titleSw = new Switch(this);
        titleSw.setChecked(style.showTitle);
        card.addView(makeSwitchRow("显示歌名与歌手", "在歌词上方显示当前曲目标题", titleSw,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        style.showTitle = isChecked;
                        LyricsPrefs.save(MainActivity.this, style);
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        card.addView(makeDivider());

        Switch hidePauseSw = new Switch(this);
        hidePauseSw.setChecked(style.hideOnPause);
        card.addView(makeSwitchRow("暂停时自动隐藏", "音乐暂停或停止后收起悬浮窗", hidePauseSw,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        style.hideOnPause = isChecked;
                        LyricsPrefs.save(MainActivity.this, style);
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        card.addView(makeDivider());

        Switch hidePanoSw = new Switch(this);
        hidePanoSw.setChecked(style.hideOnPano);
        card.addView(makeSwitchRow("360 全景影像自动避让", "检测 sys.byd.pano=1 时自动隐藏歌词", hidePanoSw,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        style.hideOnPano = isChecked;
                        LyricsPrefs.save(MainActivity.this, style);
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        return card;
    }

    private LinearLayout buildAppearanceCard() {
        LinearLayout card = makeCard();
        card.addView(makeSectionTitle("尺寸、间距与双色配色"));

        card.addView(makeSliderRow("歌词字体大小", LyricsPrefs.FONT_MIN, LyricsPrefs.FONT_MAX, style.fontSize, " sp",
                new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        style.fontSize = value;
                        LyricsPrefs.save(MainActivity.this, style);
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        card.addView(makeSliderRow("悬浮框宽度", LyricsPrefs.WIDTH_MIN, LyricsPrefs.WIDTH_MAX, style.widthPct, "%",
                new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        style.widthPct = value;
                        LyricsPrefs.save(MainActivity.this, style);
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        card.addView(makeSliderRow("文本字间距", 0, LyricsPrefs.LETTER_MAX, style.letterSpacing, " (×0.01)",
                new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        style.letterSpacing = value;
                        LyricsPrefs.save(MainActivity.this, style);
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        card.addView(makeSliderRow("文本行间距", 0, LyricsPrefs.LINE_GAP_MAX, style.lineGap, " dp",
                new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        style.lineGap = value;
                        LyricsPrefs.save(MainActivity.this, style);
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        card.addView(makeDivider());

        card.addView(makeSliderRow("背景不透明度", 0, 100, style.bgAlpha, "%",
                new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        style.bgAlpha = value;
                        LyricsPrefs.save(MainActivity.this, style);
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        card.addView(makeSliderRow("当前行不透明度", 20, 100, style.textAlpha, "%",
                new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        style.textAlpha = value;
                        LyricsPrefs.save(MainActivity.this, style);
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        card.addView(makeSliderRow("其他行不透明度", 10, 100, style.otherAlpha, "%",
                new IntConsumer() {
                    @Override
                    public void accept(int value) {
                        style.otherAlpha = value;
                        LyricsPrefs.save(MainActivity.this, style);
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        card.addView(makeDivider());

        TextView presetAction = makeValueLabel("一键套用 ›");
        card.addView(makeActionRow("推荐双色配色方案", "8 套热门配色（同时设置当前行与其他行颜色）", presetAction,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showColorPresetPicker();
                    }
                }));

        textColorChip = makeColorChip(style.textColor);
        card.addView(makeActionRow("当前歌词颜色", "正在演唱的焦点行颜色", textColorChip,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showColorPicker("选择当前歌词颜色", style.textColor, new IntConsumer() {
                            @Override
                            public void accept(int color) {
                                style.textColor = color;
                                paintChip(textColorChip, color);
                                LyricsPrefs.save(MainActivity.this, style);
                                if (style.enabled) LyricsService.sync(MainActivity.this);
                            }
                        });
                    }
                }));

        otherColorChip = makeColorChip(style.otherColor);
        card.addView(makeActionRow("其他行歌词颜色", "上下相邻歌词与歌名颜色", otherColorChip,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showColorPicker("选择其他行歌词颜色", style.otherColor, new IntConsumer() {
                            @Override
                            public void accept(int color) {
                                style.otherColor = color;
                                paintChip(otherColorChip, color);
                                LyricsPrefs.save(MainActivity.this, style);
                                if (style.enabled) LyricsService.sync(MainActivity.this);
                            }
                        });
                    }
                }));

        bgColorChip = makeColorChip(style.bgColor);
        card.addView(makeActionRow("背景底板颜色", "配合背景透明度调节卡片质感", bgColorChip,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showColorPicker("选择背景颜色", style.bgColor, new IntConsumer() {
                            @Override
                            public void accept(int color) {
                                style.bgColor = color;
                                paintChip(bgColorChip, color);
                                LyricsPrefs.save(MainActivity.this, style);
                                if (style.enabled) LyricsService.sync(MainActivity.this);
                            }
                        });
                    }
                }));

        Switch strokeSw = new Switch(this);
        strokeSw.setChecked(style.strokeOn);
        card.addView(makeSwitchRow("文字外描边", "背景全透明时强烈建议开启，保证地图上方清晰可读", strokeSw,
                new CompoundButton.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                        style.strokeOn = isChecked;
                        LyricsPrefs.save(MainActivity.this, style);
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                    }
                }));

        strokeColorChip = makeColorChip(style.strokeColor);
        card.addView(makeActionRow("描边颜色", "默认纯黑描边", strokeColorChip,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showColorPicker("选择描边颜色", style.strokeColor, new IntConsumer() {
                            @Override
                            public void accept(int color) {
                                style.strokeColor = color;
                                paintChip(strokeColorChip, color);
                                LyricsPrefs.save(MainActivity.this, style);
                                if (style.enabled) LyricsService.sync(MainActivity.this);
                            }
                        });
                    }
                }));

        return card;
    }

    private void syncSwitchesAndBadges() {
        bindingUi = true;
        if (masterSwitch != null) masterSwitch.setChecked(style.enabled);
        if (demoSwitch != null) demoSwitch.setChecked(style.demoMode);
        bindingUi = false;

        boolean overlayOk = Settings.canDrawOverlays(this);
        overlayBadgeTv.setText(overlayOk ? "已授权" : "去授权 ›");
        styleBadge(overlayBadgeTv, overlayOk ? 0xFF10B981 : 0xFFF59E0B, overlayOk ? 0x2210B981 : 0x22F59E0B);

        boolean notifOk = MediaSessionChannel.isNotificationAccessGranted(this);
        notifBadgeTv.setText(notifOk ? "已授权" : "去授权 ›");
        styleBadge(notifBadgeTv, notifOk ? 0xFF10B981 : 0xFFF59E0B, notifOk ? 0x2210B981 : 0x22F59E0B);

        int lrcCount = LocalLyricsLibrary.count(this);
        storageBadgeTv.setText(lrcCount > 0 ? lrcCount + " 首" : "点击扫描 ›");
        styleBadge(storageBadgeTv, lrcCount > 0 ? 0xFF10B981 : 0xFF38BDF8, lrcCount > 0 ? 0x2210B981 : 0x2238BDF8);

        int effIdx = Math.max(0, Math.min(LyricsPrefs.EFFECT_NAMES.length - 1, style.effect));
        effectValueTv.setText(LyricsPrefs.EFFECT_NAMES[effIdx] + " ›");
        linesValueTv.setText(style.lineCount + " 行 ›");
        lockValueTv.setText(style.locked ? "已锁定（穿透）›" : "未锁定（可拖）›");
    }

    private void refreshDiagnostics() {
        LyricsService.Diagnostics d = LyricsService.getDiagnostics(this);
        String summary = "运行状态：" + (d.running ? (d.windowShowing ? "服务运行中 · 悬浮窗已显示" : "服务运行中 · 等待播放/条件隐藏") : "服务未启动")
                + "\n当前通道：" + d.activeSource
                + "\n当前曲目：" + d.songLine
                + "\n歌词来源：" + d.lyricsSource
                + (TextUtils.isEmpty(d.currentLyric) ? "" : "\n当前歌词：" + d.currentLyric);
        diagSummaryTv.setText(summary);

        String channels = "• 比亚迪媒体中继：" + d.bydStatus
                + "\n• 标准 MediaSession：" + d.sessionStatus
                + "\n• MediaBrowser 直连：" + d.browserStatus
                + "\n• 传统音乐广播：" + d.broadcastStatus;
        diagChannelsTv.setText(channels);
    }

    private void openOverlaySettings() {
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {
            openAppDetailsSettings();
        }
    }

    private void openNotificationListenerSettings() {
        try {
            Intent i = new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {
            final String comp = new ComponentName(this, LyricsNotificationListener.class).flattenToString();
            final String cmd = "adb shell cmd notification allow_listener " + comp;
            new AlertDialog.Builder(this)
                    .setTitle("当前车机隐藏了「通知使用权」页面")
                    .setMessage("未能直接打开系统通知使用权设置页。\n\n"
                            + "1. 本应用仍会自动尝试通过比亚迪媒体中继、MediaBrowser 直连及音乐广播获取歌词；\n"
                            + "2. 若需通吃全部第三方音乐 App，可在电脑/ADB 终端执行以下命令（一次性永久生效）：\n\n" + cmd)
                    .setPositiveButton("复制 ADB 命令", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(ClipData.newPlainText("adb", cmd));
                            }
                            toast("已复制到剪贴板");
                        }
                    })
                    .setNegativeButton("打开应用详情", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            openAppDetailsSettings();
                        }
                    })
                    .show();
        }
    }

    private void openBydAutoStartSettings() {
        try {
            Intent i = new Intent();
            i.setComponent(new ComponentName(
                    "com.byd.appstartmanagement",
                    "com.byd.appstartmanagement.frame.AppStartManagement"));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            toast("请将「车机悬浮歌词」的禁止后台启动开关设为关闭");
        } catch (Throwable ignored) {
            openAppDetailsSettings();
        }
    }

    private void openAppDetailsSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable ignored) {
            toast("请手动在系统设置中授权");
        }
    }

    private boolean hasStoragePermission() {
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
            return true;
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void startLocalScan() {
        if (scanHandle != null) {
            return;
        }
        if (!hasStoragePermission()) {
            pendingScanAfterPerm = true;
            try {
                requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_STORAGE);
            } catch (Throwable ignored) {
                toast("请在系统设置中授予存储权限后再扫描");
            }
            return;
        }

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(8));

        final TextView statusTv = new TextView(this);
        statusTv.setText("正在扫描车机存储与 U 盘目录…");
        statusTv.setTextSize(14f);
        box.addView(statusTv);

        final ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setIndeterminate(true);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(18));
        pbLp.topMargin = dp(12);
        box.addView(pb, pbLp);

        final TextView detailTv = new TextView(this);
        detailTv.setTextSize(12f);
        detailTv.setTextColor(0xFF94A3B8);
        detailTv.setMaxLines(2);
        detailTv.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        detailTv.setPadding(0, dp(8), 0, 0);
        box.addView(detailTv);

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("扫描本地 .lrc 歌词")
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("停止", null)
                .create();
        dlg.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface dialog) {
                Button btn = dlg.getButton(DialogInterface.BUTTON_NEGATIVE);
                if (btn != null) {
                    btn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (scanHandle != null) scanHandle.cancel();
                            dlg.dismiss();
                        }
                    });
                }
            }
        });
        dlg.show();

        scanHandle = LocalLyricsLibrary.scan(this, new LocalLyricsLibrary.Progress() {
            @Override
            public void onProgress(final int stage, final int done, final int total, final String detail) {
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (stage == 1) {
                            pb.setIndeterminate(true);
                            statusTv.setText(total > 0 ? "扫描目录 " + done + "/" + total : "已发现 " + done + " 个歌词");
                        } else {
                            pb.setIndeterminate(false);
                            if (total > 0) {
                                pb.setMax(total);
                                pb.setProgress(done);
                            }
                            statusTv.setText("建立索引 " + done + "/" + total);
                        }
                        detailTv.setText(detail == null ? "" : detail);
                    }
                });
            }
        }, new LocalLyricsLibrary.Callback() {
            @Override
            public void onDone(final int count, final String message, final boolean cancelled) {
                uiHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        scanHandle = null;
                        if (dlg.isShowing()) dlg.dismiss();
                        if (!cancelled) {
                            toast(message);
                            syncSwitchesAndBadges();
                            if (count > 0) {
                                LyricsService.notifyLocalLibraryUpdated(MainActivity.this);
                            }
                        }
                    }
                });
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_STORAGE && pendingScanAfterPerm) {
            pendingScanAfterPerm = false;
            if (hasStoragePermission()) {
                startLocalScan();
            } else {
                toast("未获得存储权限，无法扫描本地歌词");
            }
        }
    }

    private void showColorPicker(String title, int currentColor, final IntConsumer onPicked) {
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(4);
        int pad = dp(18);
        grid.setPadding(pad, dp(14), pad, dp(10));

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(grid)
                .setNegativeButton("取消", null)
                .create();

        for (final int color : PALETTE) {
            View swatch = new View(this);
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(color);
            gd.setStroke(dp(color == currentColor ? 3 : 1), color == currentColor ? 0xFF38BDF8 : 0x55FFFFFF);
            swatch.setBackground(gd);

            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = dp(48);
            lp.height = dp(48);
            int m = dp(10);
            lp.setMargins(m, m, m, m);
            swatch.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onPicked.accept(color);
                    dlg.dismiss();
                }
            });
            grid.addView(swatch, lp);
        }
        dlg.show();
    }

    private void showEffectPicker() {
        String[] items = new String[LyricsPrefs.EFFECT_NAMES.length];
        for (int i = 0; i < items.length; i++) {
            items[i] = LyricsPrefs.EFFECT_NAMES[i] + "  —  " + LyricsPrefs.EFFECT_DESCS[i];
        }
        new AlertDialog.Builder(this)
                .setTitle("选择歌词动效")
                .setSingleChoiceItems(items, style.effect, new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        style.effect = which;
                        LyricsPrefs.save(MainActivity.this, style);
                        syncSwitchesAndBadges();
                        if (style.enabled) LyricsService.sync(MainActivity.this);
                        dialog.dismiss();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showColorPresetPicker() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        list.setPadding(pad, dp(10), pad, dp(10));
        scroll.addView(list);

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("推荐双色配色（当前行 / 其他行）")
                .setView(scroll)
                .setNegativeButton("取消", null)
                .create();

        for (int i = 0; i < PRESET_NAMES.length; i++) {
            final int curC = PRESET_COLORS[i][0];
            final int othC = PRESET_COLORS[i][1];
            final String name = PRESET_NAMES[i];

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(12), dp(12), dp(12));
            boolean selected = (style.textColor == curC && style.otherColor == othC);
            GradientDrawable rowBg = new GradientDrawable();
            rowBg.setColor(selected ? 0x3338BDF8 : 0xFF1E293B);
            rowBg.setCornerRadius(dp(10));
            if (selected) {
                rowBg.setStroke(dp(1), 0xFF38BDF8);
            }
            row.setBackground(rowBg);

            View dot1 = makeColorChip(curC);
            View dot2 = makeColorChip(othC);
            LinearLayout.LayoutParams d2Lp = new LinearLayout.LayoutParams(dp(26), dp(26));
            d2Lp.leftMargin = dp(8);
            row.addView(dot1, new LinearLayout.LayoutParams(dp(26), dp(26)));
            row.addView(dot2, d2Lp);

            TextView label = new TextView(this);
            label.setText(name + (selected ? "  ✓" : ""));
            label.setTextColor(0xFFF8FAFC);
            label.setTextSize(15f);
            LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lLp.leftMargin = dp(14);
            row.addView(label, lLp);

            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    style.textColor = curC;
                    style.otherColor = othC;
                    paintChip(textColorChip, curC);
                    paintChip(otherColorChip, othC);
                    LyricsPrefs.save(MainActivity.this, style);
                    if (style.enabled) LyricsService.sync(MainActivity.this);
                    toast("已应用配色：" + name);
                    dlg.dismiss();
                }
            });

            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(8);
            list.addView(row, rLp);
        }
        dlg.show();
    }

    // ---- UI Helper Builders ----

    private interface IntConsumer {
        void accept(int value);
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF131C31);
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), 0xFF1E293B);
        card.setBackground(bg);
        int p = dp(16);
        card.setPadding(p, p, p, p);
        return card;
    }

    private LinearLayout.LayoutParams cardLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(14);
        return lp;
    }

    private TextView makeSectionTitle(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFFE2E8F0);
        tv.setTextSize(16f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        tv.setLayoutParams(lp);
        return tv;
    }

    private View makeDivider() {
        View v = new View(this);
        v.setBackgroundColor(0xFF1E293B);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1));
        lp.topMargin = dp(8);
        lp.bottomMargin = dp(8);
        v.setLayoutParams(lp);
        return v;
    }

    private LinearLayout makeSwitchRow(String title, String subtitle, Switch sw,
                                       CompoundButton.OnCheckedChangeListener listener) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(0xFFF1F5F9);
        t.setTextSize(15.5f);
        textCol.addView(t);

        if (!TextUtils.isEmpty(subtitle)) {
            TextView s = new TextView(this);
            s.setText(subtitle);
            s.setTextColor(0xFF94A3B8);
            s.setTextSize(12.5f);
            s.setPadding(0, dp(2), 0, 0);
            textCol.addView(s);
        }

        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sw.setOnCheckedChangeListener(listener);
        row.addView(sw);
        return row;
    }

    private LinearLayout makeActionRow(String title, String subtitle, View trailing, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(0xFFF1F5F9);
        t.setTextSize(15f);
        textCol.addView(t);

        if (!TextUtils.isEmpty(subtitle)) {
            TextView s = new TextView(this);
            s.setText(subtitle);
            s.setTextColor(0xFF94A3B8);
            s.setTextSize(12f);
            s.setPadding(0, dp(2), 0, 0);
            textCol.addView(s);
        }

        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.leftMargin = dp(10);
        row.addView(trailing, trLp);
        row.setOnClickListener(click);
        return row;
    }

    private LinearLayout makeSliderRow(String label, final int min, int max, int current,
                                       final String suffix, final IntConsumer onRelease) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(0, dp(8), 0, dp(4));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        TextView nameTv = new TextView(this);
        nameTv.setText(label);
        nameTv.setTextColor(0xFFF1F5F9);
        nameTv.setTextSize(14.5f);
        head.addView(nameTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        final TextView valTv = new TextView(this);
        valTv.setText(current + suffix);
        valTv.setTextColor(0xFF38BDF8);
        valTv.setTextSize(14f);
        valTv.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(valTv);
        box.addView(head);

        SeekBar bar = new SeekBar(this);
        bar.setMax(max - min);
        bar.setProgress(Math.max(0, Math.min(max - min, current - min)));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                valTv.setText((progress + min) + suffix);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                onRelease.accept(seekBar.getProgress() + min);
            }
        });
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.topMargin = dp(4);
        box.addView(bar, bLp);
        return box;
    }

    private TextView makeBadge(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(dp(10), dp(5), dp(10), dp(5));
        styleBadge(tv, 0xFF94A3B8, 0x2294A3B8);
        return tv;
    }

    private void styleBadge(TextView tv, int textColor, int bgColor) {
        tv.setTextColor(textColor);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(8));
        tv.setBackground(bg);
    }

    private TextView makeValueLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(0xFF38BDF8);
        tv.setTextSize(14.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private View makeColorChip(int color) {
        View chip = new View(this);
        chip.setLayoutParams(new ViewGroup.LayoutParams(dp(34), dp(34)));
        paintChip(chip, color);
        return chip;
    }

    private void paintChip(View chip, int color) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(color);
        gd.setStroke(dp(1), 0x88FFFFFF);
        chip.setBackground(gd);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
