# 车机悬浮歌词（BYD DiLink Floating Lyrics）

专为比亚迪 DiLink 安卓车机平板设计的轻量级悬浮歌词应用（实测适配海豹 08 / DiLink 150 Android 14，兼容 Android 7.0 – 15 / DiLink 全系；R8 瘦身正式包仅 **2.0 MB**）。在导航、桌面及任意应用上方实时显示同步歌词，支持 **1–5 行展示**、**固定高度防抖动**、**6 种热门切词特效**、**KTV 逐字高亮**、**悬浮窗下方实时「迪迪虾避让」微调**、**7 源歌词下拉直选** 以及 **通电自启动保活**。

---

## 核心特性

### 1. 四通道媒体监听 & 7 源歌词下拉直选
按优先级自动级联监听，覆盖比亚迪车机各类音源：
1. **比亚迪媒体中继通道（`BydMediaChannel`）**：对接车机 `com.byd.mediacontroller` 媒体中继接口，自动读取播放状态、曲目与内嵌歌词。
2. **标准 `MediaSession` 通道（`MediaSessionChannel`）**：授权通知使用权后通吃车机自带聚合音乐（酷狗 / 网易云 / QQ 音乐等）与三方播放器。
3. **零权限 `MediaBrowser` 直连通道（`MediaBrowserChannel`）**：无需通知使用权即可直连蓝牙音乐、本地播放器及公开的 `MediaBrowserService`，内置蓝牙 AVRCP 实时歌词防抖检测（自动过滤非音乐应用，避免频繁唤起）。
4. **传统 / 车机音乐广播兜底（`MediaBroadcastChannel`）**：监听系统及第三方播放器的 `metachanged` / `playstatechanged` 广播，自动拦截 `"[]"` 等空 JSON 占位行。

主界面预览卡片提供 **常驻 7 项歌词源下拉选择器**（随时可一键切换并持久记忆）：
- **自动优先**（车机内嵌 LRC → 本地缓存 / U 盘 `.lrc` → 在线多源）
- **车机内嵌 LRC**（优先使用车机/播放器直通完整 LRC）
- **本地 / U 盘 `.lrc` 歌词库**（支持离线扫描车机存储与 U 盘）
- **网易云逐字 KTV / 在线歌词**（支持 `/api/song/lyric/new?yv=1` YRC 逐字时间戳）
- **LRC.CX 在线歌词**（`api.lrc.cx`）
- **LRCLIB 同步歌词**（`lrclib.net`）
- **酷狗在线歌词**（`lyrics.kugou.com`）
- 支持歌词时间轴 `±0.5s` 快捷微调与一键重新匹配。

### 2. 多行悬浮窗、固定高度与精细排版
- **自由拖拽与无顶边限制定位**：解锁时可在平板任意拖动，横/竖屏位置独立记忆；垂直位置 `Y` 支持 **`-5%` ～ `100%`**（解除顶部边缘限制，可贴顶甚至越过状态栏对齐车机顶栏），提供 4 组快捷定位预设。
- **固定高度防跳动**：歌词容器默认采用**自动固定高度**（按行数/字号/行距锁定恒定像素高度，单双行切词与歌尾 0 跳动，方便精准点击下方工具栏），也可手动固定为 `60 dp` – `320 dp`。
- **行车安全锁定（触摸穿透）**：开启锁定后悬浮窗不拦截任何触控，直接穿透操作下方导航。
- **1–5 行多行展示与独立字号**：
  - 歌词显示行数：`1` – `5` 行（待播行支持渐隐层次感）
  - 当前句字号：`16 sp` – `52 sp`（悬浮条轻点支持 `A-` / `A+` 快捷调节）
  - 待播放字号：`12 sp` – `44 sp` 独立调节
  - 字间距：`0.00 em` – `0.40 em`；行间距：`0 dp` – `32 dp`；支持左 / 中 / 右对齐。

### 3. 配色、描边、歌名样式、切词特效与 KTV 逐字高亮
- **全项 RGBA 颜色自定义**：提供 **8 组精选双色搭配**（一键套用当前句 + 待播放配色），并对**当前播放歌词、待播放歌词、顶部歌名行、外描边、KTV 已唱高亮**全部提供色板与 **RGBA 颜色选择器**。
- **歌名与歌手样式定制**：可开关顶部歌名行，独立设置字号（`10 sp` – `28 sp`）、加粗与 RGBA 颜色。
- **文本圆角外描边 & 背景透明**：描边粗细 `1.0 dp` – `6.0 dp`，背景透明度 `0%` – `85%`。
- **6 种热门切词特效**：`上滑滚屏`、`3D 翻转`、`柔和淡入`、`弹性聚焦`、`流光侧滑`、`轻盈落入`（支持一键预览）。
- **KTV 逐字高亮（卡拉 OK 扫光，默认关闭）**：
  - 开启后，网易云 YRC / 增强 LRC（`<mm:ss.xx>`）实现毫秒级真逐字卡点，普通 LRC 按句间时长平滑扫光；
  - 采用纯 `Canvas.clipRect` 双层轻量绘制，**兼容「迪迪虾避让」**（自动跳过中间留白只扫文字段）。

