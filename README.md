# 通知管理 · NotifMgr

开源的 Android 通知管理工具：按应用查看正在显示的通知，**关闭、按类型延时或隐藏**指定通知，
另有「正在运行的应用」页（进程 / 服务 / 内存）。

不联网、不收集数据。最低支持 Android 8.0。

[![License](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)
![minSdk](https://img.shields.io/badge/minSdk-26%20(Android%208.0)-3ddc84.svg)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5.0-7f52ff.svg)

## 截图

> 以下是**界面示意图**（应用名与数据均为示例，不是真机截图，不含任何个人数据）。

| 通知列表 | 应用通知类别 | 正在运行的应用 | 关于 |
|:---:|:---:|:---:|:---:|
| ![通知列表](docs/screenshots/01-notification-list.png) | ![通知类别](docs/screenshots/02-notification-channels.png) | ![正在运行](docs/screenshots/03-running-apps.png) | ![关于](docs/screenshots/04-about.png) |

## 功能

**通知管理**

- 主页按应用列出正在显示的通知，标出条数、类别数和类型（横幅 / 响铃 / 静默 / 其他 / 已隐藏）。
- 点进应用查看全部通知类别与「允许通知」状态；点类别展开当前通知，对任意一条可以：
  - **关闭当前通知**：撤销这一条；
  - **延时此类型**：整类通知一起延时，之后同类型新通知也会自动延时，到期恢复
    （15 分钟 / 1 小时 / 4 小时 / 明天 9 点 / 1 天 / 7 天 / 30 天 / 永久）；
  - **隐藏此类**：本机记住规则，以后同类型通知到达即被收起，可随时恢复规则。
- 系统自带的常驻通知（如代理软件的状态栏通知）无法被关闭，应用会如实提示，
  并给出打开系统类别设置或强行停止该应用的入口。
- 应用不会修改任何通知类别设置（开关、重要度、锁屏、铃声），那些仍由系统设置页管理。
- 可以查看、恢复「已隐藏的通知」和「已延时的通知类型」。

**正在运行的应用**

- 查看内存占用、按状态（前台 / 可见 / 服务 / 常驻 / 缓存）过滤、搜索应用。
- 点开应用看它的进程与服务，可强制停止应用或结束单个进程（都有二次确认）。
- 内存可按 RSS / PSS 两种口径显示。

**其他**

- 状态自检：检查授权、连接、类别读取是否正常。
- 导出日志：生成一份排查用的文本，**不含通知标题和正文**，可一键分享。

## 权限差异

首次启动会选一种权限方式，之后可随时在顶栏切换。

| 模式 | 能做什么 | 需要什么 |
|---|---|---|
| 普通（通知使用权） | 查看、关闭、延时、隐藏通知 | 系统「通知使用权」 |
| Shizuku | 以上全部 + 读通知总开关和全部类别 + 正在运行的应用 | 安装并启动 [Shizuku](https://github.com/RikkaApps/Shizuku) 并授权 |
| Root | 同 Shizuku | KernelSU / Magisk / APatch 给本应用授权 |

**安装**：到 [Releases](../../releases) 下载 APK 安装；然后到
系统设置 → 通知与状态栏 → 通知使用权 → 打开「通知管理器」。
部分系统需要先在应用信息右上角 ⋮ 打开「允许受限制的设置」。
详细操作见 [使用说明](docs/usage.md)。

## 已知限制

- 系统常驻通知 / 前台服务通知无法被关闭（系统限制）。
- **已关闭的通知无法恢复**，只能等应用重新推送；恢复隐藏规则也不会让旧通知回来。
- 普通模式读不到从未推送过的类别，也无法查看正在运行的应用。
- 隐藏规则只保存在本机，暂不支持导入导出。
- 部分系统会在夜间清理后台（已实测 Honor / MagicOS）。被清理期间收不到通知；
  再次打开应用会自动重连（需要 Shizuku 或 Root）。详见 [兼容性说明](docs/compatibility.md)。

## 文档

- [使用说明](docs/usage.md) —— 每个界面、每个动作怎么用，三种权限方式
- [兼容性说明](docs/compatibility.md) —— 哪些已实测、哪些待验证、其他 ROM 的反馈清单
- [高级说明与排障](docs/advanced.md) —— 原理、系统命令、类型过滤、掉线重连、备份与恢复
- [开发与构建](docs/development.md) —— 不需要 Gradle 的构建方式、发布签名、目录结构

## 致谢

- [Shizuku](https://github.com/RikkaApps/Shizuku) / [Shizuku-API](https://github.com/RikkaApps/Shizuku-API)（MIT）
- [Running Services Monitor](https://github.com/biplobsd/running_services_monitor)——「正在运行的应用」的灵感来源

## 许可

[GPL-3.0](LICENSE)
