# 开发与构建

面向想自己编译、改代码或维护的人。日常使用不需要看这一篇。

## 环境要求

- JDK 17+
- Android SDK：platform 37.1（`platforms/android-37.1/android.jar`）+ build-tools 36.0.0
  （`compileSdk 37.1` 是 Jetpack Compose 1.13 / core 1.19 的要求；`targetSdk` 仍是 36）
- Gradle 9.9.4（仓库自带 wrapper `./gradlew`，首次运行会自动下载）
- Android Gradle Plugin 9.5.3（使用其内建 Kotlin 支持，不需要另外装 kotlinc；Kotlin 版本由 Compose 插件声明对齐，当前 2.5.0）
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
  `minSdk 26` / `targetSdk 36` / `compileSdk 37.1` 写在 `build.gradle.kts`。
- Compose：`buildFeatures { compose = true }`，插件 `org.jetbrains.kotlin.plugin.compose` 版本必须
  跟 AGP 内建 Kotlin 一致（`build.gradle.kts` 里声明为 2.5.0，Gradle 会自动把 KGP 对齐到同一版本），改版本时这两处要一起改；依赖用 `androidx.compose:compose-bom:2026.12.00`。
  目前只有「关于」页（`AboutActivity`）用 Compose，其余页面仍是原生 View。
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

`build.sh` 已删除：源码里出现 Compose 之后，不依赖 Gradle 的手工构建拿不到 Compose 的运行库。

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
- 换签名后旧版必须先卸载（签名不同不能覆盖安装），卸载会清空隐藏规则等数据；
  数据备份与写回见 [高级说明](advanced.md#数据存放与备份)。

## 单元测试与 CI

```sh
./gradlew test           # 纯 JVM 单测（JUnit 4），用例在仓库根的 test/
```

- 测试源码目录是仓库根的 `test/`（不是默认的 `src/test`，因为主源码目录已经叫 `src/`），
  `build.gradle.kts` 的 `sourceSets["test"]` 已指过去。
- 单测依赖里多了一条 `org.json:json`：`android.jar` 里的 `org.json` 只是空桩，不加的话
  `Update.cleanNotes` 之类会抛 `RuntimeException: Stub!`。
- `.github/workflows/ci.yml`：push / PR 时跑 `testDebugUnitTest` + `assembleDebug`。
- `tools/get-shizuku-jars.sh` 里 pin 了 4 个 aar 的 SHA-256，下载后校验不过就退出。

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
  ChannelsActivity.kt        # 应用通知渠道
  RunningActivity.kt         # 正在运行的应用
  SettingsActivity.kt        # 设置（权限方式 / 状态自检 / 已隐藏 / 已延时）
  SelfCheck.kt               # 状态自检
  AboutActivity.kt           # 关于（Compose Material 3）
  ListenerService.kt         # 通知监听
  Actions.kt                 # 关闭 / 延时 / 隐藏 对话框
  Running.kt                 # 运行中应用数据读取
  Channels.kt                # 渠道 & 应用信息
  Sh.kt                      # 权限方式的配置与状态（mode / trySetMode / status）
  priv/PrivShell.kt          # ExecResult + PrivShell 接口（exec / probe）
  priv/NormalShell.kt        # 普通模式：exec 明确失败
  priv/RootShell.kt          # su 子进程
  priv/ShizukuShell.kt       # Shizuku 远程 newProcess
  priv/Privilege.kt          # 工厂：按当前模式返回实现
  Hidden.kt                  # 隐藏规则
  Snoozed.kt                 # 延时规则
  CapState.kt                # 接管收纳状态（纯函数状态机 + capstate prefs 持久化）
  LogSink.kt                 # 日志落盘（内存缓冲 + log-sink 单线程，listener.log / diag.log 共用）
  Diag.kt                    # 操作日志（写走 LogSink）
  LogExport.kt               # 日志导出
  M3.kt / Ui.kt              # Material 3 配色与原生 View 控件
  ComposeUi.kt               # Compose 侧公共层（M3 色板 → MaterialTheme）
res/                         # 图标与字符串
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
