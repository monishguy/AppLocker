# 最近任务缩略图泄露：第三方应用锁能做到什么？（真机实测）

- 文档路径：`E:\Project\AppLocker\docs\research\recents-thumbnail.md`
- 调研/实测日期：2026-11-29（设备时钟）
- 设备：Redmi 22041216C / Android 17（SDK 37）/ 已 root（Magisk：`su -c` 返回 `uid=0 context=u:r:magisk:s0`）
- 系统桌面：Pixel Launcher（`com.google.android.apps.nexuslauncher`，Overview 组件 `com.android.quickstep.RecentsActivity`）
- 被测工作应用：DeepSeek 官方 App `com.deepseek.chat`（已加入应用锁；解锁 PIN `921019`）
  - 说明：早期用豆包走过一次流程后按调度要求停止，本文所有引用证据均来自 DeepSeek；未再操作豆包。
- 实验约束（遵守）：未修改 app 源码；未卸载/清数据；未重启设备；未执行框架软重启（`cmd activity restart`，调度明确禁止）；只操作 DeepSeek 的 task/快照，未动其它应用快照。
- 截图/临时文件：`E:\Project\AppLocker\build\`（本文引用的 PNG/JPG 均在其中）
- 可信度口径：**实测**=本机命令+截图证据；**文档/社区**=一手/权威二手资料；**推断**=未实测、由 AOSP 代码结构推得；**未确认**=无证据。

---

## 0. 结论速览（先看这张表）

| # | 方案 | 需要 root/模块 | 效果 | 代价 | 可信度 |
|---|------|----------------|------|------|--------|
| 1 | 第三方应用锁在运行期阻止「别家应用」生成缩略图（无 root） | 不需要 | **不能** | — | 实测（本机无可用 API/开关） |
| 2 | root：退出被锁应用后 `cmd activity stack remove <taskId>`（销毁其最近任务） | root（adb shell 本身即可执行） | **能**：卡片整条消失，快照文件自动删除 | 该 task 被销毁、进程通常被杀、下次冷启动、未保存状态丢失；后台播放/上传可能中断 | **实测**（§2.7） |
| 3 | root：`am force-stop <pkg>`（单独） | root | **不能**：卡片仍残留，且缩略图仍显示原内容 | 应用被杀，但卡片/缩略图仍在 → 隐私目标未达成 | **实测**（§2.6，重要反例） |
| 4 | root：force-stop + 手动删快照文件 | root | **能**（卡片变空白残留，无内容） | 应用被杀 + 需两步 + 要处理缓存时序 | 实测（§2.5/2.6） |
| 5 | root：仅删除 `/data/system_ce/0/snapshots/<uuid>/<taskId>.*`（进程存活） | root | **不能**：缩略图完全不变 | 无收益 | **实测**（§2.3） |
| 6 | root：删文件后重启 Launcher / `cmd activity idle-maintenance` | root | **不能**（截图 hash 完全一致） | 无收益 | 实测（§2.4） |
| 7 | root：删文件后框架软重启 / 整机重启 | root | 可能生效 [推断] | 打断全部应用；**用户禁止**，从可落地方案排除 | 推断 |
| 8 | Device Owner：`DevicePolicyManager.setScreenCaptureDisabled(true)` | 需 DO/PO 企业配置（通常恢复出厂/DPC） | **能**（全局）：受影响用户的应用窗口按 secure 处理，最近任务卡片变空白（APP_THEME 占位） | 需设备所有权；全设备禁截屏/录屏/投屏；消费者 App 不适用 | 文档/社区 + AOSP 机制（本机未实测） |
| 9 | LSPosed/Xposed：hook `TaskSnapshotController` / `ActivityRecord.shouldUseAppThemeSnapshot`（按包名返回 APP_THEME/NONE），或 hook 目标 App 窗口加 `FLAG_SECURE` | 解锁 BL + root + LSPosed 模块 | 理论**能**（按包生效） | 框架 hook 版本适配/系统升级易挂；目标 App 反注入；用户要另装模块 | 推断（AOSP 结构支持，未实测） |
| 10 | 无障碍 overlay：检测最近任务界面后用 `TYPE_ACCESSIBILITY_OVERLAY` 遮住 | 无障碍（本应用已有） | **部分**：只能实时遮挡，不改变系统已存快照；打开动画后有延迟；全屏遮罩挡住 recents 操作 | UX 代价大、坐标/机型适配脆弱、可被绕过（先看别处再回 recents） | 未实测，可行性中等偏低 |
| 11 | 改目标 App Manifest `excludeFromRecents` / 重打包 | 需改别家 APK | **不可行**（签名破坏、无法维护、分发违法风险） | — | 结论性判断 |
| 12 | 设备资源 overlay `config_disableTaskSnapshots=true` | 改系统/vendor overlay（TV/IoT/embedded 默认开） | **能但全局**：整机不再生成任务快照 | 需要改系统分区；所有 App 的最近任务都失去缩略图；无运行时 shell 开关 | 文档（AOSP 机制）+ 本机确认无运行期开关 |

**一句话结论**：**无 root 时第三方应用锁无法阻止被锁应用的最近任务缩略图**；**root 下唯一干净、可运行期落地的手段是「离开被锁应用后销毁其 task」——`cmd activity stack remove <taskId>`（卡片和快照文件一起消失）**；`am force-stop` 单独不够（卡片/缩略图会以持久化 task + 磁盘快照继续显示），仅删快照文件则被 system_server 内存缓存挡住、完全无效。

---

## 1. 实验前确认

```text
adb devices                 -> 192.168.31.149:38469  device
getprop ro.build.version.sdk -> 37
getprop ro.product.model     -> 22041216C
su -c id                     -> uid=0(root) ... context=u:r:magisk:s0
快照目录：/data/system_ce/0/snapshots/f0df42d2-4066-4b87-a7d0-398798a71130/
        （文件命名 <taskId>.jpg / <taskId>_reduced.jpg / <taskId>.proto）
