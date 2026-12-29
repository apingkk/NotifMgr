# 高级说明与排障

面向想搞清原理、或遇到问题要自己动手的人。包含命令、文件路径和系统内部细节。

> 下文命令按执行环境标注：
> - **adb shell**：电脑上连接手机后执行（Android 11+ 可直接 `adb shell cmd …`）。
> - **su**：手机上的终端应用（Termux / MT 管理等）里先 `su` 再执行。
> - **Termux**：手机终端里直接执行，不需要 root。
>
> 涉及修改系统文件的命令都有风险，操作前先备份，见每节提示。

## 通知监听机制

- 应用使用 `NotificationListenerService` 接收「正在显示的通知」，同时拿到 `RankingMap`
  （通知重要度），用来区分 横幅 / 响铃 / 静默。
- 关闭当前通知：调用系统的撤销接口，**系统不返回回执**。所以撤销后等约 350 ms，
  再查一次当前活跃通知里这条 key 是否还在；还在即视为系统拒绝（常驻通知 / 前台服务通知）。
- 隐藏此类：规则存在本机的 `hidden` 配置（键为 `包名|渠道ID`），监听器收到同渠道通知立刻撤销，
  并累加命中次数 / 最近命中时间。规则记录同时保存创建时间、命中次数、渠道名等信息。
- 延时此类型：规则存在本机的 `snooze` 配置（键为 `r:包名|渠道ID`），记录到期时间、创建时间、
  命中次数、渠道名和当时被延时的通知标识。监听器收到同类型新通知时按剩余时间再次延时；
  到期自动失效。取消时对记录的每条通知做一次极短延时，让其立刻到期回到通知栏（不需要 root）。
- 本应用**只调用撤销与延时接口**，不修改任何渠道设置，也没有「恢复渠道原始值」逻辑。

## 类别读取

- 类别全集和「允许通知」总开关来自 `dumpsys notification --noredact`，需要 Root 或 Shizuku。
- 总开关关闭的判定：对应应用块里 `importance=NONE`。只解析主用户（uid < 100000）的应用。
- 普通模式下只能显示「收到过通知的类别」。

## 通知类型过滤（Android 15+）

系统会给每个监听器记录允许接收的通知类型，存在 `/data/system/notification_policy.xml`
（ABX 二进制格式）。片段形如：

```xml
<request_listeners>
  <listener component="com.eta.notifmgr/com.eta.notifmgr.ListenerService" ...>
    <allowed types="15" />
  </listener>
</request_listeners>
```

`types` 位含义：对话 1 / 提醒 2 / 静默 4 / 常驻 8，`15` 表示全类型。

- 本应用在服务声明里声明了默认类型
  （`android.service.notification.default_filter_types` = 对话|提醒|静默|常驻），
  **全新安装**后首次绑定就拿到 15。
- 如果手机里以前装过旧版本、被系统记成只看「对话 + 提醒」，卸载重装一次即可刷新。
- `cmd notification allow_listener / disallow_listener` 不会改这个值。
- 查看当前值：

```sh
# su（或 adb shell 后 su）
abx2xml /data/system/notification_policy.xml /dev/stdout 2>/dev/null \
  | grep -A2 'listener component="com.eta.notifmgr/'
```

Honor 的「通知使用权」页没有类型过滤 UI，其他 ROM 可能不同。

### 高风险：手工改 `notification_policy.xml`

**影响**：写错格式或写坏文件可能导致监听器授权状态异常，甚至影响通知系统配置。
**备份**（adb shell，需 root）：

```sh
cp -a /data/system/notification_policy.xml /data/local/tmp/notification_policy.xml.bak
```

**改法**（su）：把 `types="N"` 改成 `types="15"`，再转回 ABX 并保持原权限属主。
**恢复**：把备份文件复制回原位置，或直接卸载重装本应用、在系统里重新开启「通知使用权」。
除非状态自检显示不是 15，否则不建议手工改。

## 监听器掉线（过夜后显示未连接）

已实测原因：Honor / MagicOS 的夜间「睡眠清理」（系统日志里的 `PowerGenie sleep clean`）
杀掉本应用进程，监听器绑定随之消失，期间收不到通知。

- 应用内没有前台服务，不做常驻保活，只能靠系统设置放行。
- **有效重连**：重新启用一次监听器（Root / Shizuku 模式会自动执行；也可手动）：

```sh
# adb shell 或 su
cmd notification disallow_listener com.eta.notifmgr/com.eta.notifmgr.ListenerService
sleep 1
cmd notification allow_listener com.eta.notifmgr/com.eta.notifmgr.ListenerService
```

