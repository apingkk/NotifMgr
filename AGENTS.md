# AGENTS.md — 给以后维护 / 修 bug 的说明

本文件是给未来的自己（或协作者 / AI 助手）看的工程交接：怎么编、怎么装、怎么验、踩过哪些坑。

## 架构与色彩的目标态（仅作收敛参考）

颜色与架构的「重来一次会怎么搭」写在 Skill `android-tool-app-kit` 的 `references/design-v2.md`
（离线调色板三层 token / 动态色只换 accent / 对比度单测 / 单 Activity + Fragment / reducer + schema 版本号 / RecyclerView）。
**只作后续收敛的对照，不推倒重写**：现有「每页一个 Activity + switchTab + ScrollView 分批」继续沿用。
碰到某块代码要改时顺手收敛那一步即可（收敛清单 A~E 见该文件第三节）。

## 仓库与产物

- 源码唯一真相：本目录（`/workspace/NotifMgr`）。它和 GitHub `Apingkk/NotifMgr` 的 `main` 同步。
- 构建产物（不进仓库）：`NotifMgr-debug.apk`（调试签名）、`NotifMgr-release.apk`（发布签名）、`build/`。
- **下载文件名规则（用户要求）**：发到 GitHub Release 的 APK 文件名末尾要带版本号，如 `NotifMgr-v1.1.7.apk`
  （`exportRelease` 会自动额外产出 `NotifMgr-v<versionName>.apk`；上传 asset 用这个名字，不要用裸的 `NotifMgr-release.apk`）。
- 发布签名材料在仓库**外**：`/workspace/NotifMgr-signing/`
  - `notifmgr.jks`：PKCS12，RSA 4096，别名 `notifmgr`，DN `CN=NotifMgr, O=Apingkk, C=CN`，有效到 2054-05-15
  - `password.txt`：keystore 口令（`-storepass` 与 `-keypass` 同一个）
  - 证书 SHA-256：`4474c0d188e79546755330fcba21b76fdb22d6016a9223e34d5e170bad12a384`
  - **不要提交进仓库、不要外传**；丢了就没法再用同一签名升级。

## 文档结构与编写规范（用户规则）

对外文档分五份，新增功能先判断归属再动笔：

- `README.md`：只面向首次访问者（用途 / 功能 / 安装 / 权限差异 / 已知限制），一屏到两屏（≤ 120 行）。
  不写实现、文件路径、XML 字段、Shell 命令、数据库结构、完整排障过程；功能用用户视角描述。
- `docs/usage.md`：操作与权限差异、动作的可撤销性。
- `docs/compatibility.md`：兼容性结论必须标「已实测 / 理论可行 / 需用户验证」。
- `docs/advanced.md`：原理、命令（标 adb shell / su / Termux）、ROM 差异、类型过滤、备份与回滚、高风险操作的影响/备份/恢复。
- `docs/development.md`：构建、签名、安装、目录结构。

硬性约束：不承诺所有系统通知都能关闭，不承诺已撤销的通知可以恢复。
命令与代码只出现在 advanced / development。`AGENTS.md`（本文件）保持开发者视角。

## 构建（Gradle）

```sh
cd /workspace/NotifMgr

# 发布版（和 GitHub Release 同签名；自动读 ../NotifMgr-signing/notifmgr.jks + password.txt，并复制到 ./NotifMgr-release.apk）
./gradlew exportRelease

# 只出包：build/outputs/apk/release/NotifMgr-release.apk
./gradlew assembleRelease

# 结构门禁（CI 同款：detekt，只拦 baseline 之外的新问题）
./gradlew detekt

# 调试版（AGP 自带 debug 签名，产物根目录 ./NotifMgr-debug.apk 用 exportDebug）
./gradlew assembleDebug
```

- 构建：AGP 9.5.3（内建 Kotlin **2.2.10**，不 apply kotlin-android / 不装 Compose 插件）+ Gradle 9.9.4（`./gradlew` / 本机 `/workspace/apkbuild/gradle-9.9.4/bin/gradle`）。
  源码/资源目录没搬：`build.gradle.kts` 的 `sourceSets.main` 指到仓库根的 `src/`、`res/`、`AndroidManifest.xml`。
  **坑**：`java.setSrcDirs("src")` 和 `kotlin.setSrcDirs("src")` 两个都要设。只设 java 时 AGP 9 内建 Kotlin 压根不编译 .kt，
  dex 里只有 kotlin-stdlib，装上启动就 `ClassNotFoundException: com.eta.notifmgr.LogProvider`（provider 先崩）。
- `AndroidManifest.xml` 里**不能有 `package` 属性**（AGP 8+ 强制，改由 `namespace = "com.eta.notifmgr"`）；
  `minSdk 26` / `targetSdk 36` / `compileSdk 36` 在 `build.gradle.kts`；`versionCode` / `versionName` 仍留在 manifest（DSL 不重复设）。
- **Compose 已回退**（2026-01-01，收敛清单 B）：`AboutActivity` 改回原生 View，删了 `ComposeUi.kt`、
  compose 插件 / BOM / `activity-compose` / `buildFeatures.compose`，`compileSdk` 从 37.1 降回 36。
  Jetpack 依赖只剩 `androidx.core:core:1.18.0`（insets / WindowCompat，要求 compileSdk 36）和
  `androidx.swiperefreshlayout:swiperefreshlayout:1.2.0`。debug APK 2.8 MB、release（R8）~271 KB，回到「纯原生 View」。
  别再为一个页面引 Compose（之前 About 一页让 debug 包从 ~2.7 MB 涨到 ~12 MB）。
- 本机（ARM 设备 proot）特有配置（**不入库**）：
  - `local.properties`：`sdk.dir=/workspace/gradle-sdk`（`platforms/android-36` 软链到 apkbuild/sdk、`build-tools/36.0.0` 软链 armtools 的 aapt2 等）
  - `~/.gradle/gradle.properties`：`android.aapt2FromMavenOverride=/workspace/apkbuild/armtools/build-tools/aapt2`（AGP 从 Maven 下的 aapt2 是 x86_64）
  - `/workspace/gradle-sdk/build-tools/36.0.0` 必须有 `core-lambda-stubs.jar`（官方 zip 里拿的），否则报 "Installed Build Tools revision 36.0.0 is corrupted"
- 首次克隆后若没有 Shizuku classes.jar：`sh tools/get-shizuku-jars.sh`（下载 API 13.1.5 的 4 个 aar 并解出 classes.jar 到 `./.shizuku`；`dependencies` 里用 `fileTree(".shizuku")` 引）。
- 改版本号：`AndroidManifest.xml` 的 `android:versionCode` / `android:versionName`（`AboutActivity` 的版本信息是从 PackageManager 读的，不用改代码）。
- 旧的 `build.sh` 已删除（要 Gradle 解析 AndroidX 依赖）。Gradle 是唯一构建方式。
- 依赖解析：本机 Gradle 缓存已有 `androidx.core:1.18.0` 及其传递依赖；`--offline` 可跑。首次见 `No cached version of androidx.collection:collection:1.4.2` 之类，去掉 `--offline` 跑一次即可。

## 安装 / 换签名后必做

```sh
# 1) 装包（经 /data/local/tmp，注意 chmod 644）
cp NotifMgr-release.apk /data/local/tmp/ && chmod 644 /data/local/tmp/NotifMgr-release.apk
pm install -r /data/local/tmp/NotifMgr-release.apk      # 换签名时先 pm uninstall com.eta.notifmgr

# 2) 重新绑定通知监听器（覆盖安装/重装后经常不自动连）
cmd notification disallow_listener com.eta.notifmgr/com.eta.notifmgr.ListenerService
sleep 1
cmd notification allow_listener com.eta.notifmgr/com.eta.notifmgr.ListenerService
# 首次 allow 前最好先 am start 打开一次 App（新装应用是 stopped 状态）

# 3) 换签名 / 卸载重装后，KernelSU 里要在「超级用户 → 通知收纳」详情页重新打开「超级用户」开关
#    （.allowlist 里要有 notifmgr，否则 Sh.kt 读 dumpsys 全部失败，主页类别数会变少）

# 4) 检查
dumpsys notification | grep -c com.eta.notifmgr                # 监听器在 Live 列表里
abx2xml /data/system/notification_policy.xml /data/local/tmp/p.xml && grep -A2 request_listeners /data/local/tmp/p.xml
#   应看到 <allowed types="15" />（默认类型过滤 = 全类型）
```

- 换签名后如需保留配置：`shared_prefs/{cfg,hidden}.xml` 可先备份、卸载、重装后写回。
  写回时三件事都要做：`chown <新uid>:<新uid>`、`chcon u:object_r:app_data_file:s0:<新 categories>`（照该目录原本的上下文，如 `app_data_file:s0:c10,c257,c512,c768`）、`chmod 660`。备份位置 `/data/local/tmp/notifmgr_bak2`。

## 列表分批加载（v2.1.0 后）

- 「应用」页（`MainActivity`，`CHUNK = 14`）和「消息」页（`HistoryActivity`，`CHUNK = 14`）都是 `ScrollView + LinearLayout` + 手动分批 `addView`：
  顶部先建一批，滚到距底部 < 900dp 时 `appendNext()` 再建下一批；末尾有一行灰色「上滑加载更多（已显示 N / M）」，加载完隐藏。
- 消息页 `refresh()` 重建时：`curList` 换新、`rendered = 0`、先放 footer、`appendNext()` 一批，再 `while (rendered < prevRendered) appendNext()` 把刷新前已经建过的条数补齐（滚动位置才不跳）；`footer` 永远挂在 `content` 最后一个位置，插入用 `content.addView(v, (childCount - 1).coerceAtLeast(0), …)`。
- 消息页每张卡都有左滑手势（`swipeWrap`：`swipeViews/swipeRows/swipeBg` 三个 map 按 key 登记），所以分批比 RecyclerView 更合算；暂不换 RecyclerView（要动左滑那套）。真机上 200 组以上观感仍然顺（本机 28 组实测：首屏 14 条，滑到底触发第二批）。
- `PageScaffold.kt` 的 `onScroll` 回调就是懒加载的触发点（在 NavHider 之后调）。

## 静态检查（detekt，只拦新增）

- 插件 `dev.detekt` 2.0.0-alpha.8（`build.gradle.kts` plugins）；只开 `complexity` 里的 6 条：
  LongMethod>120、LargeClass>600、TooManyFunctions（文件/类>30、object>40）、LongParameterList（函数>8、构造>10）、
  CyclomaticComplexMethod>25、NestedBlockDepth>6；`buildUponDefaultConfig = false`，没列的就是不启用。
- 配置 `config/detekt/detekt.yml`（detekt 2.0 字段名是 `allowedLines` / `allowedComplexity` / `allowedDepth` /
  `allowedFunctionsPerFile` …，写老名字会被 validation 拦）；baseline `config/detekt/baseline.xml`（23 条，冻结在
  `1ba71a8` 之后的状态：RunningActivity/SettingsActivity 的 LargeClass、MainActivity/RunningActivity/SettingsActivity 的
  LongMethod、Capture/Capture.kt 的 TooManyFunctions 等）。
- `detekt { source.setFrom(files("src")) }` 只扫正式源码，不扫 `test/`。
- **JDK 25 坑**：Gradle 跑在 JDK 25 上，detekt 2.0 的 Kotlin 编译器要 `jvmTarget = "17"`（`Detekt` 和
  `DetektCreateBaselineTask` 两种任务都要设，`build.gradle.kts` 里已设）。1.23.x 在 JDK 25 上直接跑不起来（报 25.0.5.1）。
- CI `.github/workflows/ci.yml` 的 `detekt` 步骤会挡构建；`lintDebug` 仍是 `continue-on-error`（过时 API 警告太多，别改成挡）。
- 改门槛后要 `./gradlew detektBaseline` 重新冻结；不要拿 baseline 消警告，能拆的函数就拆。

## 代码地图（src/com/eta/notifmgr/）

