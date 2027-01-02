# 开发与构建

面向想自己编译、改代码或维护的人。日常使用不需要看这一篇。

## 环境要求

- JDK 17+
- Android SDK：platform 36（`platforms/android-36/android.jar`）+ build-tools 36.0.0
  （`compileSdk 36` 是 `androidx.core:core:1.18.0` 的要求；`targetSdk` 也是 36）
- Gradle 9.9.4（仓库自带 wrapper `./gradlew`，首次运行会自动下载）
- Android Gradle Plugin 9.5.3（使用其内建 Kotlin 支持，当前内建 Kotlin 2.2.10，不需要另外装 kotlinc）
- 不需要 Android Studio

## 构建

```sh
# 1) 下载 Shizuku API（4 个 aar 的 classes.jar 放到 ./.shizuku，只需一次）
sh tools/get-shizuku-jars.sh

# 2) 配置 SDK 路径（local.properties 不入库）
echo "sdk.dir=$HOME/Android/Sdk" > local.properties

# 3) 构建
./gradlew assembleRelease    # 产物 build/outputs/apk/release/NotifMgr-release.apk
./gradlew exportRelease      # 再复制到项目根：./NotifMgr-release.apk 和 ./NotifMgr-v<版本>.apk
./gradlew assembleDebug      # 调试版（AGP 自带 debug 签名）
```

- 版本号仍然写在 `AndroidManifest.xml`（`android:versionCode` / `android:versionName`）；
  `minSdk 26` / `targetSdk 36` / `compileSdk 36` 写在 `build.gradle.kts`。
- UI 全部是原生 View（手写 Material 3 色板，`M3.of(ctx)` 唯一取色口）；Jetpack 依赖只有
  `androidx.core:core:1.18.0`（insets / WindowCompat）和 `androidx.swiperefreshlayout:swiperefreshlayout:1.2.0`（下拉刷新）。
  不要为了一个页面再引 Compose —— 之前「关于」页用 Compose 试过，APK 从 1 MB 涨到 9 MB，已回退。
- `build.gradle.kts` 直接把源码目录指到仓库根的 `src/`、`res/`、`AndroidManifest.xml`，
  没有搬目录结构。
- 在 ARM 设备上构建（Termux / proot）：AGP 默认从 Maven 下载的 aapt2 是 x86_64 二进制，跑不起来。
  把本机的 aarch64 aapt2 路径写进 `~/.gradle/gradle.properties`：

```properties
android.aapt2FromMavenOverride=/path/to/aapt2
```

  SDK 的 `build-tools/36.0.0` 要放齐 `aapt2` `aapt` `aidl` `zipalign` `dexdump` `split-select`
  和 `core-lambda-stubs.jar`、`source.properties`（`Pkg.Revision=36.0.0`），
  少一个 AGP 就报 `Installed Build Tools revision 36.0.0 is corrupted`。

## 旧的手工构建（已移除）

`build.sh` 已删除：现在靠 Gradle 解析 AndroidX 依赖（core / swiperefreshlayout），手工 kotlinc 拼不齐。

## 发布签名

调试版用 AGP 自带的 debug 签名，只能自测。Release 版用作者自备的签名（仓库外）。

Gradle 默认读仓库根旁边的 `../NotifMgr-signing/`：`notifmgr.jks` + `password.txt`（一行口令）。
**找不到签名材料时 `assembleRelease` 产出未签名包、`exportRelease` 直接报错失败**，不会退回 debug 签名
（避免误发一个 debug 签名的 Release）。可用环境变量覆盖：`NOTIFMGR_SIGNING_DIR`（材料目录）、
`KS_PASS` / `KS_KEY_PASS`（口令）、`KS_ALIAS`（默认 `notifmgr`）。

```sh
# 用现成签名出发布版，并复制到项目根 ./NotifMgr-release.apk
./gradlew exportRelease

# 检查签名（可选）
java -jar $SDK/build-tools/<版本>/lib/apksigner.jar verify --print-certs NotifMgr-release.apk
```

没有现成签名就自己生成（生成的 keystore 放到 `../NotifMgr-signing/`，口令写进 `password.txt`）：

```sh
keytool -genkeypair -v -keystore notifmgr.jks -alias notifmgr \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass '你的口令' -keypass '你的口令' \
  -dname "CN=你的名字, O=NotifMgr, C=CN"
```

**重要**：