```

截图流程统一为：`adb shell screencap -p /sdcard/x.png` → `adb pull /sdcard/x.png E:\Project\AppLocker\build\x.png`（未用 PowerShell 重定向）。
观察辅助：`dumpsys activity recents`、`dumpsys activity activities`、`uiautomator dump`、`/data/system_ce` 下 `ls`。
AppLocker 在本机是 **debug 包**：源码里 debug 故意放开截屏/最近任务截图（`UnlockActivity.kt:75-85`，便于 QA），release 才会 `FLAG_SECURE + setRecentsScreenshotEnabled(false)`（`UnlockActivity.kt:33`）。本文对这块的结论均按 release 语义写。

---

## 2. 实测记录

### 2.1 生成一条带真实内容的快照（taskId=104）

```bash
adb shell am start -n com.deepseek.chat/.MainActivity   # 被锁 → 先弹 BiometricPrompt
# 点「使用密码」→ AppLocker PIN 键盘 → 输入 921019
adb shell input tap ...（9/2/1/0/1/9）
# 等 12s 让 DeepSeek 渲染内容
adb shell input keyevent 3        # Home，让 task 进后台
```

- 结果：`taskId=104`（`rootTaskId=104`，`isPersistable=true`），刚进后台后生成：
  `104.jpg`（187101 B，756×1722）、`104_reduced.jpg`（113383 B）、`104.proto`（83 B）。
- 拉取后目视确认：**快照就是 DeepSeek 的真实界面内容**（新对话页/输入框），不是占位图。
  证据：`build/snapshot_104.jpg`、`build/deepseek_unlocked.png`、`build/deepseek_drawer.png`（对话历史标题）。

### 2.2 最近任务里确实能看到缩略图（泄露成立）

```bash
adb shell input keyevent 187      # 打开 Overview
adb shell screencap -p /sdcard/rb.png ; adb pull ...
```

- 证据：`build/recents_deepseek_before.png`。DeepSeek 卡片居中，缩略图为应用内容（`uiautomator` 卡片 bounds `[177,297][903,1951]`，`content-desc="DeepSeek"`）。
- 即：应用锁把应用锁住了，但 **缩略图照旧暴露上次使用内容** —— 泄露场景成立。

### 2.3 只删快照文件 → 完全无效

```bash
adb shell input keyevent 3
adb shell su -c 'rm -f /data/system_ce/0/snapshots/<uuid>/104.jpg \
                         .../104_reduced.jpg .../104.proto'