| 文件 | 职责 |
|---|---|
| `MainActivity.kt` | 「应用」页（底部导航 Tab 2）：已装应用列表（淡色卡片，含分身应用区块，`pm list packages -3 --user N`）；卡片右侧开关 = 接管开关（关 = 放行，写 `Capture.appKey` 并 `Capture.releaseHeldNow` 释放已收纳）；筛选 全部/用户/系统/已放行 + 搜索（排序固定、无排序开关：有通知置顶→组数多的在前→屏蔽+延时规则多的在前→按名称）；「有通知」用 `History.all()`（按 userId 分组），不用 `ListenerService.items()`；卡片标签用 `FlowLayout` 自动换行（通知 N / 渠道 N / 屏蔽 N / 延时 N，>0 才显示）+ 类型标签 + 状态标签；`EXTRA_FILTER="allowed"` 启动即停在已放行 |
| `PageScaffold.kt` | 一级 tab 页公共外壳：`Activity.buildPageScaffold(c, tab, contentPadH=12, contentPadBottom=84, onRefresh=null, onScroll=null) { header -> … }` → 根 FrameLayout(surface) + 顶栏容器（`statusBarPadding`，浮层）+ `ScrollView(content)`（`padTopFor(header)`）+ 底部导航浮层（`bottomInsetPadding(nav)`）+ 可选 `SwipeRefreshLayout`（`progressBelow(header)`）+ `NavHider` 接好 + `bringToFront` + `setContentView` + `m3Window`；返回 `PageScaffold(content, scroll, swipe, nav)`。**目前只接了「消息」「应用」两个一级页**（页面里的 `content/scroll/swipe` 改从它拿，别自己再 new） |
| `BottomNav.kt` | 底部小号居中胶囊导航：`Tab` 枚举（MSG / APP / SET，**2026-01-01 起只有 3 个，RUN 已移除**）+ `bottomNav(c, current) { switchTab(it) }` + `NavHider`（上滑隐藏）+ `pageHeader(c, title, actions)` 大标题顶栏 + `backToMsgTab(current)` / `registerBackToMsg(current)`（一级页返回手势回「消息」页，见下） |
| `ChannelsActivity.kt` | 应用通知类别页（开关状态、类别列表、展开类别下的活跃通知）；Intent extra `pkg` + `userId`（v2.0.0 起按用户空间走：渠道列表查 `ChanStore.all()[ChanStore.key(pkg, userId)]`，通知/隐藏/延时/放行全部带 userId；分身不跳系统设置页，改为 toast 提示）；顶部「已放行此渠道（不接管）」卡片（`Capture.channelAllowKeys(pkg, userId)`，可取消放行）；长按类别弹 `optionsDialog`：系统类别设置 / 放行此渠道 / 屏蔽此类型（`hideTypeNow`）/ 延时 1 小时·1 天·30 天·永久（`snoozeTypeNow`），已屏蔽或延时中时多「取消屏蔽」「取消延时」项，说明行写当前状态（v1.12.0 起） |
| `RunningActivity.kt` | 正在运行的应用 —— **二级页**（2026-01-01 起不再是底部导航 tab）：顶栏是 `topBar(..., onBack)`、无 navHider/底部导航；入口 = 渠道页顶栏「运行」（带 `EXTRA_PKG` 预填搜索框）+ 设置 → 常用操作 + ☰ 菜单「常用」组。内存卡、过滤、RSS/PSS 切换、懒加载卡片、详情 Dialog、强制停止/杀进程 |
| `Running.kt` | 运行中数据的**读取**（dumpsys activity lru / services / ps / smaps_rollup 的 shell 调用与组装）；纯文本解析在 `RunningParse.kt` |
| `RunningParse.kt` | 运行页的纯文本解析（`kindOf(adj)`、`load()/snap()` 的 dumpsys 行解析、`memDetail(text)`）——不碰 Context / 线程，JVM 单测 `RunningParseTest`（16 个）覆盖；跨 ROM 格式变动先看这里 |
| `SettingsActivity.kt` | 设置：状态卡 + 可折叠分组（权限与后台 / 常用操作 / 外观 / 关于 / 工作原理与限制）。「权限与后台」一组里依次是：权限方式分段、4 项权限、后台常驻开关、**接管全部通知开关 + 「接管怎么工作 ▾」折叠说明 + 接管白名单行**（v1.10.0 起接管不再单独成组；白名单行跳到应用页已放行）；`actionRow(title, sub)` 带副标题 + › |
| `AboutActivity.kt` | 关于页（原生 View：图标 `ic_about_badge` + 名称 + 版本 + 一句话，四行入口：权限说明弹窗 / 开源许可页 / 源码外链 / 技术信息展开；展开区放版本构建号、Kotlin、第三方组件、致谢、构建工具链、最低系统） |
| `LicenseActivity.kt` | 开源许可页：本应用 GPL-3.0（gnu.org 链接）、第三方组件许可（Kotlin/Shizuku API/AndroidX Core/SwipeRefreshLayout）、GPL-3.0 协议正文（`res/raw/gpl3.txt`，从 LICENSE 复制） |
| `Tags.kt` | 非主题语义色（GREEN/BLUE/PURPLE/GRAY/AMBER/INK + `fg/bg/bgOn` 派生）；页面只用 `Tags.XXX`，不写 `0xFF…` |
| `ListenerService.kt` | NotificationListenerService；维护 items（按 key 幂等）、隐藏渠道自动 cancel、`files/listener.log` 调试日志 |
| `Actions.kt` | 单条通知的操作对话框（关闭当前 / 延时 / 隐藏此类） |
| `Channels.kt` | `Chan`、`ChanStore`（dumpsys 解析 + 60s 缓存；v2.0.0 起缓存键 = `ChanStore.key(pkg, userId)` = 主用户 `pkg`、分身 `pkg\|u128`，uid/100000 得 userId，`chanName` 多一个 `userId = 0` 参数）、`AppMeta`（label/labelFor/version） |
| `Sh.kt` | 权限方式的配置与状态（`mode` / `setMode` / `trySetMode` / `status`）；不再跑命令，命令走 `priv/` |
| `priv/PrivShell.kt` | `ExecResult(code,out,err)` + `PrivShell { mode; exec(cmd, timeoutMs=8000); probe() }` |
| `priv/NormalShell.kt` | 普通模式：`exec` 直接返回 `code=-1` +「需要 Root 或 Shizuku」；`probe()` 恒 true |
| `priv/RootShell.kt` | `su -c` 子进程，`join(timeout)`+`destroy`，超时 `code=-1`；`probe()` 跑 `id -u` |
| `priv/ShizukuShell.kt` | 远程 `newProcess`；`alive()` / `granted()` 的实现在这里（`Sh` 只是转发） |
| `priv/Privilege.kt` | 工厂：`Privilege.of(ctx)` / `forMode(m)` → RootShell / ShizukuShell / NormalShell（null 归普通） |
| `Hidden.kt` | 隐藏规则（`hidden` prefs：`set` = 包名\|渠道ID；`seen` = 见过的渠道（v2.0.0 起 RuleKey 格式按空间存，旧 `pkg|ch` 算主空间）；`m:包名\|渠道ID` = `createdAt\|lastHit\|hits\|imp\|chanName`） |
| `RuleKey.kt` | 规则键通用格式（v2.0.0 起 Hidden / Snoozed / 渠道放行共用）：`of(pkg, ch, userId)` → 主用户 `pkg\|ch`、分身 `pkg\|ch\|u128`；`split(key)` → `(pkg, ch, userId)`，渠道 ID 可含 `\|`，只从最后一段判 `uN` |
| `CapState.kt` | 接管收纳状态（纯数据 + 纯函数）：`CapState(held, released)`、`CapEvent` + `CapState.reduce(ev)` 单一入口；`CapStore` 存到独立 prefs 文件 `capstate`（**不写 cfg**，LogExport 只导 cfg）。常量 `SNOOZE_TTL_MS`/`RELEASED_TTL_MS` 24h、`JUST_RELEASED_MS` 10s |
| `LogSink.kt` | 日志落盘（`LogBuffer` + `LogSink`）：内存缓冲 + 单 `log-sink` 线程批量写；`LISTENER` / `DIAG` 两个 channel；`flushNow` / `flushAll` |
| `Diag.kt` | 操作日志 `files/diag.log`（`d(x, msg)` 只入队 LogSink；只记包名 / 渠道 / 结果 / 错误，不记通知标题正文） |
| `LogExport.kt` + `LogProvider` | 日志导出：`build()` 拼文本（设备 / 自检 / 规则 / 设置 / listener.log / diag.log / logcat）、`save()` 写 `Android/data/<pkg>/files/logs/notifmgr-log-yyyyMMdd-HHmmss.txt`；`LogProvider`（authority `com.eta.notifmgr.logs`）只读打开该目录文件并用 ACTION_SEND 分享，`query` 返回 DISPLAY_NAME/SIZE |
| `Snoozed.kt` | 按通知类型延时（`snooze` prefs：`r:RuleKey` = `until\u0001createdAt\u0001hits\u0001chanName\u0001keys(\u0002 分隔)`；v2.0.0 起键带用户空间 `pkg\|ch` / `pkg\|ch\|u128`，`get/put/hit/remove/restore` 都多一个 `userId = 0` 参数） |
| `SelfCheck.kt` | 状态自检（通知使用权 / 监听器连接 / 权限方式 / 类别读取 / types 实际值 / 规则数） |
| `M3.kt` | Material 3 配色：`M3.of(ctx)` 唯一入口（动态色 / 固定预设都从这里出），`seeded(seed, dark)` 按种子生成整套色板（CIELAB 近似 tone） |
| `Theme.kt` | 主题偏好（`cfg` prefs：`theme_mode` system/light/dark 默认 system、`theme_follow_system` 默认 true、`theme_preset` 默认 purple、`theme_pure_black` 默认 false）+ `ThemePreset` 6 套内置配色（紫/蓝/绿/橙/青/粉）+ `Theme.dark(ctx)`（强制深浅优先于 uiMode）+ `Theme.key(ctx)` 主题指纹 + `Theme.summary(ctx)` |
| `ThemeActivity.kt` | 主题设置页（浅色/深色预览卡、跟随系统、启用 Monet、强调色、纯黑背景）；`applyThemeNow()` 原地重画（header 在 content 里，所以重建 content 就会换色） |
| `Ui.kt` | Ui 基础层：dp/tint/blend/lp/rounded/text/chip/tag/GlassDrawable/glassBg/applyWindowBlur（2026-01-01 收敛清单 C 从 816 行拆出来，现在 ~170 行） |
| `UiControls.kt` | Ui 组件层：FlowLayout/roundIconBtn/attachIconTip/pill/appIcon/m3Switch/Btn+button/card/TopIcon/topBar/m3Input |
| `UiDialog.kt` | Ui 弹窗层：dialogWindow/optionsDialog/confirmDialog/inputDialog/MenuEntry+menuPopup/SmallEntry+smallMenuAt/m3Window |
| `Typo.kt` | 字号 / 间距 token：`Typo.display…micro`（9 档：26/22/20/16.5/16/15/14/13/12/11）、`Space.xs…xl`（4/8/12/16/24）；页面不再写裸字号 |
| `Capture.kt` | 接管（snooze 收纳）+ 聚合常驻通知（DecoratedCustomViewStyle + RemoteViews 3 条）+ 白名单（按用户空间 `pkg` / `pkg|u128`，渠道级 `pkg|ch`）+ `releaseHeldNow`（放行时立刻释放已收纳，可按 channel 过滤）+ `channelAllowKeys` + 捕获计数 `capture_count` |
| `History.kt` | 历史通知 `files/history.json`（HistGroup 带 `userId` / `ongoing` / `fkey` / `relTs`）；`sweep()` >48h 移回收站 + 回收站到期清除；`moveAllToTrash` / `moveChannelToTrash` |
| `HistoryFile.kt` | `history.json` 文件层（纯文件操作）：`writeAtomic`（tmp + ATOMIC_MOVE，失败退回 renameTo）、`readText`、`backupCorrupt`；JVM 单测 `HistoryFileTest`（10 个） |
| `AppMenu.kt` | 全应用唯一的菜单目录（5 组：通知 / 接管 / 连接 / 常用 / 其它；按页面把相关组置顶）+ 动作实现 `askClearAll` / `askClearRecorded` / `releaseHeldAll` / `clearShadeAndReset` / `clearAllNow` / `reloadChannels` / `requestIgnoreBatteryOpt` / `postTest` / `showHelp` |
| `PageState.kt` | 一级页「小状态」缓存（进程内）：滚动位置 + 搜索词，切 tab 回来恢复（`saveScroll/scrollOf`、`saveQuery/queryOf`） |
| `NotiSheetActivity.kt` | 点聚合通知弹出的底部「最近通知」卡片面板（12 条毛玻璃卡、左滑删除、右上角清除全部、点卡跳应用、长按进消息页）；内含 `NotiActionReceiver`（通知「清除全部」动作按钮） |
| `res/layout/noti_agg_small.xml` `noti_agg_big.xml` | 聚合通知的自定义视图（每行 26dp 应用图标 + 应用名 + 标题/摘要，最多 3 条） |
| `TrashActivity.kt` | 回收站（☰ → 回收站）：顶部胶囊分栏「已删除 N / 已屏蔽 N / 已延时 N」。已删除 = History.trash（保留 3/7/30 天 chips、恢复、彻底、顶栏图标清空回收站）；已屏蔽 = `Hidden.all` 规则行（点开恢复）；已延时 = `Snoozed.all` 规则行（点开取消延时、拉回通知）；规则分栏底部「导出规则 / 导入规则 / 清空全部规则」（SAF，REQ_EXPORT=3101 / REQ_IMPORT=3102）。`TrashActivity.start(ctx, tab)` 直达指定分栏（tab 0/1/2，Intent extra `tab`） |

## 数据与坑（实测）

### 通知监听器掉线（过夜后显示「监听器未连接」）
- 现象：夜里进程被系统清理（本机 Honor 日志 `CollectDataProc: getLastKilledReason ... iAwayF[PowerGenie sleep clean]`），
  绑定也一起没了（`dumpsys activity services com.eta.notifmgr` 为空），早上打开应用看到未连接、期间通知也没记录。
- ⚠ `NotificationListenerService.requestRebind()` **没用**：它走 `requestBindListener` →
  `ManagedServices.setComponentState(enabled=true)`，而该方法开头 `previous = !mSnoozing.contains(...); if (previous == enabled) return`，
  监听器本来就没被 snooze → 直接 return。
- 有效做法：用 shell 语义重新 enable —— `cmd notification allow_listener com.eta.notifmgr/com.eta.notifmgr.ListenerService`
  （已授权状态下再调一次也会重新 bind，实测 1 秒内回到 Live list；`disallow`+`allow` 也行但没必要）。
  需要 uid 0 或 shell(2000)：Root / Shizuku 模式才可；普通模式只能提示去系统「通知使用权」开关一次。
- 实现：`MainActivity.tryRebind()`（节流 8s，后台线程 `Privilege.of(this).exec(...)`），调用点：onResume（未连接时）、每秒 tick 的 refresh、状态行点击、⋮ →「重新绑定通知监听器」；
  `ListenerService.onListenerDisconnected()` 里也兜底一次（15s 节流，进程还活着的情况）。
- 状态行文案：未连接时「监听器未连接 · 点这里重连（长按打开系统设置）」/ 正在重连「正在重新连接…」。
- 另外：⋮ 菜单新增「使用说明 / 常见问题…」（原生 Dialog 展示，解释被杀原因 & 系统侧保活设置）和「电池优化白名单…」
  （`Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`，manifest 已加 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 权限）。
- 想减少被杀只能靠系统侧：Honor「设置 → 应用 → 应用启动管理」关掉自动管理、开允许自启动/关联启动/后台活动；最近任务锁定；电池设为不限制。app 没有前台服务，不保活。

### 接管：普通通知必须 cancel，不能 snooze（v1.11.x 实测踩坑）

- 现象：v1.10 的「清除全部」之后，消息页只剩 Eta 的东西，微信分身发消息、抖音/红果推送全都收不到；
  `listener.log` 里根本没有这些包的 HANDLE。