已授权状态下单独再执行一次 `allow_listener` 也会重新绑定（约 1 秒内回到活跃列表）。

- 应用内调用的 `requestRebind()` **不生效**：系统在监听器没被禁用时会直接跳过。
- 普通模式无法自动重连，只能去系统「通知使用权」页把开关关掉再打开一次。
- 减少被清理：系统「应用启动管理」关闭自动管理、允许自启动 / 关联启动 / 后台活动；
  电池设为不限制；最近任务锁定。

## 数据存放与备份

应用数据在 `/data/user/0/com.eta.notifmgr/`：

| 位置 | 内容 |
|---|---|
| `shared_prefs/cfg.xml` | 设置（权限方式、内存口径等） |
| `shared_prefs/hidden.xml` | 隐藏规则（含创建时间 / 命中次数等） |
| `shared_prefs/snooze.xml` | 延时规则 |
| `files/listener.log` | 监听器日志（连接、收到、移除） |
| `files/diag.log` | 操作日志（动作、结果、错误，不含通知标题正文） |

### 高风险：备份与恢复配置

**影响**：卸载、换签名重装会清空以上数据。备份 / 写回需要 root，写回时属主和 SELinux 上下文不对会导致读取失败。

*备份*（su）：

```sh
cp -a /data/user/0/com.eta.notifmgr/shared_prefs /data/local/tmp/notifmgr_prefs_bak
```

*写回*（su，先卸载重装再写回；用 `ls -Z` 查看该目录原本的上下文）：

```sh
cp /data/local/tmp/notifmgr_prefs_bak/*.xml /data/user/0/com.eta.notifmgr/shared_prefs/
UID=$(stat -c %u /data/user/0/com.eta.notifmgr)
chown -R $UID:$UID /data/user/0/com.eta.notifmgr/shared_prefs
chmod 660 /data/user/0/com.eta.notifmgr/shared_prefs/*.xml
chcon -R --reference=/data/user/0/com.eta.notifmgr/files /data/user/0/com.eta.notifmgr/shared_prefs
```

**恢复**：删掉写回的文件、重装应用即回到初始状态（规则全丢）。

### 读日志（su）

不同终端所在的挂载命名空间可能看不到应用私有目录，用 `/proc/1/root` 前缀：

```sh
tail -n 50 /proc/1/root/data/user/0/com.eta.notifmgr/files/diag.log
tail -n 50 /proc/1/root/data/user/0/com.eta.notifmgr/files/listener.log
```

## 排障命令

```sh
# 监听器是否在活跃列表 / 是否被授权（su 或 adb shell）
dumpsys notification | sed -n '/Live notification listeners/,/Snoozed/p'
settings get secure enabled_notification_listeners

# 监听器绑定记录
dumpsys activity services com.eta.notifmgr

# 系统日志里与本应用相关的行（su 或 adb shell）
logcat -d -t 4000 -s NotificationService:V NotificationListeners:V ManagedServices:V | grep -i notifmgr

# 检查授权类型（等价于设置里的状态自检）
abx2xml /data/system/notification_policy.xml /dev/stdout 2>/dev/null \
  | grep -A2 'listener component="com.eta.notifmgr/' | grep -o 'types="[0-9]*"'
```

注意：部分系统（已实测 Honor）不保留本应用自定义的 logcat tag，`logcat -s NotifMgr:V` 恒为空，
看 `diag.log` / `listener.log` 更可靠。

## 测试通知与延时

- 测试通知要由应用自己发出（系统命令发出的不会进入监听器）；Android 13+ 需先授予「通知」权限。
- Android 上的 `snoozeNotification` 对时长没有上限（实测 3.6 亿毫秒即 10 年也被接受）。
- 想用命令验证延时（su）：

```sh
cmd notification snooze --for 60000 '<通知key>'   # 延时 60 秒
cmd notification unsnooze '<通知key>'             # 立刻拉回
```

⚠ `cmd notification snooze` 对同一应用的多条通知可能一起延时，测完记得全部撤回。

## 联网与隐私

- 只有「检查更新」会联网：GET `api.github.com/repos/Apingkk/NotifMgr/releases/latest`，
  不带任何本机数据（User-Agent 里只有应用版本号）。
- 默认每天最多自动检查一次，可在 设置 → 关于 → 自动检查更新 关闭；关掉后完全不联网。
- 不包含统计与第三方 SDK。
- 日志导出只写设备信息、自检结果、规则摘要和日志；通知标题与正文不写入，
  通知内部标识里可能含内容的部分打码。

## 目录

- [README](../README.md)
- [使用说明](usage.md)
- [兼容性说明](compatibility.md)
- [开发与构建](development.md)