### 4. 「迪迪虾避让」（悬浮窗首行语音头像留白 + 桌面实时微调）
针对比亚迪车机顶部居中语音卡通头像场景，自动对**悬浮窗最顶部一行**（开启歌名行时避让歌名行，关闭歌名行时避让首行歌词）切出水平留白区：
- **悬浮窗下方实时微调条**：由于打开主界面时车机会自动隐藏迪迪虾头像，开启避让后回到车机桌面/导航，**轻点未锁定的悬浮窗**即可在悬浮窗正下方弹出两排工具条，直接点击 `◀-15` / `-5` / `归零` / `+5` / `+15▶` 与 `宽-` / `宽+` 实时对齐真实头像。
- **精细参数**：留白偏移 `-400 dp` – `+400 dp`，留白宽度 `32 dp` – `200 dp`，主界面预览区带半透明虚线辅助框。

### 5. 比亚迪车机专项适配与后台保活
- **360° 全景影像自动避让**：监听车机 `sys.byd.pano`，倒车或打开 360 全景时自动隐藏悬浮歌词，退出后自动恢复。
- **通电自启动与多级保活**：`CarBootReceiver`（支持 Direct Boot）+ 前台服务 + 定时 `JobScheduler` 守护 + 划卡任务恢复闹钟 + 比亚迪自启动管理与电池优化白名单快捷入口 + `CrashLogger` 异常诊断记录。

---

## 车机安装与配置指南

1. **下载安装包**：前往本仓库 [Releases](https://github.com/caoyao2024/byd-lyrics/releases) 下载最新 `BydFloatingLyrics-v*.apk`（约 2.0 MB）安装到车机。
2. **授予悬浮窗权限**：打开应用，点击「1. 悬浮窗显示权限」→ 允许「显示在其他应用上层」。
3. **配置音乐通道**：
   - 蓝牙音乐可直接通过零权限通道出词；
   - 如需通吃车机自带聚合音乐（酷狗 / 网易云 / QQ），点击「2. 音乐通道与通知使用权」开启通知使用权；若车机隐藏了原生通知使用权页面，可通过 ADB 一次性授权（重启永久生效）：
     ```bash
     adb shell cmd notification allow_listener com.dilink.floatinglyrics/com.dilink.floatinglyrics.service.CarNotificationListenerService
     ```
   - 离线或网络受限时，可在「2. 音乐通道与通知使用权」中扫描车机存储 / U 盘 `.lrc` 歌词文件。
4. **开启自启动与保活**：点击「3. 车机自启动与后台保活白名单」，在比亚迪「应用自启动管理」中允许后台启动，并申请忽略电池优化。
5. **调整位置与「迪迪虾避让」**：打开主开关显示悬浮歌词，按需在预览卡片下拉框选择歌词源；回到桌面后拖动悬浮窗并轻点悬浮窗微调迪迪虾留白偏移，对齐后点击「锁定」开启触摸穿透。

---

## 项目结构

```text
app/src/main/java/com/dilink/floatinglyrics/
├── channels/          # 四通道媒体监听（BydMediaChannel / MediaSession / MediaBrowser / Broadcast）
├── data/              # LyricsPrefs 与 Direct-Boot 配置持久化
├── lyrics/            # LrcParser（LRC/YRC/增强LRC/JSON）、LocalLyricsLibrary、LyricsFetcher（多源在线补全）
├── media/             # MediaRepository 统一调度与 BluetoothAvrcpLyricDetector 蓝牙/广播防抖
├── receiver/          # CarBootReceiver 通电自启与 KeepAliveReceiver 保活接收器
├── service/           # FloatingLyricService 悬浮窗前台服务、CarNotificationListenerService、KeepAliveJobService
├── ui/
│   ├── MainActivity.kt
│   ├── ColorPickerDialog.kt        # RGBA 调色盘
│   ├── LyricTransitionAnimator.kt  # 6 种硬件加速切词动画
│   └── view/
│       ├── DidixiaGapLayout.kt     # 纯 Kotlin 首行避让排版引擎
│       └── StrokedLyricTextView.kt # 圆角外描边 + 首行留白 + KTV 裁剪扫光控件
└── util/              # BydSystemProbe 车机探测、PanoramaStateReader 360 全景检测、CrashLogger
```

---

## 本地编译与测试

环境要求：JDK 17+、Android SDK（API 34）、Gradle 8.8。

```bash
# 运行全部单元测试（含 LRC/YRC 解析、空占位过滤、蓝牙防抖、架构配置与迪迪虾排版共 25 项测试）
gradle testDebugUnitTest testReleaseUnitTest --no-daemon

# 构建 Debug 包
gradle assembleDebug --no-daemon

# 构建 R8 瘦身签名 Release 包（约 2.0 MB，需配置 keystore/release.keystore）
gradle assembleRelease --no-daemon
```

> 注：出于安全考虑，仓库 `.gitignore` 已排除本地签名密钥 `keystore/` 与 `local.properties`。如需自行构建正式签名 Release 包，请在项目根目录放置 `keystore/release.keystore` 或在 `app/build.gradle.kts` 中配置你自己的 `signingConfigs`。

---

## 致谢

- 四通道媒体监听思路、360° 全景避让与本地 `.lrc` 扫描方案参考自 [caoyao2024/byd-lyrics](https://github.com/caoyao2024/byd-lyrics)。