- 原因：接管原来统一用 `snoozeNotification(key, 24h)` 收纳。**同一个 key（通知槽位）被 snooze 后，
  系统会把该槽位后续的新通知继续延后**，不会通知监听器 —— 实测分身微信槽位 `128|com.tencent.mm|1823724676`
  被 snooze 到第二天，这期间分身微信新消息全静默。清除全部把几十个槽位一次性 snooze 24h，于是所有应用「收不到」。
- 修复（v1.11.0+）：`ListenerService.handle()` / `sweepCapture()` 里——
  普通通知 `cancelNotification(key)`（撤销，不压槽位）；**只有** `FLAG_ONGOING_EVENT` 的常驻/前台服务通知
  才继续 snooze + `Capture.hold(key)`（cancel 会被系统拒绝，只能收纳，可放回）。
  撤销后的普通通知不可原样放回（历史记录仍在）；`Capture.untrack(key)` 清掉 held/released 状态。
- 一次性迁移 `Capture.migrateSnoozeCaptures()`（在 `onListenerConnected` 里，flag `migrate_unsnooze_v4`）：
  把 `History.heldSnoozedAnywhere(c)`（含已进回收站但系统里仍 snooze 着的）里非 ongoing 的全部
  `releaseHeld` 放回，解除槽位压制（实测放出 12 条）；延时规则（Snoozed）里的 key 不动。
- 聚合通知标题：`capture_count` 被清零时用 `History.all` 的条数兜底，避免「暂无新通知」却列着 App。
- 「释放已收纳通知」（`releaseHeldAll`）改成 `includeOngoing = true`，现在只对常驻通知有意义。

### 通知
- 重要度来自 `RankingMap`（`onNotificationPosted(sbn, rankingMap)` / `currentRanking`），不需要 root。
- 类别全集 + 「允许通知」总开关：`dumpsys notification --noredact`（root / Shizuku）。
  解析在 `ChanStore.all()`：`AppSettings: pkg (uid)` 块里 `importance=NONE`⇒总开关关；只取 uid < 100000（主用户）；缩进 ≤ 6 的行视为块结束；`mId=''` `mName=` `mImportance=` `mDeleted=`。
- **Honor / Android 15+ 的监听器类型过滤**：`/data/system/notification_policy.xml`（ABX 二进制，设备上用 `abx2xml` / `xml2abx` 转）里 `<request_listeners><listener …><allowed types="N" /></listener>`。
  `types` 位：对话 1 / 提醒 2 / 静默 4 / 常驻 8。我们靠 service 上的
  `android.service.notification.default_filter_types = CONVERSATIONS|ALERTING|SILENT|ONGOING`
  + **全新安装** 才拿到 15；已存在的记录只会在卸载（`removingPackage`）时清掉。`cmd notification allow/disallow_listener` 不动它。本机 Honor 的系统「通知使用权」页没有类型过滤 UI。
- 常驻通知（`FLAG_ONGOING_EVENT`，如代理软件的常驻通知）能被列出但 `cancelNotification` 会被系统直接拒绝。
- `cmd notification post` 发的测试通知不会进监听器；测试就用 App 自己 `postTest()`。

### 操作结果回读 / 隐藏规则（v1.0.3）
- 本应用**从不改任何渠道设置**（开关 / 重要度 / 锁屏 / 铃声），也没有任何「恢复渠道原始值」「备份 policy 数据库」的逻辑；
  别按「能改渠道」的假设加功能。所有操作只有三种来源：通知监听撤销、本机隐藏规则、跳系统设置页。
- `ListenerService.cancelVerified(key) { ok, stillThere -> }`：`cancelNotification` 没回执，等 350ms 查 `activeNotifications` 看 key 还在不在。
  **常驻 / 前台服务通知（`FLAG_ONGOING_EVENT`，Item.ongoing）系统会直接拒绝撤销**——实测 Eta 的 `eta_mcp_server_foreground`、android 的 `lsposed_status` 都拒绝。
  被拒时弹两个出路：打开系统类别设置 / `am force-stop` 该应用。延时（`snoozeNotification`）没有回读手段，文案只能说「已请求延时」。
- 通知操作对话框文案要短：`关闭当前通知` / `延时通知…` / `隐藏此类通知`（或 `取消隐藏此类`）；执行方式不再塞进选项里，改由 `optionsDialog(..., desc)` 在标题下用小灰字说明。
- 系统包（`android` / `com.android.systemui` / `com.android.settings`）和风险渠道关键词（USB、ACCESSIBILITY、DEVICE_ADMIN、safety_center、
  FOREGROUND_SERVICE、HEAVY_WEIGHT_APP、AlertWindowNotification、VPN、SECURITY、ACCOUNT；见 `Actions.kt` 的 `RISKY_CH`）隐藏前先 `confirmDialog`。
- 隐藏规则附加信息存在 `hidden` prefs 的 `m:pkg|ch`，值 `createdAt|lastHit|hits|imp|chanName`（chanName 放最后，可含 `|`，`split('|', limit=5)`）。
  `Hidden.hit()` 在 `ListenerService.handle()` 规则命中时调用；`Hidden.remove/removeAll` 会连带删掉 `m:` 键。`removeAll` 还要清掉所有 `m:` 前缀键。
- 「已隐藏的通知」（SettingsActivity）行内：应用名 + `启用中` tag + 渠道名（ID）+ 包名 + 创建/最近命中/命中次数；点开 `confirmDialog` 详情并「恢复规则」；
  底部「恢复全部隐藏规则」要两次确认。恢复后调 `runSelfCheck()` 让自检里的规则条数跟着刷新。
- 「状态自检」（`SelfCheck.run`，SettingsActivity 顶栏 ⟳ 或进页面时后台线程跑）：types 用
  `abx2xml /data/system/notification_policy.xml /dev/stdout 2>/dev/null | grep -A2 'listener component="<pkg>/<cls>"' | grep -o 'types="[0-9]*"' | head -1`（实测 ~0.28s，Root/Shizuku 才有）。
  位含义 对话1/提醒2/静默4/常驻8；`types="15"` 才是全类型。
- 发测试通知（⋮ →「发一条测试通知」）需要 `POST_NOTIFICATIONS` 运行时权限（targetSdk 36），没授权会走 `requestPermissions(…,1002)`；
  之前一直没生效就是因为没申请权限。日志里没有 GrantPermissionsActivity 时先看权限是不是 DENY 且已被「不再询问」。
- `cancelKey` 仍保留（简单路径）；`cancelVerified` 成功且通知不在了会 `removeByKey`。
- 延时是**按通知类型（渠道）**的（v1.0.6 起）：`Actions.snoozeDialog` 会延时当前同包同渠道的所有通知并把规则写入 `Snoozed`；
  `ListenerService.handle()` 收到同类型新通知时按剩余时间 `snoozeNotification` 并 `Snoozed.hit()`；到期自动失效。没有渠道 ID 的通知退化为单条 `snoozeKey`。
  取消：`Snoozed.remove` + 对规则里记下的 key 调 `ListenerService.unsnoozeKey(k)`（=`snoozeNotification(k, 1L)`，1ms 后到期回来；监听器没有 unsnooze API，也不需要 root）；
  设置页「已延时的通知类型」列表是唯一入口（延时中通知不会出现在列表里，所以点不到通知）。渠道卡上有「已延时」tag。
- 延时选项：15 分钟 / 1 小时 / 4 小时 / 明天 9 点 / 1 天 / 7 天 / 30 天 / 永久（10 年，`PERMANENT_MS=315360000000`）。系统（Android 16 / Honor）对 `snoozeNotification` 时长没有上限（实测 10 年也被接受：until 2036-12-26）：
  实机用 `cmd notification snooze --for 599940000 <key>` 验证 accepted，dumpsys `Pending snoozed` until 正好是 7 天后（同日 07:54）；`cmd notification unsnooze <key>` 可撤。
  ⚠ `cmd notification snooze` 对同一包的多条通知会一起 snooze，实验完记得把所有 key unsnooze 恢复。

### 日志与导出（v1.0.7）
- 日志导出入口：设置页「其它」→「导出日志（排查问题用）」。后台线程 `LogExport.build` + `save`（会跑 SelfCheck 与 2 条 logcat shell，约 2~4 秒），完成后弹对话框：文件路径、大小、分享 / 复制路径。
- 文件在 `getExternalFilesDir(null)/logs`（即 `/storage/emulated/0/Android/data/com.eta.notifmgr/files/logs/`）；`LogProvider`（`com.eta.notifmgr.logs`，exported=false + grantUriPermissions）负责只读分享。
- 隐私：导出不带通知标题/正文；`ListenerService.briefKey()` 把 key 的 tag 段换成 `…`（key 形如 `user|pkg|id|tag|uid`，tag 里可能带内容；注意 Honor 聚合通知的 key tag 里也含 `|`，所以 uid 取 `split('|').last()` 而不是 `[4]`）。
- `diag.log` 记：listener connected/disconnected、rebind 请求与结果（含 err）、权限方式切换（mode -> x err=）、隐藏规则增删（hidden +/−）、延时规则增删与取消（snooze ± / act snooze-type）、关闭结果（act close … ok/stillThere）、POST_NOTIFICATIONS 授权结果、测试通知、导出本身。250 行截尾进导出文本，单文件 300KB 自动清空。
- logcat 段：`logcat -d -t 4000 -s NotifMgr:V | tail -n 200` + `logcat -d -t 4000 -s NotificationService:V NotificationListeners:V ManagedServices:V | grep -i notifmgr | tail -n 120`；`clean()` 丢掉含 `beginning of` 的二进制块和 >400 字符的行。实测 Honor 上 `logcat -s NotifMgr:V` 恒为空（系统不保留该 tag），所以靠 diag.log + listener.log；系统 NotificationListeners/NotificationService 里 notifmgr 行正常。
- 普通模式（无 root/shizuku）读 logcat 用 Runtime.exec 自己进程的，可能为空（提示「读不到 logcat：普通模式受限」）。

### 健壮性（v2.1.0 后加固，未发新版）
- `History.save()` 改成「写 `history.json.tmp` → NIO ATOMIC_MOVE 替换」原子写；失败返回 false，`flush()` 标脏 + 3s 后重试（不再静默吞异常）。`load()` 解析失败时先把原文件复制成 `history.json.bad` 再继续，避免下次写盘把半截 JSON 覆盖成空历史。
- 日志落盘统一走 `LogSink.kt`（`object LogSink` + 纯内存可测的 `LogBuffer(cap)`）：两个 channel `LISTENER`（listener.log，400KB 上限，epoch 秒级时间戳前缀）和 `DIAG`（diag.log，300KB，`MM-dd HH:mm:ss`）。调用方（`ListenerService.dbg()` / `Diag.d()`）只 `LogSink.put(ctx, ch, msg)` 入队——不碰文件系统、不阻塞；`log-sink` 单 HandlerThread 每 1s 批量 `appendText`，单文件超上限先 `writeText("")` 再写；队列满丢最旧（500 行）。`SimpleDateFormat` 用 ThreadLocal（put 里格式化时间戳），不在多线程共用。
  落盘不依赖 `onDestroy()`（进程被杀不会调）：靠周期写；`LogExport.build()` 读日志前先 `LogSink.flushAll(c)`（`flushNow` 用 `CountDownLatch` 等写线程最多 1.5s）。`ListenerService.onDestroy()` 只做尽力而为的 flush。
- 单测 `test/com/eta/notifmgr/LogBufferTest.kt`（5 个）：顺序 / 清空 / 超 cap 丢最旧 / cap<1 归一到 1 / 4 线程并发写 2000 行不丢。
- **接管状态（CapState）**：`Capture` 原来的 `heldKeys`/`releasedKeys`（进程内 synchronizedSet）和 `justReleased` 收敛成 `CapState(held, released)`——`wasJustReleased` 直接由 `released[key]` 的时间戳推（10s 窗口），不再单独存。
  - 所有改动走 `Capture.dispatch(CapEvent)`：`synchronized(stateLock)` 内 `ensureLoadedLocked()` → `state.reduce(ev)` → 赋值 → 锁外 `CapStore.save`（`apply()` 异步）。读操作 `isHeld/isReleased/wasJustReleased` 先 `ensureLoadedLocked()` 再读 `@Volatile state`。
  - 首次用到时从 `capstate` prefs 读回来并 `Prune`（held 超 24h = snooze 已到期；released 超 24h 失效，之后同 key 可以重新接管——旧的 releasedKeys 是进程内永不过期，这是行为变化）。
  - `Capture.reconcile(c)`（`onListenerConnected` 里 `migrateSnoozeCaptures` 之后调）以 `History.heldSnoozedAnywhere(c)` 的 fkey 集合对账：held 只留还在里面的（且没过期），released 去掉仍在 held 里的、按 TTL 留。幂等。**状态只是加速器，History + 系统才是真相**。
  - `Capture.bind(c)` 在 `enabled()/isAllowed()/releaseHeldNow()/reconcile()/setEnabled()` 里把 applicationContext 记进 `appCtx`（供没有 Context 参数的 `hold()/markReleased()/untrack()` 落盘用）；`ListenerService.releaseHeld` 里显式 `Capture.attach(s)`。`appCtx == null` 时不读盘也不写盘（空状态内存跑）。
  - ⚠ **别用控制字符（\u0001 等）当 prefs StringSet 的分隔符**：SharedPreferences 的 XML 解析不了会整份状态变空。CapStore 每条用 JSON 对象 `{"k":key,"t":ts}`（JSON 自己转义），单测 `codec_entry_is_json_object_so_control_chars_survive` 守着。
  - 排查：`diag.log` 有 `capture reconcile held=N released=N pending=N` 一行（只有数字，不含 key）；`capstate.xml` 在 `/data/user/0/com.eta.notifmgr/shared_prefs/capstate.xml`。
  - 单测 `test/com/eta/notifmgr/CapStateTest.kt`（20 个）：各事件转移、wasJustReleased 10s 窗口、Prune 边界、Reconcile（丢未知 / 保留仍然 held / 幂等 / 过期 / 空 pending）、JSON 编解码（含特殊字符、坏数据跳过、模拟重启）。