adb shell su -c 'ls /data/system_ce/0/snapshots/<uuid>/'   # 确认 104.* 已消失
adb shell input keyevent 187                               # 重新打开 Overview
```

- 结果：DeepSeek 缩略图**原样显示**（无任何变化）。证据：`build/recents_deepseek_after_delete.png`。

### 2.4 重启 Launcher / idle-maintenance → 仍无效

```bash
adb shell am force-stop com.google.android.apps.nexuslauncher   # 桌面进程重启（会自动恢复）
adb shell input keyevent 187
adb shell cmd activity idle-maintenance
adb shell input keyevent 187
```

- 三张截图（删文件后、杀 Launcher 后、idle-maintenance 后）**SHA256 完全一致**：`26EE5743D087AB5847ABF92EA529997BE20CF3FC3920EEC926F3A798F3559983`。
  证据：`build/recents_deepseek_after_delete.png`（同 hash 的还有 `recents_deepseek_after_launcher_kill.png`、`recents_deepseek_after_idle_maint.png`）。
- 结论：不是 Launcher 自己的缓存，而是 **system_server 里的内存 TaskSnapshot 缓存**；普通刷新手段清不掉。

### 2.5 进程死亡会清内存缓存；「杀进程 + 已删文件」→ 卡片空白

```bash
adb shell su -c 'kill -9 <deepseek_pid>'          # 强制杀死被锁应用进程
adb shell am force-stop com.google.android.apps.nexuslauncher   # 顺手清掉 Launcher 侧缓存
adb shell input keyevent 187
```

- 结果：DeepSeek 卡片仍在（空 task 残留），但**缩略图变为空白白底**，不再有内容。
  证据：`build/recents_deepseek_after_proc_kill_launcher_reset.png`、`build/recents_deepseek_card_after_kill.png`。
- 机理：进程死亡时 system_server 会移除该 task 的内存快照条目（磁盘文件此前已被删），Overview 走「内存 miss → 磁盘 miss」→ 空白。

### 2.6 关键反例：`am force-stop` 单独**不够**

重新做了一次完整周期（避免上一轮已删文件的干扰）：

1. 重新启动 DeepSeek→PIN 解锁→显示内容→Home：**快照文件重新生成** `104.jpg`（14:54，49983 B），说明「删了以后再后台会重新拍」，删除不是持久效果。
2. 打开最近任务：卡片显示内容。证据：`build/recents_ds_cycle2_deepseek_card.png`、`build/snapshot_104_cycle2.jpg`。
3. **不删文件**，直接 `adb shell am force-stop com.deepseek.chat`，再重开最近任务：

```text
dumpsys activity recents:
 * Recent #2: Task{...#104 type=standard A=10271:com.deepseek.chat}
   Activities=[]  taskId=104 ... isPersistable=true
```

- 结果：卡片**仍然存在，且缩略图仍显示原内容**（从磁盘快照恢复）。
  证据：`build/recents_ds_card_after_force_files_intact.png`、`build/recents_ds_after_force_files_intact.png`。
- 结论：`force-stop` 只杀了进程、task 作为「持久化空 task」留在最近任务里；磁盘快照继续供图 → **单靠 force-stop 不能防泄露**。
- 随后再 `rm` 掉 104.* → 卡片变空白：证据 `build/recents_ds_after_force_then_delete.png`。
  （等价于 §2.5 的「杀进程 + 删文件」组合，只是先杀后删。）

### 2.7 一步到位：`cmd activity stack remove <taskId>`（推荐，adbd shell 即可）

```bash
# 新建 task 118：启动 DeepSeek（被锁）→ Home
#   快照：118.jpg(20930) / 118_reduced.jpg(12811) / 118.proto
adb shell cmd activity stack remove 118      # 以 adb shell(uid 2000) 执行，非 root 也成功
#  rc=0
```

结果（一条命令三件事都发生）：

| 检查项 | 结果 |
|--------|------|
| `dumpsys activity recents` 中 `#118` | **0 条**（task 被移除） |
| `/data/system_ce/0/snapshots/<uuid>/118.*` | **自动删除**（无需手动 rm） |
| `pidof com.deepseek.chat` | **进程已消失** |
| Overview 截图 | **完全没有 DeepSeek 卡片**（`build/recents_after_stack_remove_shell.png`，uiautomator 仅剩「壁纸与风格」「应用锁」两卡） |

