# 通知管理 · NotifMgr

开源的 Android 通知管理工具：按应用查看正在显示的通知，**关闭、按类型延时或隐藏**指定通知，
另有「正在运行的应用」页（进程 / 服务 / 内存）。不收集数据；仅「检查更新」时访问 GitHub API。

[![License](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)
![minSdk](https://img.shields.io/badge/minSdk-26%20(Android%208.0)-3ddc84.svg)
![Kotlin](https://img.shields.io/badge/Kotlin-2.2.10-7f52ff.svg)

## Features

- **通知列表**：按应用分组显示正在显示的通知，标出条数、类别数与类型（横幅 / 响铃 / 静默 / 其他 / 已隐藏）。
- **通知类别**：点进应用查看全部类别与「允许通知」状态；点类别展开当前通知。
- **关闭当前通知**：撤销这一条；系统常驻通知无法撤销时会如实提示。
- **按类型延时**：整类通知一起延时，之后同类型新通知也自动延时，到期恢复；可随时取消。
- **隐藏此类通知**：本机记住规则，同类型通知到达即被收起；规则可查看、恢复。
- **历史通知**：收到过的通知在本机留一份记录（从通知栏划掉或清除后仍可回看），顶栏图标一键打开。
  同一条通知（同应用 + 同类别 + 同标题）只占一个条目，点开看它每次的内容变化；卡片是液态玻璃底。
  支持按时间筛选（现在 / 1-24 小时前 / 昨天）与时间正序倒序，点条目或「打开应用」可跳到目标应用。
  最多 200 条通知、每条 30 次变化，可清空。只存本机，不上传，也不进导出的诊断日志。
- **接管通知**：把通知栏里的通知「收进本应用」——到达后立刻撤销并记入历史，通知栏只留一条聚合常驻通知
  （InboxStyle 汇总最近 5 条）。常驻通知、本应用自己的通知不接管，可设白名单放行；开启时会顺手清一遍
  已经堆着的通知。注意：声音 / 振动 / 横幅已经发生，撤销只能去掉通知栏里的残留。
- **正在运行的应用**：内存占用、状态统计（前台 / 可见 / 服务 / 常驻 / 缓存）、搜索、过滤，
  可查看进程与服务，并强制停止应用或结束进程（均有二次确认）。
- **状态自检与日志导出**：一键自检授权与连接状态；导出排查用日志，不含通知标题和正文。
- **Material 3**：跟随系统动态取色。

## 📱 截图

> 以下是**界面示意图**（应用名与数据均为示例，不是真机截图，不含任何个人数据）。

| 通知列表 | 应用通知类别 | 正在运行的应用 | 关于 |
|:---:|:---:|:---:|:---:|
| ![通知列表](docs/screenshots/01-notification-list.png) | ![通知类别](docs/screenshots/02-notification-channels.png) | ![正在运行](docs/screenshots/03-running-apps.png) | ![关于](docs/screenshots/04-about.png) |

## 环境要求

### 必需

- Android 8.0（API 26）或更高
- 系统「通知使用权」

### 权限方式

| 模式 | 能做什么 | 需要什么 |
|---|---|---|
| 普通（通知使用权） | 查看、关闭、延时、隐藏通知 | 系统「通知使用权」 |
| Shizuku | 以上全部 + 读通知总开关与全部类别 + 正在运行的应用 | 安装并启动 [Shizuku](https://github.com/RikkaApps/Shizuku) 并授权 |
| Root | 同 Shizuku | KernelSU / Magisk / APatch 给本应用授权 |

普通模式读不到从未推送过的类别，也无法查看正在运行的应用。权限方式可随时在「设置 → 权限方式」里切换（首次启动也会让你选一次）。

## 安装

到 [Releases](../../releases) 下载 APK 安装。首次启动会弹窗选择权限方式。

### 方式 A：普通（无需 Root）

在 系统设置 → 通知与状态栏 → 通知使用权 → 打开「通知管理器」。
部分系统需先在应用信息右上角 ⋮ 打开「允许受限制的设置」。

### 方式 B：Shizuku（非 Root 增强）

1. 安装并启动 [Shizuku](https://github.com/RikkaApps/Shizuku/releases)（Android 11+ 可用无线调试启动）。
2. 回到本应用，在「设置 → 权限方式」选 `Shizuku`，在 Shizuku 授权弹窗里允许。

### 方式 C：Root

用 KernelSU / Magisk / APatch 给本应用授权 su，在「设置 → 权限方式」选 `Root`（能力与 Shizuku 相同）。

## 已知限制

- 系统常驻通知 / 前台服务通知无法被关闭（系统限制）。
- 已关闭的通知无法恢复，只能等应用重新推送；恢复隐藏规则也不会让旧通知回来。
- 应用不修改任何通知类别设置（开关、重要度、锁屏、铃声），那些仍在系统设置页里改。
- 规则只保存在本机；可在「设置 → 规则」里导出 / 导入 JSON 备份。
- 部分系统会在夜间清理后台（已实测 Honor / MagicOS），被清理期间收不到通知；
  再次打开应用会自动重连（需 Shizuku 或 Root）。
- 普通模式能做的有限；完整能力需要 Shizuku 或 Root。

## 文档

| 文档 | 内容 |
|---|---|
| [使用说明](docs/usage.md) | 每个界面、每个动作怎么用，三种权限差异 |
| [兼容性说明](docs/compatibility.md) | 已实测 / 理论可行 / 需用户验证的结论，其他 ROM 反馈清单 |
| [高级说明与排障](docs/advanced.md) | 原理、系统命令、类型过滤、掉线重连、备份与恢复 |
| [开发与构建](docs/development.md) | 构建、单元测试、发布签名、目录结构 |

## Support

用着还行就点个 ⭐，或到 [Issues](../../issues) 反馈问题（附「设置 → 常用操作 → 导出诊断日志」的文件最有帮助）。

## Credits

- [Shizuku](https://github.com/RikkaApps/Shizuku) / [Shizuku-API](https://github.com/RikkaApps/Shizuku-API)（MIT）
- [Running Services Monitor](https://github.com/biplobsd/running_services_monitor)——「正在运行的应用」的灵感来源

## Contributors

欢迎 PR 与 Issue。

## Disclaimer

本应用仅用于管理本机通知与查看本机运行状态，不上传数据。
联网只有「检查更新」一处（访问 api.github.com 读最新版本，可在设置里关闭自动检查）。
关闭或延时通知只影响本机显示，不改变应用本身行为。

## License

[GPL-3.0](LICENSE)