- `cancelVerified()` 的 350ms 回读从 `Thread{Thread.sleep}` 改成主线程 `verifyHandler.postDelayed`；回调现在在**主线程**（调用方 `runOnUiThread` 保留也无害）。
- 单测共 **99 个**（全部纯 JVM）：CapState 20、HistoryCodec 20、RunningParse 16、HistoryFile 10、RuleKey 9、LogBuffer 5、Contrast 4、Update 4、SelfCheck 4、PrivShell 4、RuleBackup 3。
  ListenerService / Capture 仍没有自动化测试，改动这两处要真机验证（看 `listener.log` 是否照常落盘、`history.json` 是否完好）。
- 文档版本号：去 Compose 插件后 Kotlin 回到 AGP 内建 **2.2.10**，README badge 与 `docs/development.md` 已同步；别再写 2.5.0。
- README 截图已换成真机截图（`docs/screenshots/01-messages.jpg` … `06-menu.jpg`，由设备系统截图拷贝而来）；旧的 Pillow 示意图脚本已删。
- Issue 模板在 `.github/ISSUE_TEMPLATE/`（bug_report.yml / compatibility_report.yml / config.yml）；`docs/compatibility.md` 有「已验证的设备」表，收到兼容性反馈就补一行。

### 正在运行
- 进程：`dumpsys activity lru`（~9 ms，`#154: prcp IMPB -------T 8970:proc/u0a429 act:…`，正则 `^\s*#\s*(\d+):\s+(\S+)\s+(\S+)\s+(\S+)\s+(\d+):(.+)/([^/\s]+)`），只取主用户（uid `u0a*`/`u0i*`/纯数字），过滤 user 128。
- 服务：`dumpsys activity services` 在设备端用 `/system/bin/awk` 精简成 `组件|包|pid:进程/uid|isForeground|startForegroundCount`（原始 700KB，别整段传回）。
- 内存：
  - RSS：`ps -A -o pid,rss`（RSS 字段可能是 `513m` 或 KB 数字）
  - PSS：`/system/bin/grep -H '^Pss:' /proc/[0-9]*/smaps_rollup 2>/dev/null`（toybox grep 多文件 ~440 ms，340 行）
  - ⚠ `dumpsys meminfo` 在 Honor 上要 6~10 秒；`procrank` 全量 26 秒；awk 多文件读 smaps 会因进程消失报错中断 —— 都别用于轮询。
- **内存占用大**：`pm.getApplicationLabel/getApplicationIcon` 会把各应用的 APK 资源 mmap 进来（每个 5~14 MB）。所以：`Running.load()` 不预取名字（`A.name` 初始为 pkg），界面 `RunningActivity.displayName()` 按需解析并缓存；列表 `CHUNK=12` 卡片/批懒加载 + 末尾「上滑加载更多」footer + 每批后 `Runtime.gc()`；搜索兜底中文名时每 8 个 gc 一次。别改回「一次解析所有名字」。
- 刷新策略：进入页面（onResume）自动读一次，之后只手动点 ⟳。没有定时器。
- 过滤 chips（全部 / 用户 / 系统 / 服务 / 缓存，前三个带 ` (N)` 数量，`filterCount(i)`）单独占一整行（`HorizontalScrollView`）；`RSS|PSS` 分段开关挪到搜索框右侧（同一行），选择存 `cfg` 的 `mem_pss`。chip 字号 12.5sp / padding 9dp，别再放大否则会被裁。

### 权限方式
- `Sh.mode(c)` 取 `cfg` 的 `mode`：`normal` / `shizuku` / `root`；命令走 `Privilege.of(c).exec(cmd, timeoutMs)`（返回 `ExecResult`，`ok` / `out` / `err`）；`Sh.trySetMode` 会先试（`id -u` 或 Shizuku 权限）再写入，失败返回原因。
- Shizuku：`IShizukuService.Stub.asInterface(ShizukuBinderWrapper(Shizuku.getBinder())).newProcess(arrayOf("sh","-c",cmd),null,null)`，权限用 `Shizuku.checkSelfPermission()/requestPermission(1001)`；manifest 里有 `moe.shizuku.manager.permission.API_V23`、`V3_SUPPORT` meta-data、`rikka.shizuku.ShizukuProvider`（authorities `com.eta.notifmgr.shizuku`）。
- 普通模式：`NormalShell.exec` 返回 `code=-1` +「需要 Root 或 Shizuku」的 `err`（`ChanStore` 拿不到数据、`Running.load` 直接给出提示）。

### UI 约定
- 顶栏 `Root ▾` / `▶ 运行` 是两个 `pill()` 淡色描边胶囊（tint(primary, 0.08) 底 + 0.26 描边），不要改回实心 primaryContainer。
  点权限胶囊不弹大对话框，而是 `Ui.smallMenuAt(x, y, c, header, entries)` 贴着手指位置的小菜单（`MainActivity` 用 `tvMode.setOnTouchListener` 记 `modeTapX/Y`，`SmallEntry(label, checked, onClick)`，宽 180dp / 圆角 20）。首次启动仍用 `optionsDialog`（只列 普通 / Shizuku / Root 三行，说明放 desc）。
- 液态玻璃（v1.1.6 起，v1.1.7 换 `GlassDrawable`）：`Ui.glassBg(c, radius)` 返回 **`GlassDrawable`**（自定义 Drawable）：
  底色上下渐变半透明（上亮下暗）+ **对角高光**（左上、右下亮，中间透明的 LinearGradient 描边，宽软层 30% + 窄硬层两层叠出柔和弧面反光，
  灵感来自 liKeYun-Liquid-Glass-UI 的「对角双向内阴影高光」）；
  用在底部导航条、选中项高亮块（`surfaceContainerLowest` 78% + 白描边）、☰ 菜单/小菜单/四种对话框的底。
  `Ui.applyWindowBlur(window, radiusDp)` = 给 Dialog 窗口设 `WindowManager.LayoutParams.blurBehindRadius`（**API 31+ 且
  `windowManager.isCrossWindowBlurEnabled` 才生效**；是 LayoutParams 的字段，不是 Window 的方法！），已接在
  dialogWindow / menuPopup / smallMenuAt / Main 的帮助弹窗 / Running 的详情弹窗上。
  ⚠ View 只能做到「半透明+高光」的假玻璃（同窗口内没法模糊背后内容），真模糊只有弹窗窗口级有；折射 shader 没做（要 API 33 AGSL + 背景快照管线，性价比低）。
  玻璃三色已收口成 M3 的 `glassTop/glassBottom/glassRim` token（纯位运算 `tint/blend`，可被单测调用），`glassBg(c, r)` 只读不猜。
- 底部导航（参考 KernelSU 的**整条式**）：`bottomNav(c, current) { switchTab(it) }` 加在三个一级页面 root 的最后（ScrollView 之后）。
  外层 wrap padding 12/4/12/8；条 `MATCH_PARENT` 宽，`rounded(c.surfaceContainerHigh, 30, tint(outlineVariant,.45), 1)` + `elevation 6dp` + 内 padding 6dp；
  每项 `weight=1` 三等分，竖排 图标 22dp + 11sp 文字；**选中项 = `rounded(c.surfaceContainerLowest, 24)` 圆角高亮块**（浅色下是白块、深色下是深块），图标/文字 primary；
  未选中 onSurfaceVariant。（v1.1.1 起改成整条；之前的「小号居中胶囊」被用户嫌丑已废弃）
  **坑**：竖排 LinearLayout 里 `addView(view)` 默认宽 = MATCH_PARENT，会把胶囊撑满屏、把文字压成单字；
  胶囊、每项的 item、文字都要显式 `LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)`。
- **页面骨架（v1.1.3 起）：root 是 FrameLayout**，`header`（顶栏）叠在最上面（`Gravity.TOP`，自带 `c.surface` 背景 + `statusBarPadding()`），
  `body`（FrameLayout MATCH：内容 ScrollView/SwipeRefresh + nav 在 `Gravity.BOTTOM`）铺满，`body.bottomInsetPadding()` 留手势条。
  内容区用 `padTopFor(header)` 加顶部 padding（= 顶栏实测高度，顶栏变高会自动跟），底部 padding 固定 84dp（给导航栏让位）。
  `statusBarPadding()` / `bottomInsetPadding()` 都会**冻结 max inset**，沉浸时 inset 变 0 也不跳。
  ⚠ **v1.2.2 修**：`bottomInsetPadding(nav)` 只能冻结 `WindowInsetsCompat.Type.navigationBars()` 的高度，**不能**用旧的
  `systemWindowInsetBottom`（它把输入法高度也算进去）——冻起来后键盘一收起 padding 不回落，导航栏停在屏幕中间、下面一大块空白。
  现在：`maxNav` 冻结 + `ime` 用当前值，`paddingBottom = base + max(maxNav, ime)`；键盘显示时把传进来的 `nav` 设 GONE（浮在键盘上很怪），收起恢复。三个一级页都传了 `body.bottomInsetPadding(nav)`。
  三个一级页都按这个骨架写（Main 的 header = 标题行 + 状态行；Running / Settings 的 header 就是 `pageHeader()`）。
  **坑（v1.1.5 修复）**：FrameLayout 里**后加的子 View 在上层**，`body` 在 header 之后 add 会把顶栏盖住 → ☰ / ⟳ 点不到（看得见但没反应）。
  body 加完后必须 `header.bringToFront()`。
- 上滑隐藏（v1.1.3 起顶栏也一起藏）：`NavHider(nav, header, this)`，`NavHider(nav, this)`（`BottomNav.kt`）+ 各页 ScrollView 的 `setOnScrollChangeListener { _,_,y,_,old -> hider.onScroll(y, old) }`。
  y>6dp 且 dy>8dp 隐藏：nav translationY=高度+10dp + alpha 0；**header translationY=-header.height + alpha 0**；
  **`WindowInsetsControllerCompat.hide(statusBars)`**（BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE）；三者 180ms。
  dy<-8dp 或回到顶部则全部恢复 + `show(statusBars)`。RunningActivity 的滚动监听里原来就有 appendNext()，两个调用要一起保留。

- **设备内存详情（v1.1.3）**：`Running.MemDetail` + `Running.loadMemDetail(c)` 解析 `dumpsys meminfo` 末尾几行
  （Total RAM / Free RAM〔cached pss + cached kernel + free〕/ GPU〔dmabuf + private〕/ Used RAM〔used pss + kernel〕/ Lost RAM /
  ZRAM〔physical, in swap, total swap〕/ Tuning〔oom, restore limit〕）。⚠ Honor 上 `dumpsys meminfo` 要 **5.6 秒**，所以
  **v1.1.4 起改为「进页面后台预读 + 点开即用」**：`RunningActivity.onResume` → `prefetchMemDetail()`（后台线程跑 `loadMemDetail`，不发通知、不阻塞界面），
  用户点内存卡时数据已经在缓存里，瞬间展开；缓存跨 Activity 实例（`companion object { cDetail / cAt }`，切 tab 会 finish 重建，仍能命中），
  `MEM_DETAIL_TTL = 60s`；过期后点开先显示旧数据再后台刷新（`rebuildMemDetail` 里加载中且有缓存时仍画旧值，底部提示「刷新中…」）；
  手动刷新（⟳ / 下拉）会把 `memDetailAt` / `cAt` 置 0 并触发重读。`memDetailLoading` 防重入；普通模式不预读。
  首次进页面 ~5.6 秒内就点开的话仍会看到「读取中…」，之后都是热的。
  UI：点内存卡（`card(..., onClick = { toggleMemDetail() })`）展开 `memDetailBox`，标题右侧 ▾/▴。
  分组：设备内存（已用/可用）→ 已用内存分解（已用 PSS/内核）→ 可用内存分解（缓存 PSS/缓存内核/实际可用）→ 其他（GPU/丢失内存）
  → ZRAM（物理/交换已用）→ 内存阈值（OOM/恢复限制）。`detailBar()` 按数值切多段；`fractionBar()` 单值占总量比；
  `legendRow()` 圆点+标签+数值（圆点带 1dp 淡描边，不然浅色看不见）。数值都按 1024 换算（`fmtKb`）。
- 下拉刷新：`androidx.swiperefreshlayout:swiperefreshlayout:1.2.0`（新增依赖）。**只加在 MainActivity 和 RunningActivity**（Settings 不加）。
  Main 的 `swRefresh` 回调里 Thread 跑 `ChanStore.all(this, true)` 再 `runOnUiThread { forceRefresh(); isRefreshing=false }`；
  Running 的回调是 `loadNow(true)`，完成/失败分支都要 `swRefresh?.isRefreshing = false`。
- 设置页「权限方式」是三格分段选择器（`sectionMode`：`surfaceContainerLow` 圆角 14 条 + 4dp 内边距，3 个等宽 cell 垂直 padding 8dp，取 13.5sp；
  选中 `tint(primary,.12)` 圆角 11 + primary 字，去掉下划线——v1.1.1 用户嫌原来的分段框太大太突兀，缩小了），
  下面一行是所选模式的 `desc` + `Sh.status()`。不再是三行单选。
- 设置页（v1.2.0 起，摘要优先）：**当前状态卡 → 权限方式 → 规则 → 常用操作 → 系统设置 → 外观 → 关于 → 工作原理与限制**。
  状态卡 `sectionStatus()`：状态点 + `Report.title` + `tag(正常/部分可用/需处理)`；摘要行（模式 · 连接、应用/类别数、接收类型、隐藏·延时数）；
  「查看自检详情」`selfCheckOpen` 展开 `Report.items`（✓/! + 名称·detail + hint，通知使用权失败可点去系统页）。
  默认折叠集合 `collapsed = mutableSetOf("rules", "howto")`（`group()` 标题行带 ▸/▾）。
  ~~规则组~~ v1.9.0 起设置里不再有规则分组：规则统一收在 TrashActivity 的「已屏蔽 / 已延时」分栏（导出/导入/清空全部规则也在那里，见代码地图 TrashActivity 行）；RulesActivity 已删除。状态卡的「已屏蔽 / 已延时」两个格子可点，直达回收站对应分栏。
  权限方式下加「查看权限说明」`permHelpOpen`（长说明收起）。`SelfCheck.run` 现在返回 `Report`，不是 List。