命令出处：`cmd activity help` / `am help` 的 `stack remove <STACK_ID>`（本机 Android 17 存在）；不存在 `am task remove`（实测返回 `Error: unknown command 'remove'`）。`su -c 'cmd activity stack remove <id>'` 也返回 0（root 通道可用）。

> 注意：它销毁的是 **task**，不是「直接把缩略图模糊掉」。副作用=最近任务条目消失、应用下次冷启动；若应用有前台服务（音乐/下载）进程是否存活**未在本机测**。

### 2.8 系统级「禁用任务快照」开关排查结果

| 检查 | 结果 |
|------|------|
| `cmd device_config list activity_manager` | 仅 4 个键（`bg_current_drain_auto_restrict_abusive_apps_enabled`、`bg_prompt_fgs_on_long_running`、`push_messaging_over_quota_behavior`、`use_compaction`），**无 snapshot 相关键** |
| `cmd device_config list window_manager / systemui / launcher` + grep | 无 snapshot/recent/thumb 键 |
| `settings list global / secure / system` + grep `snap|recent` | 空 |
| `getprop | grep -i 'snap|recent'` | 只有 `init.svc.apexd-snapshotde`（无关） |
| `cmd window help` | 只有 `reset-freeze-recent-tasks`（无关），无 snapshot 开关 |
| `cmd activity help` | 无任何 snapshot 子命令；只有 `stack remove` 可用于移除 task |
| `cmd appops`（对 DeepSeek） | 无截图/快照相关 AppOp |

