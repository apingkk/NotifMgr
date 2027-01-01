# 通知管理 · NotifMgr

**简体中文** | [English](README.en.md)

开源的 Android 通知管理工具：按应用查看通知，关闭、按渠道延时或屏蔽；也能把通知收进本应用，保留通知记录。

支持普通 / Shizuku / Root 三种权限模式；无需 Root 也能使用基础功能。Android 8.0+，中英双语界面。
不收集数据，仅在「检查更新」时访问 GitHub API；关闭或延时只影响本机显示，不改变应用本身行为。

[![License](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)
![minSdk](https://img.shields.io/badge/minSdk-26%20(Android%208.0)-3ddc84.svg)

## 截图

实机截图（示例数据，不含个人信息）。

| 消息（通知记录） | 应用 | 通知渠道 |
|:---:|:---:|:---:|
| ![消息](docs/screenshots/01-messages.jpg) | ![应用](docs/screenshots/02-apps.jpg) | ![通知渠道](docs/screenshots/03-channels.jpg) |
| **正在运行**（二级页） | **设置** | **菜单** |
| ![正在运行](docs/screenshots/04-running.jpg) | ![设置](docs/screenshots/05-settings.jpg) | ![菜单](docs/screenshots/06-menu.jpg) |

## 功能

- **通知管理**：按应用查看当前通知与通知渠道，支持应用分身；可关闭当前通知、按渠道延时或本机屏蔽。
- **通知记录**：收到的通知保存在本机，支持按时间筛选和搜索；48 小时后自动移入回收站（保留 3 / 7 / 30 天）。
- **接管通知**：开启后，通知到达即收进本应用，通知栏只留一条汇总通知；可按应用或渠道放行。
- **权限与后台**：首次启动提供权限引导；支持后台常驻、状态自检和诊断日志导出（不含通知正文）。
- **正在运行**：查看应用、进程、服务和内存占用，可结束进程或强制停止应用（需要 Root / Shizuku）。
- **外观与语言**：Material 3 动态取色；中英双语，跟随系统语言（Android 13+ 可按应用单独设置）。

## 开始使用

从 [Releases](https://github.com/Apingkk/NotifMgr/releases) 下载并安装 APK，首次启动选择权限模式，再按应用内「权限引导」完成授权。部分系统需要先在应用信息里打开「允许受限制的设置」。

- **普通**：只需系统「通知使用权」；可查看、关闭、延时、屏蔽通知。
- **Shizuku**：安装并启动 [Shizuku](https://github.com/RikkaApps/Shizuku) 并授权；额外读取通知总开关、全部渠道和运行中应用。
- **Root**：能力同 Shizuku；用 KernelSU / Magisk / APatch 授权 su。

普通模式读不到从未推送过的渠道，也看不了「运行中」。模式可随时在「设置 → 权限模式」切换。

> Release 包固定使用同一签名证书，SHA-256：`4474c0d188e79546755330fcba21b76fdb22d6016a9223e34d5e170bad12a384`；校验方法见[开发与构建](docs/development.md)。

## 已知限制

- 系统常驻 / 前台服务通知无法关闭，只能收起；常驻通知 24 小时后自动放回。
- 已关闭的通知无法找回；取消屏蔽规则也不会恢复旧通知。
- 本应用不修改系统通知渠道设置（开关、重要度、锁屏、铃声）。
- 规则只保存在本机；可在「回收站 → 屏蔽规则 / 延时规则」导出或导入。
- 部分系统会在夜间清理后台（已实测 Honor / MagicOS），期间收不到通知；再次打开会自动重连（需 Shizuku 或 Root）。

## 文档

[使用说明](docs/usage.md) · [兼容性说明](docs/compatibility.md) · [高级说明与排障](docs/advanced.md) · [开发与构建](docs/development.md)

## 反馈与致谢

反馈请附「设置 → 常用操作 → 导出诊断日志」；日志不含通知标题和正文。

- [Shizuku](https://github.com/RikkaApps/Shizuku) / [Shizuku-API](https://github.com/RikkaApps/Shizuku-API)（MIT）
- 运行中页面的灵感来自 [Running Services Monitor](https://github.com/biplobsd/running_services_monitor)

欢迎 Star、Issue 和 PR。

## 许可

[GPL-3.0](LICENSE)