- 设置 / 关于的标题一律 3–5 个字（**用户规则**）：组标题「权限方式 / 状态自检 / 已延时（N）/ 已隐藏（N）/ 外观 / 其它」，
  行标题「通知使用权 / 重读类别 / 导出日志 / 关于」，关于页「版本 / 简介 / 制作 / 依赖 / 权限 / 许可 / 源码」。别再写「打开系统通知使用权设置」这种 6–8 字的长标题。
  `switchTab`：`startActivity(FLAG_ACTIVITY_NO_ANIMATION)` + `overridePendingTransition(0,0)` + `finish()` —— 一级页面**不叠返回栈**，任一 tab 按返回直接回桌面。
  三个一级页面用同款 `pageHeader(c, title, actions)`（26sp 标题 + ⟳），**不再有返回箭头**；运行中 / 设置已从 ☰ 菜单和「▶ 运行」胶囊里移除（避免重复入口）。
- 首页右上角菜单按钮是圆形淡底的 `roundIconBtn(c, R.drawable.ic_menu_hamburger) {}`（38dp，`surfaceContainerHigh` 圆底 + onSurfaceVariant 图标，替代原来的 `⋮` 字符）。
  **v1.1.1 起顶栏只剩 标题 + ☰**：`Root ▾` 权限胶囊和 `⟳` 都删了（权限方式改在 设置 → 权限方式；刷新走下拉刷新 / ☰「重读类别」）。`tvMode` / `showModePicker` / `pickMode` / `iconBtn` / `modeShort` 已删。
  `menuPopup` 的宽度按最长一项的文字量测出来（dp(8+8+16+16+22+14) + 最长文字宽 + 有勾选时 30dp），不再固定 66% 屏宽。
  点开的菜单是右上角悬浮卡片：`UiDialog.kt` 的 `menuPopup(anchor, c, entries)`（Dialog + Gravity.TOP or END，宽 min(280dp, 66% 屏)，圆角 24，每项 `MenuEntry(icon, label, checked?, onClick)`，图标是 `res/drawable/ic_menu_*.xml` 矢量）。新增菜单项 = 加一个 ic_menu 图标 + 一条 MenuEntry。
  菜单文案要短（通知使用权 / 测试通知 / 按包名查看 / 重读类别 / 重绑监听器 / 电池优化 / 清空列表 / 使用说明 / 关于），别写长句。
- M3 配色全部来自 `M3.of(ctx)`：`Theme.followSystem(ctx)`（默认 true）+ Android 12+ → 系统动态色
  （**只换 accent 三个角色** primary/secondary/tertiary 及 container；surface/neutral/error 用固定紫 baseline，
  见 `dynamic()` 里 `base.copy(...)`，2026-01-01 收敛清单 A 改的）；否则 `Theme.preset(ctx)` 的固定配色
  （`purple` = 官方 baseline 原值，其余用 `seeded(seed,dark)` 生成，缺的 tone 用 CIELAB 的 L* 插值）。
- 色彩 token 三层：① `M3` 里的 M3 角色 + 应用语义 token（`glassTop/glassBottom/glassRim` 三个计算属性，
  从 `surfaceContainerHigh` 派生，纯黑 copy 会跟着变；`glassBg(c, r)` 只读这三个）；
  ② `Tags`（`Tags.kt`）非主题语义色 GREEN/BLUE/PURPLE/GRAY/AMBER/INK + `fg/bg/bgOn` 派生；
  页面里只写 `Tags.XXX`，不再散写 `0xFF…`；③ 单测 `test/com/eta/notifmgr/ContrastTest.kt`
  （WCAG 相对亮度，全为纯 JVM）：6 预设 × 浅/深文字类角色 ≥4.5:1、5 个 tag 语义色 fg 对合成淡底 ≥4.5:1、
  玻璃三色半透明/渐变两极不同、纯黑 copy 生效。**改色板或 tag 派生系数要过这组断言，别调阈值**。
  `tint()/blend()`（Ui.kt）已改成纯位运算（不碰 `android.graphics.Color`），单测才能直接调用。
- 字号一律走 `Typo`（`Typo.title` / `Typo.body` / …），别再写 `13.5f` 这种裸 sp：
  2026-01-01 收敛清单 D 把 17 个散落字号归到 10 个 token（相邻两档合并，单处最多 ±0.5sp）。
  间距 token 是 `Space.xs/sm/md/lg/xl` = 4/8/12/16/24，目前只定义 + 新代码用，历史 `dp(6)/dp(10)/dp(14)…` 没批量改。
- 文件格式版本（收敛清单 E）：`history.json` 现在是 `{"v":1,"data":[ … ]}`（`HistoryCodec.SCHEMA`，
  顶层直接是数组的旧文件读出来后 `repaired=true`，History 会顺手写回新格式）；
  `capstate` prefs 里也写了 `schema=1`（`CapStore.SCHEMA`）。以后改结构就 +1，在 `HistoryCodec.readArray`
  / `CapStore.load` 里按版本逐级升，**别再往 prefs 里塞 `migrate_xxx` 一次性布尔**。
- 文字一律实色：不再用 `alpha = 0.7x` 调层级（SettingsActivity 分组副标题原先的 `alpha = 0.78f` 已删）。
- `M3.ofPreset(preset, dark)`（internal）是单测入口，不吃系统动态色、不吃纯黑。
  **改了配色要让各页换色**：`Theme.key(ctx)` 是「来源|深浅|纯黑」指纹，各 Activity 在 onCreate 存 `themeKey0`，onResume 比较不同就 `recreate()`
  （About 也是普通 Activity，全部走 Activity.recreate；SettingsActivity 的 `applyThemeNow()` 也是 `recreate()`——因为它的顶栏 header 不在 content 里，原地重画换不了 header 的颜色）。
  只有 ThemeActivity 是原地重画：`applyThemeNow()` = `c = M3.of(this)` + `root.setBackgroundColor` + `m3Window(c)` + `refresh()`（header 在 content 内）。
- M3 的 `build(ctx, dark)` 负责取色板：`Theme.followSystem` + Android 12+ → dynamic（只换 accent）；否则 `ofPreset(preset, dark)`。
  `M3.of` 在深色 + `theme_pure_black` 时把 surface 系列换成黑/深灰（0xFF0C0C0C / 0x121212 / 0x1A1A1A / 0x242424）。`M3.preview(ctx, dark)` 给主题设置页预览卡用（不吃纯黑）。
- 设置页分组可折叠：`group(title, key) { ... }`（key：mode/check/snoozed/hidden/look/other），折叠集合 `collapsed` 是 Activity 字段，refresh 后仍保留；折叠时标题行显示 ▸，展开 ▾。
- 首页应用条目是 `surfaceContainerLow` 圆角 16 淡色卡片（`appRow` 里 `RippleDrawable(tint(onSurface,.08), rounded(this@MainActivity, c.surfaceContainerLow, 16), null)`），
  应用名 16.5sp / 副标题 12.5sp / 图标 46dp，`listBox` 左右 padding 12dp，卡片之间 `bottomMargin = 8dp`；`tag()` 也调淡了（底 7%/14%，11sp，浅色下文字往 onSurface 压 28%）。
- `m3Window(c)` 必须 `setContentView` 之后调（之前 `insetsController` 为 null）。
- 竖 LinearLayout 里带 weight 的 ScrollView 必须 `lp(MATCH_PARENT, 0, 1f)`。
- `chips.addView(view, lp())` 默认 MATCH_PARENT 会拉满宽，标签要显式 `WRAP_CONTENT`。
- 应用图标 `appIcon(pm, pkg, dp)`；标签 `tag(label, baseColor, isDark)`（基色用 `Tags.GREEN/BLUE/PURPLE/GRAY/AMBER`）；胶囊 `pill()`。
- 页面文字语言：简体中文，语气务实。

## 排查工具

- 监听器日志：`/data/user/0/com.eta.notifmgr/files/listener.log`（`ListenerService.dbg()` 写：CONNECTED active=N …、HANDLE pkg key、REM pkg key）。Eta 终端里读 App 私有目录用 `/proc/1/root/data/user/0/com.eta.notifmgr/...`（不同 mount namespace）。
- 审批状态：`dumpsys notification | sed -n '/Live notification listeners/,/Snoozed/p'`；`settings get secure enabled_notification_listeners`。
- 签名核对：`java -jar $SDK/…/apksigner.jar verify --print-certs 你的.apk` 看 `Signer #1 certificate SHA-256 digest` 是不是 `4474c0d1…`。
- 内存：`/proc/<pid>/smaps_rollup` 的 `Rss:` / `Pss:`。
- 截图：`docs/screenshots/` 现在放的是真机截图（`screencap` / 系统截图，命名 `01-messages.jpg` … `06-menu.jpg`），旧 Pillow 示意图脚本 `tools/make_screens.py` 已删除（v2.1.x 之后）。换截图直接覆盖同名 jpg。

## 已知限制 / 待办

- 常驻通知不能取消（系统限制；但可以 snooze 收纳，白名单可保留在状态栏）。
- 同一通知槽位被 snooze 后 24h 内同 key 新消息会被系统继续压住、监听器收不到（所有 snooze 式收纳的固有坑；点「释放已收纳通知」或等 24h）。
- 无「清空历史通知」入口（已按用户要求移除，清空走回收站）。
- 普通模式读不到类别全集与运行中应用。
- 「延时到自定义时间」未做。
- 列表里的服务数可能把同组多个实例算在一起（按 `ServiceRecord` 计数）；`Running.A.procs`/`svcs` 是聚合后的。
- 待办想法：把「强制停止 / 杀进程」的结果 toast 改成带失败明细；运行页加「暂停自动刷新」开关（目前无定时器，不需要）。

## 搜索框「×」清除（2026-01-02 起）

`UiControls.kt` 的 `m3Input(hint, c, clearable = true)` → `EditText.attachClearButton(c)`：
用 compound drawable（`R.drawable.ic_close`）画在框内右侧，**不改布局结构**；`TextWatcher` 里按 `text.isNotEmpty()` 切图标，
`setOnTouchListener` 命中图标（含左侧 8dp 余量）时 `setText("")`——清空会走调用方自己的 TextWatcher，不用额外接回调。
- 已开：`MainActivity`（应用页）、`HistoryActivity`（消息页）、`RunningActivity`（正在运行）三个搜索框；`UiDialog.inputDialog` 不开。
- 注意：这是 `EditText.setOnTouchListener`，不要在同一个输入框上再设 OnTouchListener（会被覆盖）。
- 图标色取 `c.onSurfaceVariant`（`setCompoundDrawableTintList`），无文字时传 0 资源清掉。

## 一级页返回手势（2026-01-02 起）

「应用」「设置」两页按返回键 / 返回手势 = 回「消息」页（`BottomNav.backToMsgTab(Tab.APP / Tab.SET)` → `switchTab(Tab.MSG)`），
「消息」页不拦、按返回退出。原因：`switchTab` 是「startActivity 新页 + finish 旧页」，切过 tab 后栈里只剩当前页，
不拦就会直接退到桌面。

- **坑**：targetSdk 35+ 预测性返回默认开启，返回键/手势**不再调 `onBackPressed()`**。真正生效的是
  `registerBackToMsg(current)`（`onBackInvokedDispatcher.registerOnBackInvokedCallback`，API 33+，在 `onCreate` 的 `super` 之后调）；
  两个 Activity 里的 `onBackPressed()` 覆写只是 API < 33 的兜底。以后再加一级页也要照这两处接。
- 没做「消息页再按一次才退出」（连按两次退出的 Toast）：需要就注册 MSG 页的回调 + 时间戳判断。
- 真机验证：`am start -n com.eta.notifmgr/.SettingsActivity` → `input keyevent 4` → `dumpsys activity activities | grep -m1 topResumedActivity` 应变成 `.HistoryActivity`。

### 设置页状态卡网格（6 格，3 列 × 2 行）

`SettingsActivity` 里 `data class Tile(label, value, jump, parts)`：`parts` 为空 = 原来的一行 label + 一行 value；
`parts` 非空 = 格子里画一个两行小表（每行「左灰标签 + 右对齐数值」），目前只给「应用 / 渠道」用（`settings_131`/`settings_132`）。
- 横向 `LinearLayout` 里 `LayoutParams.gravity` 只管竖直方向，要让数值靠右得设 `TextView.gravity = Gravity.END` + 权重 1。
- 行内三格用 `LayoutParams(0, MATCH_PARENT, 1f)`：LinearLayout 的 forceUniformHeight 会把它们统一成最高那格的高度，
  所以两行小表那格不会比同排的格子矮/高。
- 原来 `settings_028`（「%1$s / %2$s」）已删；`r.apps == 0` 时仍退回 `settings_027` + 「—」。

## 关于页（v2.4.0 重做）

主页面只有身份区（`ic_about_badge` 自绘矢量 + 名称 + `vX.Y.Z` + 一句话）+ 四行入口：
权限说明（弹窗，`about_021` 正文）、开源许可（`LicenseActivity`）、源码（`↗` 外链 GitHub）、技术信息（`▾` 展开，状态存 `KEY_TECH`，重画时 `setContentView`）。
- 技术信息展开区：版本+构建号（`about_012`）、语言 Kotlin（链 kotlinlang.org）、第三方组件（Shizuku / AndroidX Core / SwipeRefreshLayout，各带链）、
  致谢（Running Services Monitor）、构建工具链、最低系统。细节别搬回主页面。
- `LicenseActivity`：GPL-3.0（链 gnu.org，`license_003/011`）+ 第三方组件 + GPL-3.0 协议正文（`res/raw/gpl3.txt`，从 LICENSE 复制；
  **改 LICENSE 要一起改它**）。
