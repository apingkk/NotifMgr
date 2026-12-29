# 开发与构建

面向想自己编译、改代码或维护的人。日常使用不需要看这一篇。

## 环境要求

- JDK 17+
- Android SDK：platform 36 + build-tools（aapt2 / zipalign / d8 / apksigner）
- kotlinc 2.x
- 不需要 Gradle，也不需要 Android Studio

## 构建

```sh
# 1) 下载 Shizuku API（4 个 aar 的 classes.jar 放到 ./.shizuku，只需一次）
sh tools/get-shizuku-jars.sh

# 2) 构建调试版
SDK=~/Android/Sdk KOTLIN=~/kotlinc SHIZUKU=./.shizuku sh build.sh
# 产物：./NotifMgr-debug.apk
```

`build.sh` 会自动探测常见路径；也可以用环境变量指定：
`SDK` `AJ` `TOOLS` `D8` `SIGNER` `KOTLIN` `SHIZUKU` `KS` `KS_PASS` `KS_KEY_PASS` `KS_ALIAS` `OUT`。

构建流程：aapt2 compile → aapt2 link → javac（R.java）→ kotlinc（`-jvm-target 1.8`）→
d8（含 kotlin-stdlib 与 Shizuku classes.jar）→ zipalign → apksigner（v1 / v2 / v3）。

d8 可能提示 kotlin metadata 版本警告，退出码为 0，可忽略。

## 发布签名

调试版默认用 `debug.keystore`，只能自测。Release 版用作者自备的签名。
想让用户能覆盖升级，就生成自己的 keystore：

```sh
# 1) 生成 keystore（JDK 9+ 默认 PKCS12，-storepass 和 -keypass 必须相同）
keytool -genkeypair -v -keystore notifmgr.jks -alias notifmgr \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass '你的口令' -keypass '你的口令' \
  -dname "CN=你的名字, O=NotifMgr, C=CN"

# 2) 用这个 keystore 构建
KS=./notifmgr.jks KS_PASS='你的口令' KS_KEY_PASS='你的口令' KS_ALIAS=notifmgr \
  OUT=NotifMgr-release.apk sh build.sh

# 3) 检查签名（可选）
java -jar $SDK/build-tools/<版本>/lib/apksigner.jar verify --print-certs NotifMgr-release.apk
```

**重要**：

- keystore 和口令一定要单独备份。丢了以后没法用同一签名发新版，用户只能卸载重装（数据全丢）。
- keystore 不要提交到仓库（`.gitignore` 已排除 `*.jks` / `*.keystore`），也不要发给别人。
- 换签名后旧版必须先卸载（签名不同不能覆盖安装），卸载会清空隐藏规则等数据；
  数据备份与写回见 [高级说明](advanced.md#数据存放与备份)。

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
  否则读取类别的功能会失败。

## 目录结构

```
AndroidManifest.xml
AGENTS.md                    # 维护 / 修 bug 交接：构建、安装、数据源、踩过的坑
build.sh                     # 手动构建脚本
src/com/eta/notifmgr/
  MainActivity.kt            # 通知列表（按应用）
  ChannelsActivity.kt        # 应用通知类别
  RunningActivity.kt         # 正在运行的应用
  SettingsActivity.kt        # 设置（权限方式 / 状态自检 / 已隐藏 / 已延时）
  SelfCheck.kt               # 状态自检
  AboutActivity.kt           # 关于
  ListenerService.kt         # 通知监听
  Actions.kt                 # 关闭 / 延时 / 隐藏 对话框
  Running.kt                 # 运行中应用数据读取
  Channels.kt                # 类别 & 应用信息
  Sh.kt                      # 三种权限方式执行 shell
  Hidden.kt                  # 隐藏规则
  Snoozed.kt                 # 延时规则
  Diag.kt                    # 操作日志
  LogExport.kt               # 日志导出
  M3.kt / Ui.kt              # Material 3 配色与控件
res/                         # 图标与字符串
docs/                        # 文档与截图
tools/make_screens.py        # 生成界面示意图（Pillow）
tools/get-shizuku-jars.sh    # 下载 Shizuku API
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