- keystore 和口令一定要单独备份。丢了以后没法用同一签名发新版，用户只能卸载重装（数据全丢）。
- keystore 不要提交到仓库（`.gitignore` 已排除 `*.jks` / `*.keystore`），也不要发给别人。
- 换签名后旧版必须先卸载（签名不同不能覆盖安装），卸载会清空屏蔽规则等数据；
  数据备份与写回见 [高级说明](advanced.md#数据存放与备份)。

## 单元测试与 CI

```sh
./gradlew test           # 纯 JVM 单测（JUnit 4），用例在仓库根的 test/
```

- 测试源码目录是仓库根的 `test/`（不是默认的 `src/test`，因为主源码目录已经叫 `src/`），
  `build.gradle.kts` 的 `sourceSets["test"]` 已指过去。
- 单测依赖里多了一条 `org.json:json`：`android.jar` 里的 `org.json` 只是空桩，不加的话
  `Update.cleanNotes` 之类会抛 `RuntimeException: Stub!`。
- `.github/workflows/ci.yml`：push / PR 时跑 `testDebugUnitTest` + `detekt` + `assembleDebug`（`lintDebug` 只提示不挡）。
- `tools/get-shizuku-jars.sh` 里 pin 了 4 个 aar 的 SHA-256，下载后校验不过就退出。

## 静态检查（detekt）

```sh
./gradlew detekt            # 门禁：有 baseline 之外的新问题就失败（CI 同款）
./gradlew detektBaseline    # 有问题时重新生成 config/detekt/baseline.xml（会覆盖）
```

- 插件 `dev.detekt` **2.0.0-alpha.8**（detekt 2.0 还只有 alpha；1.23.x 的嵌入式 Kotlin 跑不了 JDK 25）。
  配置在 `config/detekt/detekt.yml`，baseline 在 `config/detekt/baseline.xml`。
- **只开结构膨胀类规则**：`LongMethod`（>120 行）、`LargeClass`（>600 行）、`TooManyFunctions`
  （文件/类 >30、object >40）、`LongParameterList`（函数 >8、构造 >10）、`CyclomaticComplexMethod`（>25）、
  `NestedBlockDepth`（>6）。代码风格（命名、缩进、注释、magic number…）一律不管。
- `buildUponDefaultConfig = false`：配置里没列出的规则就是不启用。detekt 2.0 把好几个门槛字段改了名
  （`threshold` → `allowedLines` / `allowedComplexity` / `allowedDepth` …），写错会被 config validation 拦下并列出可用字段。
- 只扫 `src/`（正式源码），不扫 `test/`。Gradle 跑在 JDK 25 上时 detekt 的 Kotlin 编译器不认 25，
  `build.gradle.kts` 里给 detekt 任务显式设了 `jvmTarget = "17"`。
- **baseline 冻结的是「现在已有」的 23 条**（`RunningActivity` / `SettingsActivity` 的 LargeClass、`MainActivity.onCreate`
  的 LongMethod 等）。规则是「只拦新增」：给 baseline 里已有问题的文件**再新增**一条同类问题不会红
  （baseline 按 `规则:文件:函数` 记），但新文件 / 新函数超限会直接失败。
- 想放宽/收紧门槛就改 `detekt.yml` 的 `allowed*`，然后 `./gradlew detektBaseline` 重新冻结；
  **别把 baseline 当成消警告的开关**，能顺手拆的函数就拆。

## 改版本号

`AndroidManifest.xml` 的 `android:versionCode` / `android:versionName`。
关于页的版本信息从系统读取，不用改代码。

## 安装到设备（调试用）

```sh
# adb shell 或 su
cp NotifMgr-release.apk /data/local/tmp/ && chmod 644 /data/local/tmp/NotifMgr-release.apk
pm install -r /data/local/tmp/NotifMgr-release.apk
```

- 覆盖安装或重装后，通知监听器常需要重新绑定：

```sh
# adb shell 或 su
cmd notification disallow_listener com.eta.notifmgr/com.eta.notifmgr.ListenerService
sleep 1
cmd notification allow_listener com.eta.notifmgr/com.eta.notifmgr.ListenerService
```

- 换签名 / 卸载重装后，要在 KernelSU / Magisk / APatch 里重新给本应用授予 root 权限，
  否则读取渠道的功能会失败。

## 目录结构

```
AndroidManifest.xml
AGENTS.md                    # 维护 / 修 bug 交接：构建、安装、数据源、踩过的坑
build.gradle.kts             # Gradle 构建脚本（AGP 9 + 内建 Kotlin）
settings.gradle.kts          # 仓库源（google / mavenCentral）
gradle.properties            # JVM 参数、AndroidX 开关
gradlew / gradle/            # Gradle wrapper（9.9.4）
local.properties             # sdk.dir（不入库，自己建）
src/com/eta/notifmgr/
  MainActivity.kt            # 通知列表（按应用）
  HistoryActivity.kt         # 消息页（历史通知，分批加载）
  PageScaffold.kt            # 一级页公共外壳（顶栏浮层 + 内容滚动 + 底部导航 + 可选下拉刷新）
  ChannelsActivity.kt        # 应用通知渠道
  RunningActivity.kt         # 正在运行的应用
  SettingsActivity.kt        # 设置（权限模式 / 状态自检 / 屏蔽规则 / 延时规则）
  SelfCheck.kt               # 状态自检
  AboutActivity.kt           # 关于（原生 View：身份区 + 权限说明弹窗 / 开源许可 / 源码 / 技术信息展开）
  LicenseActivity.kt         # 开源许可页（GPL-3.0 + 第三方组件 + 协议正文，正文来自 res/raw/gpl3.txt）
  ListenerService.kt         # 通知监听
  Actions.kt                 # 关闭 / 延时 / 屏蔽 对话框
  Running.kt                 # 运行中应用数据读取（shell 调用）
  RunningParse.kt            # 运行页 dumpsys 文本解析（纯函数，有单测）
  HistoryFile.kt             # history.json 文件层（原子写 \/ 读 \/ 坏文件备份，有单测）
  PageState.kt               # 一级页小状态（滚动位置 \/ 搜索词）
  Channels.kt                # 渠道 & 应用信息
  Sh.kt                      # 权限模式的配置与状态（mode / trySetMode / status）
  priv/PrivShell.kt          # ExecResult + PrivShell 接口（exec / probe）
  priv/NormalShell.kt        # 普通模式：exec 明确失败
  priv/RootShell.kt          # su 子进程
  priv/ShizukuShell.kt       # Shizuku 远程 newProcess
  priv/Privilege.kt          # 工厂：按当前模式返回实现
  Hidden.kt                  # 屏蔽规则
  Snoozed.kt                 # 延时规则
  CapState.kt                # 接管收起状态（纯函数状态机 + capstate prefs 持久化）
  LogSink.kt                 # 日志落盘（内存缓冲 + log-sink 单线程，listener.log / diag.log 共用）
  Diag.kt                    # 操作日志（写走 LogSink）
  LogExport.kt               # 日志导出
  Str.kt                     # 全局文案解析（Str.s(R.string.x, args) / Str.q(R.plurals.x, n, args)）
  NotifApp.kt                # Application：只做 Str.init(this)
  M3.kt / Theme.kt           # Material 3 色板（含玻璃三色 token）与主题偏好
  Tags.kt                    # 非主题语义色（tag 基色 + 前景/淡底派生）
  Typo.kt                    # 字号 / 间距 token
  Ui.kt                      # Ui 基础层（dp / tint / blend / 圆角 / 文本 / 玻璃）
  UiControls.kt              # Ui 组件层（按钮 / 卡片 / 顶栏 / 开关 / 输入框）
  UiDialog.kt                # Ui 弹窗层（对话框 / 菜单 / 窗口）
res/values/strings.xml       # 字符串资源：英文（默认语言）
res/values-zh/strings.xml    # 字符串资源：中文（简体）
res/xml/locales_config.xml   # Android 13+ 按应用语言（中文 / English）
config/detekt/detekt.yml      # detekt 规则（只开复杂度/大文件类）
config/detekt/baseline.xml    # 现存问题冻结（只拦新增）
docs/                        # 文档与截图
test/com/eta/notifmgr/       # 单元测试（JUnit 4）
.github/workflows/ci.yml     # CI：单测 + assembleDebug
tools/get-shizuku-jars.sh    # 下载 Shizuku API（固定 SHA-256）
```

## 文档约定

- `README.md` 面向首次访问者：用途、功能、安装、权限差异、已知限制。控制在一两屏。
- `docs/usage.md`：操作与权限说明（用户视角）。
- `docs/compatibility.md`：兼容性结论，区分「已实测 / 理论可行 / 需用户验证」。
- `docs/advanced.md`：原理、命令、ROM 差异、通知类型过滤、备份与回滚。
- `docs/development.md`：构建、签名、目录结构。
- 命令与代码只放进 advanced / development，并标明执行环境和风险。

## 目录

- [README](../README.md)
- [使用说明](usage.md)
- [兼容性说明](compatibility.md)
- [高级说明与排障](advanced.md)