- 关于页图标不要用 `system loadIcon()`：AdaptiveIconDrawable 画在浅色页面上白图形会融进白底（v2.3.2 踩过），要用 `ic_about_badge`。
- 旧名清理：品牌名只叫「通知收纳」（中文）/ NotifMgr（英文）；`通知管理` 只作泛称（如 README「通知管理工具」）。

## 应用名与图标（2026-01-02 定）

- 应用名：中文 **通知收纳**（`app_name`、`about_002`），英文 **NotifMgr**；包名 `com.eta.notifmgr` 不动（改了老用户不能覆盖升级）。
- 图标（方案 B，暖色）：`res/drawable/ic_launcher_background.xml` 是琥珀→珊瑚渐变（#FFB300 → #FF6B4A，shape gradient），
  `ic_launcher_foreground.xml` 是白色「通知卡 + 向下箭头 + 托盘」三件套；`ic_launcher_monochrome.xml` 单独一份给
  Android 13+ 主题图标（`mipmap-anydpi-v26/ic_launcher*.xml` 的 `<monochrome>` 指向它）。
- 画法要点：108×108 viewport，内容控制在离圆心 (54,54) 33dp 以内（圆角/圆形 mask 都不会切）；托盘凹槽和卡上小孔都用
  `fillType="evenOdd"` 挖（别用底色块去盖，主题图标会露馅）。托盘圆角 6、卡片圆角 5、箭头 strokeWidth 3.2。
- 真机验收：`pm install -r` 后 `input keyevent 3` 回桌面 `screencap`，裁出图标看 48dp 下的辨识度。

## 多语言（i18n，2026-01-01 起）

界面文案已全部抽到 Android 字符串资源，中文 / 英文两套：

- `res/values/strings.xml` = **英文**（默认语言，其他语言回退到它）
- `res/values-zh/strings.xml` = **中文**（简体；`values-zh` 对任意 zh-* 生效）
- 两边 key 必须完全对齐（各 845 条 `<string>` + 66 条 `<plurals>`）。
- **⚠ 资源会自动 trim 首尾空格**（aapt2）：值开头/结尾用到的空格要写 `\u0020`（如 `\u0020· Clone`、`Exported at:\u0020`），
  直接写空格编译后会被吃掉，拼接出来就是 `微信· 分身`、`apps/ 657`、`off· 13 allowed` 这种粘连。改完可用
  `aapt2 dump resources <apk> | grep -A2 <key>` 确认空格还在。
- 计数文案用 `<plurals>`（英文 one / other；中文 `values-zh` 只写 `other` 一项），数量占位符统一写 `%1$d`。
- **一句里有两个计数**（屏蔽 N 条 · 延时 N 条）时拆成两条 plurals：主键 + `xxxb`（如 `check_044` / `check_044b`、
  `trash_068` / `trash_068b`、`trash_072` / `trash_072b`、`trash_101` / `trash_101b`），Kotlin 里用 `" · "` 拼起来
  （`getQuantityString` 只能按一个数量选词，单条资源没法同时处理两个数）。全量 plurals 已补齐，无遗留（2026-01-02）。

取文案一律走 `Str.s(R.string.xxx, args...)`（`Str.kt`；`NotifApp.onCreate` 里 `Str.init(this)` 拿 applicationContext）。
- **不要**在代码里写中文字面量（除了 `@Deprecated` 注解这类非 UI 文字）；新文案先加 string 资源，再用 `Str.s`。
- 占位符用 `%1$s` / `%2$s`…（`<string>` 里统一 `%s`，数字也走 `%s`，别用 `%d`）；`Str.s(id, a, b)` 的参数个数要和占位符对齐。
- 复数走 `Str.q(R.plurals.xxx, n, args...)`：`n` 决定 one / other，`args` 按占位符顺序传且**数量本身也要传**
  （对应 `%1$d`），所以最常见的形态是 `Str.q(R.plurals.x, n, n)`；数量不在第 1 位时照样传，如
  `Str.q(R.plurals.actions_057, keys.size, names[k], keys.size)`（对应 `%1$s (%2$d items)`）。
- 一句里有**两个数量**（各自会变单复数）时拆成两段 plurals、第二段以 `b` 结尾去拼：`sheet_009` + `sheet_009b`、
  `trash_074` + `trash_074b`、`trash_096` + `trash_096b`（中文段尾标点跟着拆）。
- 文案里有「」引号 / 全角标点；英文用 ASCII 引号 `"`（XML 里写成 `\"`）、撇号 `'` 写成 `\'`。
- 不要在代码中对**文案文字**做比较（`== Str.s(...)` / `startsWith(Str.s(...))` 这类）：要用结构化字段
  （如 `SelfCheck.CheckItem.key`、`Sh.usable(c)`、`SettingsActivity` 里的 `Tile.jump`）。单测同理：
  断言 `level` / 分支枚举 / `R.string.*` id / `SelfCheck.typeParts(n)`，不要断言中文句子。
- 纯 JVM 单测里 `Str.app` 为 null，`Str.s` 返回空串（所以测试不能靠文字）。
- Key 命名：`<文件前缀>_<序号>`（如 `settings_042`、`trash_017`；前缀表见 `tools/` 下的抽取脚本思路，
  也可以用 `<file>_<n>` 的规则手工补）；同一句话在不同文件出现会各有一条 key（不跨文件复用）。
- Android 13+ 按应用语言：`res/xml/locales_config.xml` + manifest `android:localeConfig`；
  真机验证可用 `cmd locale set-app-locales com.eta.notifmgr --user 0 --locales en-US`，清掉用不带 `--locales` 的同命令。
- 还没上 plurals 的：`check_044`、`trash_068` / `trash_072` / `trash_101`（「3 block · 2 snooze」这类紧凑标签，名词不随数量变化）。
- 四段式拼接例（`running_030` 内存卡副标题）：`Str.q(running_030, apps) + Str.q(running_069, procs) + Str.q(running_070, svcs) + Str.s(running_071, memLabel)`，
  后面三段的人话是「 · %1$d process」「 · %1$d service」「 · listed memory: %1$s」，段首空格靠 `\u0020`。
- **不要在 enum / object 初始化里调 `Str.s`**（`Tab.label` / `Mode.title|short|desc` / `ThemePreset.label` /
  `Running.kindName(k)` 已改成按需取）：值会在进程启动时定死，进程存活期间换系统/应用语言后残留旧语言。
  做法：枚举存 `@StringRes` 资源 id + `val x get() = Str.s(resId)`，或 `fun kindName(k)`。
- 复数真机验证：`cmd locale set-app-locales com.eta.notifmgr --user 0 --locales en-US`，看回收站 / 设置页的
  `1 item` / `0 items` / `Block rule 1` 等，验完用不带 `--locales` 的同命令清掉。

## 文案规范（用户规则，改文案前先看）

改任何用户可见文字（页面标题 / 按钮 / 开关 / 弹窗 / Toast / 空态 / 错误提示 / 通知栏文案，以及 README、docs）
之前，**先查 `docs/copywriting.md` 的第 1 节术语表和第 3 节句式模板**，新功能先补词表再写文案。

- 几个硬约束（细节见规范）：一个概念只用一个词（屏蔽不是隐藏、放行不是白名单、收起不是收纳、
  汇总通知不是聚合通知、权限模式不是权限方式、通知监听服务不是监听器——后者只留在诊断/日志）；
  主流程写用户能看到的结果，不写 API 术语（「无回执」「通知监听撤销」这类放自检详情/导出日志）；
  危险动作交代「现在 / 以后 / 怎么恢复」；状态词只用规范 §2.1 那张表；
  「现在」这个时间筛选叫「10 分钟内」；数字带单位且留空格（`3 条`、`24 小时`）。
- `Perms.summary(List<Boolean?>)` 是权限引导顶部状态的唯一判定入口：`ok == null`（需手动确认）
  **不算已完成**，只有全部 `true` 才允许说「全部开启」。单测 `PermsSummaryTest` 守着这条。
- 改完文案后：用规范 §1.3 的旧词清单在 `src/`、`README.md`、`docs/` 全仓搜一遍，漏的补上。
- 改文案要同时改两套资源：`res/values-zh/strings.xml`（中文）和 `res/values/strings.xml`（英文）；
  改完 `./gradlew testDebugUnitTest assembleDebug`（资源解析和 key 对齐会被编译期发现）。

## 更新 README 截图（先脱敏）

截图里有真实的群名 / 通知正文 / 歌名时，先脱敏再拍：

1. `cp /proc/1/root/data/user/0/com.eta.notifmgr/files/history.json /data/local/tmp/history.backup.json`（备份真实数据）
2. 把 `history.json` 里每个 `title` 与 `entries[].text` 换成 `示例标题 N` / `示例通知内容 N-M`（保留结构、包名、`v:1` 信封）
3. `am force-stop com.eta.notifmgr` → 写入示例数据 → 逐页 `am start` + `screencap` 拍 6 张
4. `am force-stop` → `cat history.backup.json > history.json` 恢复。

截图 1272x2800，PIL 转 jpg（quality 88）存 `docs/screenshots/0X-*.jpg`。
**不要**把含真实通知内容的截图放进仓库。

## 提交约定

- 提交信息写客观变更日志（新增 / 修复 / 改进 / 移除），不复述聊天过程。
- 提交身份 `Apingkk <apingkk@users.noreply.github.com>`；推送用自己有 repo 权限的 GitHub 凭据（不要把 token、脚本路径写进仓库）。
- 推送含 `.github/workflows/` 的提交需要 token 带 `workflow` scope（classic PAT 勾 workflow 即可）。
- 发 Release：用 GitHub Release 页或 `gh release create`，上传带版本号的 APK；版本号同时改 manifest 的 `versionCode` / `versionName`。
- **更新日志（Release 说明）要简短干练**：2~4 条要点即可（改了什么、修了什么），不写实现细节、不贴日志、不复述聊天过程。

## 版本历史（各版本实现要点，从长期记忆归档而来）

- **v2.2.0（70）** 收尾与发版：
  1) 消息页加**搜索框**（应用名 / 标题 / 内容 / 包名，忽略大小写；空结果提示「没有匹配「…」的记录」）；
  2) 「正在运行」降级为二级页（见上），底栏回到 3 个 tab；
  3) `PageState`：切 tab 回来恢复滚动位置与搜索词；
  4) 无障碍：应用卡片整行 `contentDescription`（`rowDesc()`，应用名 + 关键计数，不逐字念标签）；
  5) `RunningParse` / `HistoryFile` 抽纯函数 + 单测 16 + 10；
  6) 发版：tag v2.2.0，assets `NotifMgr-v2.2.0.apk`（约 273 KB）。CHANGELOG.md 首次出现。

- **v2.1.0（69）** 常驻通知不再刷屏「消息」页（实测盘中 199 组正常记录里 175 组是常驻：Salt Player 169 组 + Eta 11 组）：
  1) **默认不记常驻**：`History.recordOngoing(c)` 读 cfg `ongoing_record`（默认 false）；`History.record(c, it, force)` 在 `it.ongoing && !force && !recordOngoing(c)` 时直接返回。`ListenerService.handle()` 把 `Capture.shouldCapture(...)` 挪到 record 之前、传 `force = capture`——被 snooze 收纳的常驻必须留记录，否则「释放已收纳通知 / 放行时释放」找不到它；`syncActive()` 走 `record(c, it)`（force=false，常驻默认跳过）。
  2) **常驻按 包+渠道+用户空间 合并**：`HistGroup.key()` 对 ongoing 改成 `pkg|#o|channel[|uN]`（不再含槽位/标题：播放器换歌标题一变就多一条）；`record` 的 ongoing 分支按 `g.ongoing && pkg && channel && userId` 找旧组、entries 只留最新 1 条；`History.keyOf(item)` 给 `resetReleased` 算同一套键（原来手拼 `pkg|槽位|标题`，对 ongoing 已不成立）；`load()` 里一次性合并旧数据（同 pkg+channel+userId 的 ongoing 只留 lastTs 最大的一条，entries 取 1 条；运行中/回收站分开合并）。
  3) 设置「权限与后台」组末尾加「记录常驻通知」开关（默认关）：开启则回到旧行为但仍是合并成一条。
  实测（v2.1.0 装机）：升级后 `history.json` 从 199 组（ongoing 175）并成 16 组（ongoing 4：eta_execution / salt / dsh / emmx 各 1，entries 各 1）；消息页只剩 16 条。 salt 的 HANDLE 每几秒来一次但 ts 冻在升级那一刻（默认不记）；手动开开关后 eta_execution 的 ts 跟着更新（仍 1 组 1 条），关掉后再次冻结。8 个老常驻组（升级前记下的）会留在消息页直到 48h 自动进回收站，别手动清（被捕获收纳的 ongoing 靠它放回）。
- **v2.0.1（68）** 修消息页顺序不对（新通知没排在最前、旧的 Eta 记录顶在上面）：`History.record()` 原来无条件 `groups.add(0, …)`；`syncActive()` 把通知栏里仍活跃的旧通知按原 postTime 重新 record 一遍时（ts 是旧的），这些旧组被顶到数组最前 → 列表顺序 ≠ 时间顺序。现在 record 末尾统一 `groups.sortByDescending { it.lastTs }`（稳定排序，同时间保持原序），`load()` 的排序保留；`HistoryActivity.refresh` 在 `asc=false` 时也显式 `sortedByDescending { lastTs }` 兜底。实测（装机后）：文件里的顺序 = lastTs 倒序；重新绑监听器触发 syncActive 后顺序仍正确、最前是最新一条（微信 / Eta 按时间正常交错）。

