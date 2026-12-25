# 车机悬浮歌词（BYD DiLink Floating Lyrics）

专为比亚迪 DiLink 安卓车机平板设计的悬浮歌词应用（实测适配海豹08 / DiLink 150 Android 14，兼容 Android 7.0 – 15 / DiLink 全系），在导航、桌面及任意应用上方实时显示同步歌词，支持自由拖拽定位、排版精调、首行语音头像避让以及通电自启动保活。

---

## 核心特性

### 1. 四通道全场景媒体监听与歌词同步
按优先级自动级联切换，覆盖比亚迪车机各类音源：
1. **比亚迪媒体中继通道（`BydMediaChannel`）**：对接车机 `com.byd.mediacontroller` 媒体中继接口，自动读取播放状态与曲目信息。
2. **标准 `MediaSession` 通道（`MediaSessionChannel`）**：授权通知使用权后通吃车机自带聚合音乐（酷狗 / 网易云 / QQ 音乐等）与三方播放器。
3. **零权限 `MediaBrowser` 直连通道（`MediaBrowserChannel`）**：无需通知使用权即可直连蓝牙音乐、本地播放器及公开的 `MediaBrowserService`，内置蓝牙 AVRCP 防抖检测。
4. **传统 / 车机音乐广播兜底（`MediaBroadcastChannel`）**：监听系统及第三方播放器的 `metachanged` / `playstatechanged` 广播。

歌词来源按优先级自动匹配：**播放器直推/内嵌 LRC → 本地/U 盘 `.lrc` 歌词库 → 多源在线歌词（`api.lrc.cx` / 网易云 / LRCLIB / 酷狗）+ 离线缓存**，支持歌词时间轴 ±0.5s 快捷微调与候选源切换。

### 2. 自由悬浮窗与精细排版定制
- **自由拖拽与位置记忆**：解锁状态下可直接在车机平板上拖动悬浮条，或使用滑块/快捷定位（顶部居中、顶部偏左、屏幕中央、底部上方），横屏 / 竖屏位置独立记忆。
- **行车安全锁定（触摸穿透）**：开启锁定后悬浮歌词不拦截任何点击，直接穿透操作下方导航。
- **字号与间距调节**：
  - 字号：`16 sp` – `52 sp`（支持悬浮条轻点快捷 `A-` / `A+`）
  - 字间距：`0.00 em` – `0.40 em`
  - 行间距：`0 dp` – `32 dp`（同时作用于折行行距与双行预告间距）
- **文本外描边与高对比度样式**：支持开启/关闭圆角外描边、自由调节描边粗细（`1.0 dp` – `6.0 dp`）与 6 种描边配色；支持 5 种车载高对比度字体色板、背景透明度（`0%` – `85%`）、左/中/右对齐、双行预告及日夜主题自动跟随。

### 3. 「迪迪虾避让」（首行语音卡通头像留白）
针对比亚迪车机顶部居中语音卡通头像场景，在**第一视觉行**自动切出水平留白区（例如：`我是歌词我（留白）是歌词我是歌词`），避免首行歌词与头像重叠：
- **留白位置偏移**：`-400 dp` – `+400 dp`（基于悬浮框水平中心），配 `左移 -5dp` / `居中 0dp` / `右移 +5dp` 微调按钮，无论悬浮框拖到屏幕何处均可精准对齐头像。
- **留白宽度**：`32 dp` – `200 dp`（默认约 2.5 个汉字宽度），随字号动态提示折合汉字数。
- 超长歌词自动折行至第二行并铺满全宽（第二行不做留白）；主界面实时预览区提供半透明虚线占位框辅助对齐，车机桌面实际悬浮窗纯净无遮挡。

### 4. 比亚迪车机专项适配与后台保活
- **360° 全景影像自动避让**：监听车机 `sys.byd.pano` 状态，倒车或打开 360 全景影像时自动隐藏悬浮歌词，退出后自动恢复。
- **通电自启动与多级保活**：`CarBootReceiver`（支持 Direct Boot）+ 前台服务 + 定时 `JobScheduler` 守护 + 划卡任务恢复闹钟 + 比亚迪自启动管理与电池优化白名单快捷入口。

---

## 车机安装与配置指南

1. **下载安装包**：前往本仓库 [Releases](https://github.com/caoyao2024/byd-lyrics/releases) 下载最新 `BydFloatingLyrics-v*.apk` 并安装到车机。
2. **授予悬浮窗权限**：打开应用，点击「1. 悬浮窗显示权限」→ 允许「显示在其他应用上层」。
3. **配置音乐通道**：
   - 蓝牙音乐可直接通过零权限通道出词；
   - 如需通吃车机自带聚合音乐（酷狗 / 网易云 / QQ），点击「2. 音乐通道与通知使用权」开启通知使用权；若车机隐藏了原生通知使用权页面，可通过 ADB 一次性授权（重启永久生效）：
     ```bash
     adb shell cmd notification allow_listener com.dilink.floatinglyrics/com.dilink.floatinglyrics.service.CarNotificationListenerService
     ```
   - 离线或网络受限时，可在「2. 音乐通道与通知使用权」中扫描车机存储 / U 盘 `.lrc` 歌词文件。
4. **开启自启动与保活**：点击「3. 车机自启动与后台保活白名单」，在比亚迪「应用自启动管理」中允许后台启动，并申请忽略电池优化。
5. **调整位置与「迪迪虾避让」**：打开主开关显示悬浮歌词，拖到理想位置后按需微调字号、字/行间距、描边及「迪迪虾避让」偏移与宽度，确认无误后开启「锁定位置（触摸穿透）」。

---

## 项目结构

```text
app/src/main/java/com/dilink/floatinglyrics/
├── channels/          # 四通道媒体监听（BydMediaChannel / MediaSession / MediaBrowser / Broadcast）
├── data/              # LyricsPrefs 与 Direct-Boot 配置持久化
├── lyrics/            # LrcParser、LocalLyricsLibrary（本地/U盘扫描）、LyricsFetcher（多源在线补全）
├── media/             # MediaRepository 统一调度与 BluetoothAvrcpLyricDetector 蓝牙防抖
├── receiver/          # CarBootReceiver 通电自启与 KeepAliveReceiver 保活接收器
├── service/           # FloatingLyricService 悬浮窗前台服务、CarNotificationListenerService、KeepAliveJobService
├── ui/
│   ├── MainActivity.kt
│   └── view/
│       ├── DidixiaGapLayout.kt     # 纯 Kotlin 首行避让排版引擎
│       └── StrokedLyricTextView.kt # 圆角外描边 + 首行留白渲染控件
└── util/              # BydSystemProbe 车机探测与 PanoramaStateReader 360 全景检测
```

---

## 本地编译与测试

环境要求：JDK 17+、Android SDK（API 34）、Gradle 8.8。

```bash
# 运行单元测试（含 LRC 解析、蓝牙防抖、架构配置与迪迪虾排版引擎共 21 项测试）
gradle testDebugUnitTest --no-daemon

# 构建 Debug 包
gradle assembleDebug --no-daemon
```

> 注：出于安全考虑，仓库 `.gitignore` 已排除本地签名密钥 `keystore/` 与 `local.properties`。如需自行构建正式签名 Release 包，请在项目根目录放置 `keystore/release.keystore` 或在 `app/build.gradle.kts` 中配置你自己的 `signingConfigs`。

---

## 致谢

- 四通道媒体监听思路、360° 全景避让与本地 `.lrc` 扫描方案参考自 [caoyao2024/byd-lyrics](https://github.com/caoyao2024/byd-lyrics)。
