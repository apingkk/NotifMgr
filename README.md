# 通知管理 · NotifMgr

一个开源的 Android 通知管理工具：按应用查看正在显示的通知、展开通知类别；支持 **关闭 / 延时 / 隐藏此类** 通知；还带一个「正在运行的应用」监控页（进程 / 服务 / 内存，RSS 与 PSS 可切换）。

不联网、不收集任何数据；不依赖 Gradle / Jetpack，纯 Kotlin + 原生 View 手写 Material 3 配色，一个 `build.sh` 就能编出 APK。

[![License](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)
![minSdk](https://img.shields.io/badge/minSdk-26%20(Android%208.0)-3ddc84.svg)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7f52ff.svg)

## 截图

> 以下为**界面示意图**（由 `tools/make_screens.py` 生成，应用名与数据均为示例，不是真机截图，不含任何个人数据）。

| 通知列表 | 应用通知类别 | 正在运行的应用 | 关于 |
|:---:|:---:|:---:|:---:|
| ![通知列表](docs/screenshots/01-notification-list.png) | ![通知类别](docs/screenshots/02-notification-channels.png) | ![正在运行](docs/screenshots/03-running-apps.png) | ![关于](docs/screenshots/04-about.png) |

## 功能

- **通知管理**
  - 主页按应用列出**正在显示的通知**：每条应用显示图标、名称、「N 条通知 · M 个类别」，以及按类型统计的小标签（横幅 / 响铃 / 静默 / 其他 / 已隐藏）。
  - 点进应用 → **通知类别**页（照系统「通知管理」样式）：允许通知开关状态 + 全部类别（名称、副标题「横幅, 锁屏, 铃声 / 锁屏, 铃声 / 静默通知 / 已关闭」、当前条数、已隐藏标记）。
  - 点类别展开其下正在显示的通知 → 再点通知可选：**关闭当前通知 / 延时此类型…（15 分钟、1 小时、4 小时、明天 9 点、1 天、7 天、30 天、永久）/ 隐藏此类通知**。隐藏后，同渠道新通知会被自动撤销；隐藏规则可在 设置 →「已隐藏的通知」里查看与恢复。
  - **延时按通知类型（渠道）生效**：整类通知一起 `snoozeNotification`，之后同类型的新通知到达也会自动延时，到期自动恢复；「永久」= 10 年（系统对时长没有上限）。在 设置 →「已延时的通知类型」里可取消延时，取消时会把当时被延时的通知立刻拉回来。无渠道 ID 的旧式通知退化为单条延时。
  - 每个操作都标了执行方式：关闭 / 延时 = 通知监听撤销；隐藏此类 = 本机规则；改渠道请去系统页。本应用不修改任何渠道设置。
  - **操作结果回读**：撤销后等 350ms 检查这条通知是否还在。被系统拒绝（常驻 / 前台服务通知）时如实提示，并给出「打开系统类别设置」「强行停止该应用」两条出路；常驻通知会打「常驻」标签。
  - 对 `android` / `com.android.systemui` / `com.android.settings` 及安全类渠道（USB、无障碍、设备管理、上层显示、VPN 等）执行隐藏前会二次确认。
  - **已隐藏的通知**：每条规则显示应用名、包名、渠道名 + 渠道 ID、隐藏方式、创建时间、最近命中时间、命中次数、状态；点开可看详情并「恢复规则」，另有「恢复全部隐藏规则」（二次确认）。恢复只删除规则，已撤销的旧通知不会回来。
- **日志导出**（设置 → 其它 → 导出日志）：把设备与系统版本、应用版本、权限方式、状态自检、隐藏 / 延时规则摘要、设置、`listener.log`、`diag.log`、logcat 片段拼成一份纯文本，存到 `Android/data/com.eta.notifmgr/files/logs/`，可一键分享（系统分享面板）。不带通知标题和正文，通知 key 里的 tag 也打码成 `…`。
- **状态自检**（设置页）：通知使用权、监听器连接、权限方式可用性、类别能否读到（应用数 / 类别数）、系统给监听器的接收类型 `types` 实际值（如 `15 = 对话+提醒+静默+常驻`）、本机规则条数。
  - 长按类别 → 打开系统类别设置页（真正关掉渠道的那个开关在系统页里）。
- **正在运行的应用**（顶栏 `▶ 运行`）
  - 内存卡（已用 / 总计 / 可用 + 条）、状态统计（前台 / 可见 / 服务 / 常驻 / 缓存）、搜索（右侧 RSS / PSS 切换）、过滤标签（全部 / 用户 / 系统 / 有服务 / 仅缓存；前三个带当前数量）。
  - 应用卡片：图标、名称、包名、状态标签、「N 个进程 · M 个服务 · 内存」；点开看进程（pid、状态、内存）与服务（前台服务 / 服务、类名、组件名）列表。
  - 可强制停止应用（`am force-stop`）或结束单个进程（`kill -9`），都带二次确认。
  - **RSS / PSS 切换**：一键切换内存口径并记住选择。
- **权限方式（首次启动选择；之后点顶栏胶囊在手指位置弹出的小菜单里切换）**

  | 模式 | 能做什么 | 需要什么 |
  |---|---|---|
  | 普通（通知使用权） | 查看、关闭、延时、隐藏通知 | 系统「通知使用权」 |
  | Shizuku | 以上 + 读通知总开关 / 全部类别、运行中进程 | 安装并启动 [Shizuku](https://github.com/RikkaApps/Shizuku) 并授权 |
  | Root | 同 Shizuku | KernelSU / Magisk / APatch 给本应用授权 su |

- **关于页**：版本、简介、制作方式、第三方库、权限说明、开源许可、源码地址。

## 安装

- 到 [Releases](../../releases) 下载 APK 安装。
- 或自行构建（见下），产物 `NotifMgr-debug.apk`。

首次启动会弹窗选择权限方式；之后可在顶栏胶囊或 ⋮ → 设置 里修改。
授予「通知使用权」：系统设置 → 通知与状态栏 → 通知使用权 → 找到「通知管理器」开启（部分 ROM 需先在应用信息右上角 ⋮ 里打开「允许受限制的设置」）。

> Release 里的 APK 用作者自备的签名（非调试密钥）。如果你之前装过调试签名的版本，需要先卸载一次才能装上（签名不同不能覆盖安装）。

## 签名（自备 keystore）

从源码自行编译时默认用调试密钥（`debug.keystore`，只能用来试）；Release 里的 APK 用的是作者自己的签名。想长期使用 / 让用户能覆盖升级，就生成自己的签名：

```sh
# 1. 生成 keystore（JDK 9+ 默认 PKCS12，-storepass 和 -keypass 必须相同）
keytool -genkeypair -v -keystore notifmgr.jks -alias notifmgr \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass '你的口令' -keypass '你的口令' \
  -dname "CN=你的名字, O=NotifMgr, C=CN"

# 2. 用这个 keystore 构建（口令传给 build.sh）
KS=./notifmgr.jks KS_PASS='你的口令' KS_KEY_PASS='你的口令' KS_ALIAS=notifmgr \
  OUT=NotifMgr-release.apk sh build.sh

# 3. 检查签名（可选）
java -jar $SDK/build-tools/<版本>/lib/apksigner.jar verify --print-certs NotifMgr-release.apk
```

- **keystore 和口令一定要备份**：丢了以后没法用同一个签名发布新版本，用户只能卸载重装（数据全丢）。
- **keystore 不要提交到仓库**（`.gitignore` 已排除 `*.jks` / `*.keystore`），也别发给别人。
- 从调试签名换成自己的签名后，**已安装的旧版必须先卸载**（签名不同不能覆盖安装），卸载会清空已隐藏规则等数据。
- `build.sh` 默认用 `androiddebugkey` / 口令 `android`；换成自己的 keystore 时记得把 `KS_PASS` `KS_KEY_PASS` `KS_ALIAS` 一起传。

## 工作原理

- **通知**：`NotificationListenerService` 接收正在显示的通知与 `RankingMap`（通知重要度，用来区分横幅 / 响铃 / 静默）。
  - 类别全集和「允许通知」总开关来自 `dumpsys notification --noredact`（需要 Root 或 Shizuku）。
  - 隐藏此类：记录 `包名|渠道ID` 到 SharedPreferences，监听器收到同渠道通知立即 `cancelNotification`，并累加命中次数 / 最近命中时间。
  - 延时此类型：规则存 `snooze` prefs（`r:包名|渠道ID` = until/创建/命中/渠道名/当时延时的 key 列表）；监听器收到同类型新通知时按剩余时间 `snoozeNotification`，到期自动失效；取消时对记录的 key 用 1ms snooze 立刻到期拉回（不依赖 Root）。
  - 撤销回读：`cancelNotification` 没有回执，撤销 350ms 后查 `activeNotifications` 里该 key 是否还在，还在即视为系统拒绝（常驻 / 前台服务通知）。
- **正在运行**：
  - 进程：`dumpsys activity lru`（oom adj / procState / pid / 进程名）
  - 服务：`dumpsys activity services`（在设备端用 awk 精简后传回）
  - 内存：RSS 来自 `ps -A -o pid,rss`；PSS 来自 `/proc/<pid>/smaps_rollup`（PSS 需要 Root）
  - 总内存 / 可用：`ActivityManager.MemoryInfo`
- **Android 15+ 的通知类型过滤**：系统会给每个监听器记录允许的通知类型（`notification_policy.xml` 里的 `allowed types`）。本应用在 manifest 的 service 里声明了
  `android.service.notification.default_filter_types = CONVERSATIONS|ALERTING|SILENT|ONGOING`，
  全新安装后首次绑定即放行全部类型（对话、提醒、静默、常驻）。若手机里此前装过旧版而被系统记成只看「对话 + 提醒」，卸载重装一次即可刷新。

## 已知限制

- 常驻通知（`FLAG_ONGOING_EVENT` / 前台服务通知）能被列出，但受系统限制，监听器无法将其取消（「关闭当前通知」对它们无效）。
- 「普通（通知使用权）」模式读不到通知总开关与类别全集（只能显示已收到过通知的类别），也无法使用「正在运行的应用」。
- 隐藏规则只保存在本机；本次不提供导入导出。
- 部分系统（如 Honor / MagicOS 的夜间「睡眠清理」）会在深夜清理后台进程，进程被杀后监听器绑定会一起丢掉：期间收不到通知，隔天打开应用会在 1 秒内自动重连（需要 Root / Shizuku 模式；普通模式只能去系统「通知使用权」开关一次）。想减少被清理，请到系统的「应用启动管理 / 电池优化」里允许本应用自启动与后台活动。
- 列表里的内存：RSS 含共享页，通常偏大；PSS 按比例分摊共享页，与系统设置里看到的更接近。

## 构建（无需 Gradle）

需要：JDK 17+、Android SDK（platform 36 + build-tools 的 aapt2 / zipalign / d8 / apksigner）、kotlinc 2.x。

```sh
# 1. 下载 Shizuku API（4 个 aar 的 classes.jar 放到 ./.shizuku）
sh tools/get-shizuku-jars.sh

# 2. 指定依赖位置后构建（找不到会自动探测常见路径）
SDK=~/Android/Sdk KOTLIN=~/kotlinc SHIZUKU=./.shizuku sh build.sh
# 产物：./NotifMgr-debug.apk
```

`build.sh` 可用环境变量：`SDK` `AJ` `TOOLS` `D8` `SIGNER` `KOTLIN` `SHIZUKU` `KS` `KS_PASS` `KS_KEY_PASS` `KS_ALIAS` `OUT`。

## 目录结构

```
AndroidManifest.xml
AGENTS.md                    # 维护 / 修 bug 交接：构建、安装、数据源、踩过的坑
build.sh                     # 手动构建脚本
src/com/eta/notifmgr/
  MainActivity.kt            # 通知列表（按应用）
  ChannelsActivity.kt        # 应用通知类别
  RunningActivity.kt         # 正在运行的应用
  SettingsActivity.kt        # 设置（权限方式 / 状态自检 / 已隐藏通知）
  SelfCheck.kt               # 状态自检（监听器 / 权限 / 类别 / types / 规则数）
  AboutActivity.kt           # 关于
  ListenerService.kt         # 通知监听
  Actions.kt                 # 关闭 / 延时 / 隐藏 对话框
  Running.kt                 # 运行中应用数据（dumpsys / ps / smaps_rollup）
  Channels.kt                # 类别 & 应用信息
  Sh.kt                      # Root / Shizuku / 普通 三种权限方式执行 shell
  Hidden.kt                  # 隐藏规则
  Diag.kt                    # 操作日志 diag.log（动作 + 结果 + 错误，不含通知内容）
  LogExport.kt               # 日志导出（拼装 + 写文件 + LogProvider 只读分享）
  Snoozed.kt                 # 按通知类型的延时规则（含创建时间 / 最近命中 / 命中次数）
  M3.kt / Ui.kt              # Material 3 配色与控件
res/                         # 图标（自适应矢量图标）与字符串
docs/screenshots/            # README 示意图
tools/make_screens.py        # 生成示意图（Pillow）
tools/get-shizuku-jars.sh    # 下载 Shizuku API
```

## 致谢

- [Shizuku](https://github.com/RikkaApps/Shizuku) / [Shizuku-API](https://github.com/RikkaApps/Shizuku-API)（MIT）——非 Root 下执行特权命令
- [Running Services Monitor](https://github.com/biplobsd/running_services_monitor)——「正在运行的应用」的灵感来源

## 许可

[GPL-3.0](LICENSE)