- **v2.0.0（67）** 分身空间的规则口径统一（两件遗留一起修）：
  1) `Snoozed` 键加用户空间维度（新建 `RuleKey.kt`，Hidden/Snoozed/渠道放行共用 `pkg|ch` / `pkg|ch|uN`；`get/put/hit/remove/restore` 多 `userId=0`；旧键 = 主用户，无需迁移）。调用点全量带 userId：ListenerService 两处（`uid0` / `uid`）、Actions（`snoozeTypeNow`/`cancelSnoozeTypeNow`/`snoozeDialog`/`cancelTypeSnooze`）、Capture 迁移过滤、RuleBackup 导出/导入 `userId` 字段、TrashActivity 规则行、MainActivity 标签计数按 `包名|用户号` 分组（原来分身「延时 N」会与主用户合并）。
  2) `ChannelsActivity` 支持用户空间：Intent extra `userId`（MainActivity 点击卡片时传）；`ChanStore.all()` 缓存键改 `ChanStore.key(pkg, userId)`，解析 `AppSettings: pkg (12810264)` 时 `userId = uid / 100000`（实测本机有 `com.tencent.mm (12810264)` 分身块）；`ChanStore.chanName(..., userId)`；页内 items/Hidden/Snoozed/放行/隐藏/延时全部带 userId；分身不跳系统渠道设置页（改 toast）；MainActivity 候选应用只取不含 `|` 的 chans 键（避免 `pkg|uN` 被当包名）；SelfCheck/Settings 的应用数文案含分身。
  3) `Hidden.seen` 也按用户空间（`remember(pkg, ch, userId)` 写 RuleKey 格式，旧 `pkg|ch` 算主空间）：修分身渠道页用 `Hidden.seen` 兜底补出主空间渠道的串台。
  4) 按外部评审做的加固（并入同一提交）：
     - `RuleKey`：`MAX_USER_ID = 21474`（`uid = userId*100000 + appId`，Int 上限）；`split` 只认最后一段 `u`+纯数字且 1..21474 的用户号（`u0`、`u12x`、`u9999999999`、`u21475`、大写 `U` 都算渠道名）；空包名 / 空渠道 → null；非法 userId 在 `of()` 里归主空间（不生成 `u0` 键）；新增 `countByUser(keys)`（MainActivity 的 屏蔽 N / 延时 N 都用它）。
     - `ListenerService.userOf(sbn)`：优先 `StatusBarNotification.getUserId()`（公开 API，API 21+；本机 37.1 SDK 有 `getUserId()`），取不到才退回 key 第一段；`makeItem` / `syncActive` / `handle` / `clearShade` 全改用它；`listener.log` 的 HANDLE 行加 `u=<userId>`（实测 `u=0`；`u=128` 待分身通知出现时核对）。
     - `RuleBackup.userIdOf(o)`（internal 供单测）：缺字段 / null → 0（旧备份兼容）；非整数、负数、> 21474 → null，调用方 `skip++`（**不静默改成 0**，否则分身规则会变宽成主空间规则）。
     - 单测：`test/.../RuleKeyTest.kt`（9 个：旧键、u128、渠道含 `|`、非法后缀、MAX 边界、of 往返、countByUser）+ `test/.../RuleBackupTest.kt`（3 个：缺字段、合法、非法拒绝）。`./gradlew testDebugUnitTest` 24 项全过（PrivShell 4 / RuleKey 9 / RuleBackup 3 / SelfCheck 4 / Update 4）。
  实测（v2.0.0 装机）：
  - 分身「微信 · 分身」卡片 渠道 4；点进渠道页（标题「微信 · 分身」）只有分身 4 个渠道（修 seen 前多一个主空间的 `voip_norify_channel_silent1768636395795` 兜底项）；放行 → `cfg.xml` 的 `capture_allow` 写 `com.tencent.mm|reminder_channel_id|u128`（取消后删除）；延时 → `snooze.xml` 写 `r:com.tencent.mm|reminder_channel_id|u128`（取消延时后清空）；diag 的 `allow +/-` / `snooze +/-` 带 `u128` 后缀。
  - 手工在 `snooze.xml` 写同渠道两条规则（`r:tv.danmaku.bili|test_ch` 与 `…|u128`）后重启 App：回收站「已延时 2」分别显示「哔哩哔哩 · 测试渠道」/「哔哩哔哩 · 分身 · 测试渠道（分身（user 128））」；点分身那条的确认框有「空间：分身（user 128）」，主空间那条没有该行。取消主空间那条后剩 1 条。
  - **分身卸载测试**（分身 128 的哔哩哔哩 `tv.danmaku.bili` 总开关 importance=NONE、无渠道）：`pm uninstall --user 128 tv.danmaku.bili` 后——分身应用区块 2 → 1（只剩微信）、回收站的分身规则仍在（标 user 128）、主空间「哔哩哔哩」卡片搜索显示只有「渠道 5」没有「延时」标签（分身规则没错计到主空间）、取消分身规则后 `snooze.xml` 清空。**注：`sbn.userId` 对 128 的值还没在真机日志看到（要等分身微信来新通知），目前只验证了 `u=0`。**
  - **备份导入校验**：/sdcard/Download/notifmgr-rules-test.json（hidden 6 条：u0/u128/无 userId 各 1 + userId=-1/"abc"/99999 各 1；snooze 2 条：u128 + userId=-2）→ 回收站「导入规则」SAF 选文件 → 结果 `hidden=3 snooze=1 skipped=4`（diag 有 `rules import …`）；写入 `fake_ch_main`（u0）、`fake_ch_clone|u128`、`fake_ch_nouser`（→ 无后缀 = u0）、`r:com.eta.notifmgr|fake_sn_clone|u128`。测试数据已清（hidden 剩 1 条原来的 month_1st_notification，snooze 空，测试 JSON 已删）。
- **v1.13.1（65）** 修标签被裁：`FlowLayout` 原来没把 padding 算进测量/布局（`clipToPadding` 默认 true），setPadding(top 7dp) 把每个标签顶部裁掉 ~21px、看起来互相压住。现在 onMeasure/onLayout 都按 padding 偏移、`clipToPadding = false`，宽高交给 `resolveSize`，子项用 AT_MOST 可用宽度测量。实测（uiautomator bounds）：FlowLayout 高 68→89，标签 y 从 1149+21=1170 开始，不再重叠。
- **v1.13.0（64）** 界面术语「类别」统一改名「渠道」（全部界面文案 + README/docs）；应用卡片改成胶囊标签：`FlowLayout`（Ui.kt 新增，自动换行）里依次 通知 N（`hist.size`，主题色）/ 渠道 N（TAG_GRAY）/ 屏蔽 N（`Hidden.all` 按 pkg+uid 计数，`c.error`）/ 延时 N（`Snoozed.all` 按包名计数，新增 `TAG_AMBER`），>0 才显示；后面跟类型标签（横幅/响铃/静默/其他）和状态标签（已放行/总开关已关/系统），原来的「N 条通知 · M 个渠道」文字行和「已隐藏 N」标签去掉；排序在通知数之后加一级「屏蔽+延时规则数多的在前」；渠道页小标题改「通知渠道」。
- **v1.12.1（63）** 修「有通知优先」不生效：原来判断「有通知」用 `ListenerService.items()`（通知栏实时项），接管把通知收走后它几乎为空，所有应用都算「没通知」；改用 `History.all()`（最近 48 小时通知组，按 userId 分组）。同时砍掉排序功能（sortMode / 排序 chip / app_sort 偏好全删），排序固定为 有通知置顶 → 组数多的在前 → 同数按名称 → 没通知按名称；`sig` 里加 `History.stamp()`。
- **v1.12.0（62）** 类别页长按菜单加 屏蔽此类型 / 延时 1 小时·1 天·30 天·永久 / 取消延时 / 取消屏蔽（复用 `Actions.kt` 新抽出的 `hideTypeNow` / `snoozeTypeNow` / `cancelSnoozeTypeNow`，消息页左滑屏蔽也改用同一个函数）；消息页左滑按钮重做：圆角卡片 + 上方图标（`ic_act_allow` ✓ / `ic_act_block` ⊘ / `ic_menu_trash` 垃圾桶）+ 下方 11.5sp 文字，按钮间距 6dp、上下 2dp，宽度 232dp（2 个时 156dp）。
- **v1.11.4（61）** 修「能收到但不被收纳」：v1.11.3 的迁移 `releaseHeld` 会把放回的 key 写进 `Capture.releasedKeys`（原意是「用户手动释放的不要再收」），普通通知之后同槽位的新消息也被这条永久豁免挡住（13:21 分身微信 `HANDLE` 了但没 `CAPTURE`）。规则改成：普通通知的放回豁免只对**刚放回那一条**（`wasJustReleased` 10 秒窗口）有效，之后同 key 的新通知 `Capture.untrack` 清掉标记照常接管；常驻通知保留原豁免（放回后一直留在通知栏）。
- **v1.11.3（60）** 接管改为「普通通知 cancel、常驻才 snooze 收纳」（修同槽位被 snooze 压住 24h 导致收不到新通知）；迁移把旧的 snooze 收纳（含回收站里还压着的）放回；聚合通知标题用历史条数兜底。
- **v1.10.1（56）** 「接管白名单」跳转应用页的 `EXTRA_FILTER=allowed` 改成只在本次启动生效，不再写回 `app_scope`（否则点一次白名单入口，以后打开应用页都停在「已放行」）。
- **v1.10.0（55）** 白名单页并入「应用」页：`AllowActivity.kt` + manifest 条目删除；应用卡片右侧加接管开关（关 = 放行，挂「已放行」标签、带 `releaseHeldNow` 释放已收纳）、筛选加「已放行」（`scope=3`）、页首「分身应用」区块（开关写 `pkg|u128`）；渠道级放行（`pkg|ch`）搬到 `ChannelsActivity`（顶部「已放行此渠道」卡片可取消 + 长按类别菜单「放行此渠道 / 取消放行此渠道」）；设置里「接管通知（全局）」组删掉并进「权限与后台」组（接管开关 + 「接管怎么工作 ▾」折叠 + 接管白名单行跳应用页已放行），组副标题「Root 模式 · 接管已开 · 放行 N」；`AppMenu` 与设置的「接管白名单」入口改跳 `MainActivity(EXTRA_FILTER=allowed)`。
- **v1.9.0（54）** 设置里删掉「隐藏 / 延时规则」分组（`sectionRules` / 导出导入 / `onActivityResult` 全搬到 `TrashActivity`，`RulesActivity.kt` 与 manifest 条目删除）；回收站改成三个胶囊分栏「已删除 N / 已屏蔽 N / 已延时 N」，已屏蔽 / 已延时就是原来的隐藏 / 延时规则（永不过期，清空回收站不动它们），两栏底部放 导出规则 / 导入规则 / 清空全部规则；状态卡改叫「已屏蔽 / 已延时」并可点击跳对应分栏。
- **v1.8.0（53）** 消息页卡片左滑加「屏蔽 / 取消屏蔽」= 按类型隐藏（`Hidden` 键按用户空间分开：`pkg|ch` / `pkg|ch|u128`，新增 `keyOf/split`）；屏蔽时撤掉通知栏与 snooze 中同类、记录进回收站；规则页/备份/日志/分身解析同步；卡片显示「已屏蔽」标签；白名单按钮文案缩短为「放行 / 取消放行」。
- **v1.7.7（52）** 面板左滑误触发长按修掉（拖动开始/抬手 `cancelLongPress()` + `isPressed=false`）。
- **v1.7.6（51）** 卡片面板加左滑删除（进回收站 + `cancelKey(fkey)`）；面板右上角清除全部图标；聚合通知加「清除全部」动作按钮（`NotiActionReceiver` 广播，`clearAllNow`）。
- **v1.7.5（50）** 聚合通知从 `MessagingStyle` 换成 `DecoratedCustomViewStyle` + RemoteViews（每行带应用图标）——MessagingStyle 下系统只画一个会话头像（取最后发送者图标）且叠本应用小图标，图标重叠。
- **v1.7.3（48）** 白名单按用户空间分开（`pkg` / `pkg|u128`），白名单页加「分身应用」区块（`pm list packages -3 --user N` 只列第三方）；`isAllowed/shouldCapture/sweepCapture/clearShade` 都带 userId。
- **v1.7.2（47）** 分身应用支持：`Item`/`HistGroup` 加 `userId`（取 key 第一段 `128|…`），显示「· 分身」，点开走 `Privilege.exec("am start --user 128 -n comp")`；**实测主空间监听器就能收分身通知、也能对 128 的 key snooze/cancel**，分身空间不需要再装本应用（`pm uninstall --user 128` + `disallow_listener … 128` 清掉即可）。
- **v1.7.1（46）** 聚合通知 MessagingStyle（最新 3 条）+ 点通知弹底部卡片面板 `NotiSheetActivity`（`contentIntent=openSheet`）。
- **v1.7.0（45）** 聚合通知展开成「一条条带应用图标」；「折叠/展开」按钮试做后已删（系统不允许应用收起已展开通知 + 常驻通知只显示 3 条更干净）。
- **v1.6.7（44）** 取消「进消息页自动释放 snooze 通知」（会打开 App 就把通知弹回状态栏）；菜单加回「释放已收纳通知」手动入口。
- **v1.6.6（43）** 常驻/前台服务通知也能接管（snooze 对常驻有效）；清除当前/所有通知真正清空通知栏（普通 cancel、常驻 snooze 收纳、白名单保留）；监听器连上时 sweep 一并收。
- **v1.6.3（40）** 「清除所有通知」（全部移入回收站 + 清空通知栏）；修「清除当前通知」后聚合通知「已收 N 条」不清零（`Capture.resetCount`）。
- **v1.6.0（37）** 修释放回来重复记历史（`Capture.justReleased` 10 秒窗口挡住 snooze 到期回调的重复 `record`，旧数据一次性去重）；菜单紧凑化（14.5sp / 18dp 图标 / 开关 42×24 / 限高 66%）。
- **v1.5.7（34）** 菜单合并 `AppMenu.kt`（通知页/应用页共用 5 组目录，按页面置顶）；`menuPopup` 宽度按最长文字、右侧贴边、超屏可滚。
- **v1.5.6（33）** 顶栏图标改强调色 + 长按 `attachIconTip` 气泡；「放回」全部改名「释放」；48h 自动进回收站 + 回收站保留 3/7/30 天 + 清空二次确认；`AllowActivity` 白名单页。
- **v1.4.3（26）** 特权通道拆分（纯结构重构，行为不变）：新增 `priv/` 包——`ExecResult(code,out,err)` + `PrivShell` 接口（`exec` / `probe`）+ 三个实现 `NormalShell`（`exec` 明确返回失败，不再用空串冒充成功）、`RootShell`（su 子进程，原逻辑原样搬）、`ShizukuShell`（远程 newProcess，`alive`/`granted` 也搬来）+ 工厂 `Privilege.of(ctx)`。**删掉 `Sh.run` / `Sh.runWith` / `Sh.lastErr`（ThreadLocal）**，11 个调用点（Channels / Running×2 / Actions / MainActivity / ListenerService / SelfCheck / LogExport×2 / RunningActivity）改为看 `ExecResult.ok` + `r.err`；`Sh` 只留配置与状态，`status()` 的 Root 探测缓存 5 秒（不再每次刷新都起 su）；新增 `test/.../PrivShellTest.kt`（4 个单测）。单测 12 个全过、`assembleDebug` 通过、已装机验证。
- **v1.4.2（25）** 下拉刷新收尾：`RunningActivity.loadNow()` 的 `if (loading) return` 会吞掉 onRefresh 后的复位 → 进入页面自动加载期间下拉，圈一直转；改为 `if (loading) { swRefresh?.isRefreshing = false; return }`。`SwipeRefreshLayout.progressBelow` 刷新中不再调 `setProgressViewOffset`（内部会 `reset()` 把 `mRefreshing` 置 false，顶栏因状态行换行变高时圈会被收掉），只记高度等下次布局。MainActivity 下拉回调改用 `applicationContext` 取类别，`runOnUiThread` 里加 `!isFinishing && !isDestroyed` 守卫（下拉后立刻切 Tab 不会动已 finish 的 Activity），`isRefreshing = false` 放在守卫外保证一定复位。⚠ `syncActive()` **本来就是 `@Synchronized`**（AGENTS 早先误记「没加锁」，已核实）。实测首页 / 运行页下拉圈都在顶栏下方可见、松手 2~3 秒后自动消失。
- **v1.4.1（24）** 修「下拉刷新失效」：其实一直在刷新，只是 SwipeRefreshLayout 铺满全屏（y=0 起）、刷新圈默认画在最上面，被不透明 + `bringToFront()` 的顶栏盖住，只剩一小截露在搜索框右边。`BottomNav.kt` 新增 `SwipeRefreshLayout.progressBelow(header)`（`setProgressViewOffset(false, headerH, headerH + 64dp)`，顶栏高度变化才调，因为该方法内部会 `reset()` 并把 `mRefreshing` 置 false，正在刷新时调会把圈收掉），Main 与 Running 都接上；实测下拉时圈出现在顶栏下方可见、松手刷新完成后自动消失。
- **v1.4.0（23）** 按外部评审修可靠性：特权 Shell 全部移出主线程（`MainActivity.loadChansAsync` / `ChannelsActivity.loadInfo` / `SettingsActivity` 的切模式·重读类别·规则导入导出全走线程，设置页用 `SelfCheck.Report.modeText` 不再主线程调 `Sh.status`）；`Sh.lastErr` 改 ThreadLocal、超时真杀进程；`ListenerService.syncActive()` 按 `activeNotifications` 重建列表（连接时/下拉刷新时）；常驻通知的隐藏规则不记命中不撤销；`RuleBackup.scan/isRisky` 导入前预检敏感规则；`RunningActivity` 强停系统包二次确认；`Snoozed.purge` 在设置页 onResume 调用；新增「全部应用」入口（`AllApps.kt`，404 个应用可搜索，点进类别页）；图标按钮 contentDescription + 48dp 触达区；单测 `test/`（JUnit4 + org.json）+ `.github/workflows/ci.yml`；release 缺签名不再回退 debug（`exportRelease` 直接报错）；`tools/get-shizuku-jars.sh` 固定 SHA-256。