AOSP 确实存在设备级快照开关，但**不是运行期开关**：
`config_disableTaskSnapshots=true`（framework 资源 overlay；TV/LEANBACK、IoT/EMBEDDED 等形态默认或可通过设备 overlay 关闭整个快照路径 `shouldDisableSnapshots()`），另有 `config_lowResTaskSnapshotScale` 等 overlay 项。改它需要改设备系统/vendor overlay，不是 `adb shell` 能切的键（本机无此命令，标「文档依据 + 本机未确认当前值」）。
参考：[TaskSnapshot 捕获、Overview 缩略图与启动窗口（AOSP 17 源码对照整理）](https://raw.githubusercontent.com/Gracker/android-internals-wiki/refs/heads/master/src/part1-fundamentals/ch02-rendering/17-tasksnapshot-recents-rendering.md)、[AOSP Task snapshots 官方文档](https://source.android.com/docs/core/perf/task-snapshots)。

### 2.9 为什么删文件没用：AOSP 机理（解释全部实测现象）

1. Task 不可见（transition）或设备休眠时，`SnapshotController.onTransactionReady()` → `TaskSnapshotController.recordSnapshot()` 抓一份 task surface → `TaskSnapshot` 同时进：
   - system_server **内存缓存**（`TaskSnapshotCache`，key=taskId）；
   - 后台 `SnapshotPersistQueue` 写盘 `/data/system_ce/<user>/snapshots/<uuid>/<taskId>.{jpg,_reduced.jpg,proto}`。
2. Overview 读取顺序：Launcher `TaskThumbnailCache` → **system_server 内存** → 磁盘加载（`AppSnapshotLoader`）。
3. 内存缓存清理时机：top Activity 被移除/进程死亡、task 从 recents 移除、task 重新可见并完成 transition、系统显式清空。
   - 这解释了：**删文件无效**（内存命中）；**杀进程后有效**（内存条目被清）；**`stack remove` 一步到位**（清内存 + 删磁盘）；**`force-stop` 单独无效**（进程死了但 task 持久化留在 recents、磁盘快照还在）。
4. 快照模式：recents/dream task = NONE；home = REAL；普通 task 若 top Activity 设置 `setRecentsScreenshotEnabled(false)`、窗口 `FLAG_SECURE`、敏感内容策略或设备策略 secure → 退化为 **APP_THEME 占位**（只有主题色/系统栏，无应用像素）。
   - 这解释了「对自家 Activity 有效」：本工程 release 的 `UnlockActivity` 用 `FLAG_SECURE + setRecentsScreenshotEnabled(false)` 保护自己（本机 debug 包故意放开；跑 release 时自家卡片会退化为纯色占位）。
   - 但第三方 **无法替别家 Activity** 设这些标志 → 无 root 方案不成立。

---

## 3. 其它路线评估（文档/社区依据）

### 3.1 无 root 的第三方应用：不行
- `Activity.setRecentsScreenshotEnabled(false)`（API 33+）与 `FLAG_SECURE` 只作用于**自己**的 Activity。
- 无公开 API 能给别家窗口设 `FLAG_SECURE`、也没有「按包禁用快照」的接口。本机实测也确认运行期无系统开关（§2.8）。与项目既有调研（`docs/research/interception.md` §3.6）一致。

### 3.2 Device Owner：`setScreenCaptureDisabled(true)`（文档/社区，可信度中高）
- 官方 API：API 21+，由 Device Owner / Profile Owner / 委托管理员调用；对受影响用户的所有窗口施加 secure 行为（截屏/录屏/投屏/assist 截图受限）。
- 社区权威 FAQ（Jason Bayton，2026-09 更新）明确列出效果包含 **"Recents thumbnails: App previews in the recent apps overview appear blank"**，并注明 fully-managed 设备是设备级生效。可信度：中高（一手为官方 API 文档，recents 细节为社区实测总结）。
  来源：[Jason Bayton – How do I restrict screenshots and screen recording on managed Android devices?](https://bayton.org/android/android-enterprise-faq/restrict-screenshots-screen-recording/)、[DevicePolicyManager#setScreenCaptureDisabled](https://developer.android.com/reference/android/app/admin/DevicePolicyManager#setScreenCaptureDisabled(android.content.ComponentName,%20boolean))
- AOSP 侧对应机制：`ActivityRecord.shouldUseAppThemeSnapshot()` 会把「设备策略判 secure」的窗口退化为 APP_THEME 快照，即卡片变空白占位（与上面社区结论一致）。
- **但对本项目不可落地**：普通消费级 App 拿不到 DO；成为 DO 需要企业配置（通常要恢复出厂/DPC 管理），且会全局禁用截屏，远超应用锁产品需要。

### 3.3 LSPosed / Xposed 模块（推断，可信度中）
- 技术路径 A：hook system_server（scope：系统框架）里的 `TaskSnapshotController` / `AbsAppSnapshotController#getSnapshotMode` / `ActivityRecord.shouldUseAppThemeSnapshot`，按包名返回 `SNAPSHOT_MODE_APP_THEME`（占位）或 `NONE`。因为快照/占位判定就发生在这两个类里，按包名拦截是直接的。
- 技术路径 B：hook 目标 App 自己的 `Activity`（LSPosed 按包作用域），在 `onCreate` 调 `setRecentsScreenshotEnabled(false)` 或给窗口加 `FLAG_SECURE`（需要覆盖其所有 Activity/WebView 容器）。
- 代价：解锁 BL + root + 安装 LSPosed 模块；Android 大版本升级时框架类/方法签名变化要重适配（AOSP 17 的 Snapshot* 类结构已经和 13 不一样）；目标 App 可能检测 hook；用户安装门槛高。
- 结论：**技术上可行，但不适合做为本产品内置能力**；最多作为「进阶用户文档」提及。

### 3.4 无障碍 overlay 遮最近任务（未实测，可行性中等偏低）
- 检测：`AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED`，`packageName=com.google.android.apps.nexuslauncher`、`className` 含 `RecentsActivity`（本机 Overview 就是这个 Activity）→ 可识别「最近任务界面已打开」。
- 遮挡：`TYPE_ACCESSIBILITY_OVERLAY` 窗口可绘制在 Launcher 之上（本应用已有无障碍服务）。
- 但问题在于：
  1. **延迟**：overlay 要等事件/动画之后才出现，打开 Overview 的瞬间缩略图已可见（数百 ms，服务慢更久）→ 只能防「停留打量」，防不了「顺手一瞥」；
  2. **不改变系统快照**：用户先看别的再回来、或多个窗口/分屏/旋转下，遮挡位置与时机都可能漏；
  3. **UX**：全屏不透明遮罩若可点会挡住 recents 操作；若 `FLAG_NOT_TOUCHABLE` 则用户看不见却仍能误触；只遮缩略图区域需要精确几何，横向滚动/圆角/不同 Launcher 版本下坐标不可靠；
  4. 无障碍服务被关/被省电限制后直接失效。
- 结论：**只能作为「防偷看」的弱辅助**（默认关、明示局限），不能当作可靠的缩略图隐私方案。项目 `interception.md` §3.6 的「盾在最近任务期间保持」同属这一类，本机未做 overlay 实测。

### 3.5 其它已排查/不可行
- **改目标 App 的 `excludeFromRecents` / 重打包**：破坏签名、目标 App 更新即失效、分发风险 → 不可行。
- **AppOps / 权限**：无「禁止他应用生成最近任务快照」的 AppOp；`cmd appops` 实测无相关项。
- **`am kill` / 等系统自然杀进程**：杀进程能清内存快照，但磁盘文件还在 → 卡片仍显示内容（§2.6 同理）；而且时机不可控。
- **框架软重启 / 整机重启**：删文件后重启能让快照从磁盘彻底消失，但会打断设备上所有应用，**用户明确禁止，且对「离开一个 App 就清理」的产品场景不可接受**；只能算推断性的「最后手段」。

---

## 4. 对「应用锁 App」的产品建议

### 4.1 可做成设置项（仅 root 用户，默认关闭 + 明确告知）
**推荐 A（唯一推荐落地的 root 能力）：`root 隐私增强：离开被锁应用后销毁其最近任务`**
- 效果（实测）：最近任务卡片消失，快照文件由系统自动删除（不需要手动 rm），没有「内存缓存导致删不掉」的问题。
- 实现要点：
  1. 由无障碍检测「被锁应用退到后台 / 切换到其它应用」事件后触发（项目现有检测链路可复用）；
  2. 取 taskId：root 下解析 `dumpsys activity recents`（`com.larus/deepseek` 对应的 `rootTaskId`），或 `cmd activity stack list`；注意 taskId 会变，不能缓存旧值；
  3. 执行 `su -c "cmd activity stack remove <taskId>"`（libsu 需要时再引入，见 `deps.md`）；
  4. 失败静默 + 不重试轰炸；同一 task 只清一次。
- 代价（必须写进设置项说明）：
  - 该 **task 被销毁**：应用下次打开是冷启动；未保存的草稿/页面状态丢失；
  - 进程通常被杀 → 后台同步/上传/下载/播放可能中断（有前台服务的应用是否存活本机未测）；
  - 最近任务里该应用「凭空消失」，部分用户会觉得奇怪；
  - 只对 root 设备有效，root 失效/被收回时功能自动降级。
- 建议命名/文案：`隐私增强（Root）：退出后清理被锁应用的最近任务`，副标题写明「会关闭该应用后台任务，可能导致下载/播放中断」。

**B（不要做）：root 删快照文件**
- 实测无效（内存缓存），且即使配合杀进程/`stack remove` 也属于多余操作；「删文件等重启才可能生效」是 [推断]，不能作为卖点。

**C（不要内置于 App）：LSPosed 模块**
- 可在「进阶玩法/文档」里说明原理与风险，但不随 App 分发、不做官方支持。

**D（可选实验、默认关）：「最近任务防窥遮罩」（无障碍叠加层）**
- 仅作弱辅助；默认关；文案必须写「有延迟、不能阻止系统已生成的缩略图、可能影响最近任务操作」。若 QA 评估 UX 不可接受就不做。

### 4.2 只能文档说明 / 不承诺
- **无 root 用户**：明确写「第三方应用无法阻止系统为其它应用生成/展示最近任务缩略图」，与现有营销/设计文档口径一致（`docs/marketing/*`、`docs/应用锁-设计方案.md` 已写明）。
- **Device Owner**：只在「企业/受管设备」场景说明 `setScreenCaptureDisabled(true)` 可让最近任务缩略图变空白（全局、不可按 App），不承诺给个人用户。
- 自家界面（解锁页/主界面）继续用 `FLAG_SECURE + setRecentsScreenshotEnabled(false)`；**注意 debug 包为了 QA 放开了截屏（`UnlockActivity.kt:75-85`），发布验收必须用 release 包确认**最近任务里看不到自家界面内容。

### 4.3 需要回填的既有文档结论（本轮实测修正）
- `docs/research/interception.md` §3.6 / 待验证项 7、8、13：
  - 「root `am force-stop` 后退后台是否连带移除最近任务条目/快照」→ **实测：不连带移除**；卡片仍在、缩略图仍显示（task 持久化 + 磁盘快照）。要清必须 `cmd activity stack remove` 或 force-stop+删文件。
  - 「DeviceOwner `setScreenCaptureDisabled` 是否使最近任务缩略图空白」→ **文档/社区证据：会变空白**（可信度中高，本机无法实测）。
  - 「最近任务快照是否包含其他应用 overlay」→ 本轮未测（不在本次范围）。
- 产品文档中「无法隐藏其他应用最近任务缩略图」需要加一句限定：**无 root 成立；root 下可通过销毁 task 实现，代价是应用被结束**。

---

## 5. 局限与未验证项

1. 单机单 Launcher（Pixel Launcher / Android 17）结论；MIUI/HyperOS 自带桌面、AOSP Quickstep、SystemUI 版 Overview 是否同样表现未测。`cmd activity stack remove` 是 ATMS 能力，跨 Launcher 通用性较高，但仍应在 OEM 上复测。
2. `cmd activity stack remove` 对「有前台服务/多 task」应用是否只杀 task 不杀进程：未测。
3. Device Owner、LSPosed、无障碍 overlay 路线均未在本机实测（仅文档/AOSP 结构分析，已标可信度）。
4. 「删快照文件后框架软重启/整机重启是否生效」为 **推断**：按 AOSP 内存缓存机制应当生效（重启后从磁盘加载，文件已删），但用户禁止重启，未实测；且不可作为产品功能。
5. 本机 AppLocker 为 debug 包（允许截屏），release 行为未在真机复验。
6. 实验后设备状态：DeepSeek 的 task 已被移除、进程已停止，最近任务中无其卡片（用户下次打开会冷启动并正常弹解锁页）；只动过 DeepSeek 的快照/任务，未改应用数据、未动其他应用快照；设备端临时文件（/sdcard/*.png、/data/local/tmp 副本）已清理。

---

## 6. 证据文件清单（均在 `E:\Project\AppLocker\build\`）

| 文件 | 说明 |
|------|------|
| `deepseek_locked.png` / `deepseek_pin2.png` | 被锁应用启动后 AppLocker 解锁页/密码键盘 |
| `deepseek_unlocked.png` / `deepseek_drawer.png` / `deepseek_content2.png` | 解锁后的 DeepSeek 内容 |
| `snapshot_104.jpg`（187101 B）/ `snapshot_104_cycle2.jpg`（49983 B） | 从 `/data/system_ce` 拉取的原始快照=应用真实内容 |
| `recents_deepseek_before.png` | Overview 中缩略图可见（泄露成立） |
| `recents_deepseek_after_delete.png` | 删快照文件后，缩略图不变 |
| `recents_deepseek_after_launcher_kill.png` / `recents_deepseek_after_idle_maint.png` | 同上，hash 与上一张一致（26EE5743…） |
| `recents_deepseek_after_proc_kill_launcher_reset.png` / `recents_deepseek_card_after_kill.png` | 杀进程+已删文件 → 卡片空白 |
| `recents_ds_cycle2_deepseek_card.png` / `recents_ds_cycle2_before_force.png` | force-stop 前：卡片显示内容 |
| `recents_ds_card_after_force_files_intact.png` / `recents_ds_after_force_files_intact.png` | **force-stop（文件保留）后卡片仍显示内容** |
| `recents_ds_after_force_then_delete.png` | force-stop + 删文件 → 卡片空白 |
| `recents_after_stack_remove_shell.png` | `cmd activity stack remove` 后：DeepSeek 卡片消失 |
| `recents_deepseek_after_force_stop.png` / `recents_deepseek_card_after_force_stop.png` | 早前一轮（文件已删）force-stop 后卡片空白残留 |