- **v1.0.0（versionCode 1）** 首个开源版：通知监听 + 类别浏览 + 隐藏规则 + 按渠道延时 + 正在运行的应用（RSS/PSS 切换）+ 关于页 + 自适应图标。发布用自备签名（见「仓库与产物」），README 的 4 张示意图由 `tools/make_screens.py` 生成。
- **v1.0.1（2）** 监听器掉线自动重连：`requestRebind()` **无效**（ManagedServices 里 `previous == enabled` 会直接 return），有效的是 `cmd notification allow_listener pkg/cls`（已授权时再调一次也会重新 bind，1 秒内恢复，需 uid 0/shell）；`MainActivity.tryRebind()` 8 s 节流 + `onListenerDisconnected` 15 s 节流兜底；菜单加「使用说明/常见问题」「电池优化白名单」「重新绑定通知监听器」。
- **v1.0.2（3）** ⋮ 菜单改右上角悬浮卡片 `Ui.menuPopup()`；顶栏权限/运行胶囊改淡化样式；AGENTS.md 记下 UI 约定。
- **v1.0.3（4）** `cancelVerified(key){ok,stillThere}` 操作回读（常驻通知被系统拒绝时给「打开系统类别设置 / 强行停止应用」）；`Hidden` 加元数据 `m:pkg|ch`（创建/最近命中/次数）并在设置页可查看与恢复；新增 `SelfCheck.kt` 自检；系统包与风险渠道隐藏前二次确认；修复测试通知未申请 POST_NOTIFICATIONS。
- **v1.0.4（5）** 过滤标签带数量（全部/用户/系统 后加 `(N)`）；RSS|PSS 开关挪到搜索框右侧；⋮ 菜单文案精简；点权限胶囊改 `Ui.smallMenuAt(x,y,…)` 小菜单。
- **v1.0.5（6）** 延时档位加 9999 分钟（约 7 天）。实测 `snoozeNotification` 时长无上限；⚠ `cmd notification snooze` 会把同包多条一起 snooze，实验后要逐条 unsnooze 核对 `Pending snoozed`。
- **v1.0.6（7）** 延时改为按通知类型（渠道）：新增 `Snoozed.kt`，`ListenerService.handle()` 命中规则自动续延；档位 15m/1h/4h/明天9点/1天/7天/30天/永久（10 年，`PERMANENT_MS=315360000000`）；取消走 `ListenerService.unsnoozeKey(k)`＝`snoozeNotification(k, 1L)`；设置页新增「已延时的通知类型」区块。
- **v1.0.7（8）** 新增 `Diag.kt`（`files/diag.log`，300 KB 自动清空，只记包名/渠道/结果/错误）+ `LogExport.kt` / `LogProvider`（`com.eta.notifmgr.logs`，导出自检/规则/日志/logcat，可在设置页导出并分享）。`briefKey()` 脱敏要取 `split('|').last()`（Honor 聚合通知 key 的 tag 里也含 `|`）。
- **v1.0.8（9）** 主题设置页 `ThemeActivity`（浅色/深色预览卡、跟随系统、启用 Monet、强调色、纯黑背景）；`Theme.kt` 加 `theme_mode` / `theme_pure_black`；设置页大标题顶栏 + `actionRow(title, sub)` + 外观=主题设置入口；`menuPopup` 宽度按最长文字量测；`applyThemeNow` 改 recreate（header 不在 content 里换不了色）。
- **v1.1.0（11）** 底部导航改成**小号居中胶囊**（图标 20dp + 10.5sp 字，`minimumWidth 68dp`，elevation 3dp）；`NavHider` 上滑隐藏 / 下拉显示（三个一级页面都接）；Main + Running 加 `SwipeRefreshLayout` 下拉刷新；设置页权限方式改三格分段选择器；设置 / 关于标题精简到 3–5 字（关于页「第三方库→依赖」「开源许可→许可」「源码/反馈→源码」）。
- **v1.0.9（10）** 底部胶囊导航 `BottomNav.kt`（参考 KernelSU）：`Tab` 枚举 + `bottomNav(c, current) { switchTab(it) }` + `pageHeader(c, title, actions)`；三个一级页面（Main / Running / Settings）都挂导航栏，`switchTab` 用 FLAG_ACTIVITY_NO_ANIMATION + overridePendingTransition(0,0) + finish()（不叠返回栈）；去掉「▶ 运行」胶囊与 ☰ 里的「运行中应用 / 设置」项；**坑**：竖排 LinearLayout 里 `addView(text(...))` 默认宽 MATCH_PARENT，标签要 `gravity = Gravity.CENTER_HORIZONTAL` 才会居中。
- 已装机的那个版本永远以 `dumpsys package com.eta.notifmgr | grep versionName` 为准。

## 延时到自定义时间（2026-01-02，未发版）

- `Actions.kt`：`pickUntilThen(onPicked: (Long) -> Unit)`（先 `DatePickerDialog` 再 `TimePickerDialog`，minDate=现在，
  结果 ≤ 现在只 toast `misc_005` 不回调）；`snoozeTypeUntil(a, pkg, ch, chName, until, userId)`，`snoozeTypeNow` 改为
  调它（`until = now + ms`），`Snoozed.put` 的 until 本来就是绝对毫秒，**数据结构没动、旧规则兼容**。
- 入口两处：渠道页长按菜单尾部「自定义时间…」（`channels_072`，`ChannelsActivity.doSnoozeChannelUntil`）；
  单条通知的延时对话框（`actions_061`，无渠道和按渠道两条路径都加了，按渠道那条在 `names` 末尾）。
- 新文案：`actions_061` / `channels_072` / `misc_005`（中英各一份）。
- 真机验收：微信渠道长按 → 自定义时间… → 日期（1月1日灰掉，minDate 生效）→ 时间对话框；取消后 `snooze.xml` 没有写入。

## 消息页按应用折叠（2026-01-02，方案 A）

- 只动展示层（`HistoryActivity`），`History` 的 `HistGroup` 归组键（包 + 槽位 + 标题 / 常驻按包 + 渠道）和 `history.json` 一律没动。
- `refresh()` 里在时间排序之后再 `groupBy { "${pkg}|${userId}" }` → `curApps: List<AppBlock>`（key / pkg / userId / groups / total=条数合计 / lastTs=max）；
  应用头按 `lastTs` 排（ asc 一致）。`CHUNK` 现在按**应用段**计（一个应用头 + 展开时它下面的组卡算一段）。
- 折叠状态 `openApps: HashSet<String>`（key = `pkg|uN`，进程内保持，已进 `sig` 哈希）；默认折叠。
  **`query` 非空时 `isOpen()` 恒 true**（搜索自动展开，点应用头不改状态）。
- `appHeader()`：实心 `surfaceContainerLow` 圆角 18 + 细边（区别于玻璃卡片）；应用名 + 组数 chip（>1 才显示）+ 相对时间 / 最新标题 / 最新摘要一行 / 右侧总条数角标 + ⌃⌄；
  `contentDescription` 用 `plurals.history_048`（"%1$s，%2$d 条通知"）。
- 应用头下面的组卡 `card(g, now, showApp = false)`：不重复应用图标 / 应用名 / 左侧 12dp 缩进，`content.addView` 时 `marginStart/End = 12`。
- 新 plurals：`history_048`（应用 + 条数，无障碍用）、`history_049`（%1$d 组）；中英各一份。
- 有新记录暂停自动刷新的条件改成 `expanded.isNotEmpty() || openApps.isNotEmpty()`。
- 真机验收：消息页 10 个应用头默认折叠（Nagram 132 条 / 29 组）；点 Nagram 展开出 29 张无图标组卡；搜「Mafari」只剩 1 组且自动展开；清空搜索恢复列表。

## 消息页应用头取色 + 展开平铺消息行 + 顶部空白修复（2026-01-02）

- **应用色（AppAccent.kt）**：图标缩 24×24 → 丢低透明/近白/近黑/近灰 → 色相 12 档按 S×V 加权取最高档平均色 → 归一化（S≥0.55，V 夹 0.62–0.86）；进程内按包名缓存，取不到返回 0 退回 `c.primary`。
  只当 accent 用：应用头左侧 3dp 色条（alpha 0.55，上下各留 10dp）、图标 16% 圆底（FrameLayout padding 4dp 包 appIcon）、描边 `tint(accent,.30)`、底板 `blend(surfaceContainerLow, accent, 0.03)`（0.05 在真机偏重，已降）。
  应用头改成 FrameLayout（色条 + head），点击/无障碍描述挂外层 box。不要用 `androidx.palette`（只为取色不引依赖）。
- **展开不再按组出卡**：`card(g, now)` 改成平铺消息行（透明 + ripple，无 glassBg、无图标、无箭头列）：第一行 标题(weight1)+[屏蔽][条数]+时间+[⌄/⌃，条数>1 才有]，第二行最新内容（收起时 2 行封顶），展开后仍是 entries 行 + 打开应用按钮；`swipeWrap` 不变（左滑仍 放行/屏蔽/删除）。
  应用头去掉「N 组」chip，`plurals.history_049` 已删（资源现为各 845 string + 66 plurals）。
- **顶部空白 bug（NavHider → BottomNav.kt）**：旧规则 `y <= 6dp` 才 show；刷新重建 / 恢复滚动位置时 scrollY 落在 `0 < y < 顶栏高度`，顶栏保持 hidden 而内容区顶部还有 `paddingTop = 顶栏高度` → 顶部露出一整截空白。
  改为 `y <= (header?.height ?: 0) + 6dp` 一律 show（顶栏整块滚出去之后才跟随上滑收起）。真机验证：滚一小段顶栏仍显示、滚过顶栏高度后隐藏，无空白。
- **样式调整（同日晚）**：应用头改成「无边框圆角填充」——去掉左侧 3dp 色条、去掉 1dp 描边、底板不再混应用色；
  `pressFill(fill, pressedFill, radius)`（Ui.kt，StateListDrawable）normal = `c.surfaceContainerLow`、pressed = `blend(c.surfaceContainerLow, c.onSurface, 0.10)`（浅色变暗/深色变亮），无阴影。
  应用色现在只用于图标 16% 圆底。消息行仍是透明 + 浅涟漪。
