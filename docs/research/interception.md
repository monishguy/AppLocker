# 应用锁拦截架构研究报告（Android 12–17 / API 31–37）

- 项目：`com.monish.applocker`（Compose / Material3 空工程，minSdk 31、compileSdk & targetSdk 37）
- 文档位置：`docs/research/interception.md`
- 研究范围：前台应用检测、拦截与遮挡、旁路/边缘场景、平台行为变化、推荐总体架构、可靠性分级
- 版本基线（2026-11 核对）：AGP 9.3.3、Kotlin 2.2.10、Compose BOM 2026.02.01；Android 17 = API 37（官方行为变更页 2026-11-11 更新）
- 约定：本文只做方案研究，**不修改 `app/src`**；所有结论按可信度标注。

**标注口径**

| 标注 | 含义 |
| --- | --- |
| `[官方文档]` | developer.android.com / Google 官方帮助 / Play 政策原文 |
| `[AOSP]` | AOSP 源码（平台实现事实，URL 指向 cs.android.com 或 aosp-mirror） |
| `[社区经验]` | 开源项目、厂商 KB、技术博客等二手经验，可能随 OEM/版本变化 |
| `[需实测]` | 机制存在但没有公开文档保证；必须在本项目目标机型上做实验验证 |
| `[未确认]` | 查到的信息互相矛盾或不足，不应写进产品承诺 |

> **重要前提（产品定位）**：第三方应用无法获得 OEM 系统级「应用锁」的权限（系统 Settings 是特权应用，可挂起/冻结任务）。在公开 API 范围内，本方案的定位应是**防偷窥、共享设备、家长控制级别的隐私遮挡**，而不是对抗拥有设备解锁能力/ADB/root 的攻击者。这一点直接决定第 7 节可靠性分级与第 4 节的「不设防项」。

---

## 0. 结论速览（TL;DR）

| 决策点 | 推荐结论 | 依据 |
| --- | --- | --- |
| 主检测方案 | **AccessibilityService**：`TYPE_WINDOW_STATE_CHANGED` + `TYPE_WINDOWS_CHANGED`（开 `FLAG_RETRIEVE_INTERACTIVE_WINDOWS`），事件驱动、可读 `getWindows()` 做多窗口/PiP 联合判定 | [官方文档] 无障碍服务事件模型；[AOSP] 事件/window 内容机制 |
| 兜底检测 | **UsageStatsManager.queryEvents** 轮询（500 ms–1 s）作为「无障碍不可用/事件丢失」的降级检测；另加**惰性重锁判定**（下次进入时按 deadline 计算，不依赖计时器） | [官方文档] UsageStatsManager 权限与 `queryEvents`；[社区经验] 轮询量级 |
| 不可用方案 | `ActivityManager.getRunningTasks()`（API 21 起第三方只返回自己的 task）、`getRunningAppProcesses()`（调试用途，第三方拿不到他人进程） | [官方文档] |
| 遮挡/解锁 UI | **双层**：① 预创建的全屏 `TYPE_APPLICATION_OVERLAY`（SAW）「盾」先遮挡；② 主解锁 UI 用独立 **UnlockActivity**（支持 BiometricPrompt、Compose、生命周期）；③ 若 BAL 被拦截或 Activity 起不来，**回退为 overlay 内的 PIN 键盘 UI**（无 BAL 依赖） | [官方文档] BAL 例外含 SYSTEM_ALERT_WINDOW；[官方文档] BiometricPrompt 需 Activity 宿主 |
| 无障碍 overlay | `TYPE_ACCESSIBILITY_OVERLAY` 作为「无 SAW 权限时」或高级增强模式；**不默认使用**：其层级高于状态栏/通知栏/锁屏（AOSP layer 31），会遮挡锁屏、来电、紧急拨号，必须谨慎处理 | [AOSP] WindowManagerPolicy 层级；[官方文档] TYPE_ACCESSIBILITY_OVERLAY 语义 |
| 会话/重锁 | 每应用 `unlockedUntil`/`lockDeadline` 会话状态机；退出应用时记录 `leftAt`；返回时惰性判定；`ACTION_SCREEN_OFF` 立即清空会话（安全默认）；「立即上锁」= deadline 立即过期 | 本报告 3.8 节；[官方文档] 系统广播/KeyguardManager |
| 必须权限 | 无障碍服务、`SYSTEM_ALERT_WINDOW`（用户授予）、`FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_SPECIAL_USE`、`POST_NOTIFICATIONS`、`RECEIVE_BOOT_COMPLETED`；`PACKAGE_USAGE_STATS` 仅为兜底模式（可选） | [官方文档] 各权限/类型要求 |
| 建议规避 | `QUERY_ALL_PACKAGES`（Play 受限，改用 LauncherApps）、`SCHEDULE_EXACT_ALARM`/`USE_EXACT_ALARM`（Android 14 起默认拒绝且 Play 限制用途，本功能不需要精确闹钟）、`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（Play 限制）、`USE_FULL_SCREEN_INTENT`（Android 14 起仅通话/闹钟类可用） | [官方文档] 对应版本行为变更 |
| 可靠性预期 | 检测+遮挡在无障碍开启时≈高可靠（非 100%）；**零帧泄露无法保证**；最近任务缩略图、分屏/PiP、工作资料、防强停/卸载/安全模式/ADB/root 均只能 best-effort 或明确不支持 | 第 7 节 |
| 分发风险 | 非无障碍工具使用 AccessibilityService 需 Play Console 声明 + 应用内显著披露，滥用可能下架；带 overlay 权限的 APK 可能被 Play Protect 警告 | [官方文档/Play 政策] `Use of the AccessibilityService API`；[社区经验] 开源 AppLock README |

---

## 1. 目标与约束

### 1.1 功能目标（与需求文档对齐）

1. 只锁定用户选择的本地应用；被锁应用被打开时，**立即全屏展示解锁页**（图标 + 应用名 + 已上锁 + 4/6 位 PIN 或手势；生物识别优先，失败回退密码）。
2. 解锁前，被锁应用内容不得以任何方式可见：通知点击、其他应用 deeplink/广告 SDK 唤起、显式 Activity、最近任务、分屏、画中画、旋转、锁屏返回等旁路都要覆盖。
3. 每应用支持「立即上锁 / N 分钟后重新上锁」（从退出应用算起）。
4. 多选批量操作；root 权限下提供增强能力。

### 1.2 平台约束（对本方案影响最大的四条）

1. **BAL（后台启动 Activity）限制**：Android 10 起后台应用启动 Activity 默认被拦截，Android 15（targetSdk 35+）进一步收紧（见 3.2）。解锁页若用 Activity，必须依赖公开的 BAL 例外（`SYSTEM_ALERT_WINDOW`、可见窗口等）。
2. **无障碍服务是用户主动开启的特殊能力**：可被随时关闭；侧载应用在 Android 13+ 还受「受限设置（Restricted settings）」闸门限制（见 4.9）。
3. **没有公开 API 能替他应用设置 `FLAG_SECURE` 或禁止其最近任务缩略图**（见 3.6）。
4. **Android 16/17 的适配式布局强制化**：targetSdk 37 在 sw≥600dp 屏幕上忽略方向/可调整性约束（见 5.5/5.6），解锁页必须自适应。

---

## 2. 前台应用检测方案对比

> 目标：以「应用级别的前台/可见状态变化」为粒度，在目标应用窗口出现的**最早可观测时刻**拿到包名，交给拦截状态机。检测的延迟直接决定 3.4 节「内容闪现」的上限。

### 2.1 方案 A：AccessibilityService（推荐主方案）

**机制**

- 服务在 `AndroidManifest` 中声明 `BIND_ACCESSIBILITY_SERVICE` 并用 `res/xml/accessibility_service_config.xml`（meta-data `android.accessibilityservice`）配置事件类型与标志；用户在「设置 → 无障碍」中启用后，系统把所有匹配的 `AccessibilityEvent` 回调解到 `onAccessibilityEvent()`。
- 关键事件：
  - `TYPE_WINDOW_STATE_CHANGED`（API 4）：官方描述为「UI 中视觉上独立区块的变化」事件；实践中 Activity 窗口切换、对话框创建等会触发，`event.getPackageName()` / `getClassName()` 可用。[官方文档：AccessibilityEvent](https://developer.android.com/reference/android/view/accessibility/AccessibilityEvent) [社区经验]
  - `TYPE_WINDOWS_CHANGED`（API 21）：系统窗口集合变化（增删、active/focused、bounds、layer 等 change type）。**必须设置 `AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS`**，否则收不到该事件、`getWindows()` 返回空列表。[官方文档：AccessibilityServiceInfo](https://developer.android.com/reference/android/accessibilityservice/AccessibilityServiceInfo)
- 需要 `android:canRetrieveWindowContent="true"` 才能设置上述 flag 并调用 `getWindows()`。[官方文档：AccessibilityServiceInfo](https://developer.android.com/reference/android/accessibilityservice/AccessibilityServiceInfo)
- `getWindows()` 返回 `AccessibilityWindowInfo` 列表（`TYPE_APPLICATION` / `TYPE_INPUT_METHOD` / `TYPE_SYSTEM` / `TYPE_ACCESSIBILITY_OVERLAY` / `TYPE_SPLIT_SCREEN_DIVIDER` 等）。**官方语义**：只返回「视力正常的用户可交互」的窗口，且按 layer 降序（最上层在前）；有模态对话框时只返回能交互的那层窗口；焦点窗口总是返回。因此分屏两侧可触摸的窗口都会出现，适合做多窗口检测。[官方文档：AccessibilityService#getWindows](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService#getWindows()) [官方文档：AccessibilityWindowInfo](https://developer.android.com/reference/android/view/accessibility/AccessibilityWindowInfo)
- `AccessibilityWindowInfo` 可用信息：`getType()`、`isActive()`（最近触发窗口状态/悬停事件且持有输入焦点的窗口；**分屏下非焦点侧不一定 active**）、`isFocused()`、`isInPictureInPictureMode()`（API 26，**PiP 检测直接可用**）、`getLayer()`（Z-order，layer 越大越靠上）、`getBoundsInScreen()`、`getDisplayId()`。[官方文档：AccessibilityWindowInfo](https://developer.android.com/reference/android/view/accessibility/AccessibilityWindowInfo)
- 服务的窗口内容、overlay 能力、`onServiceConnected()`/`onUnbind()` 生命周期见官方指南：[Create your own accessibility service](https://developer.android.com/guide/topics/ui/accessibility/service)。

**时序与延迟（关键工程问题）**

| 事实 | 说明 | 依据 |
| --- | --- | --- |
| 事件是异步派发 | `AccessibilityEvent` 由系统汇总后经 Binder 派发；`AccessibilityServiceInfo.notificationTimeout` 存在合并窗口（默认 100 ms 量级），可调小以降低合并延迟 | [官方文档] AccessibilityServiceInfo#notificationTimeout |
| 事件时间戳可测 | `event.getEventTime()` 返回事件发生时的 `uptimeMillis`；可在 `onAccessibilityEvent` 里用 `SystemClock.uptimeMillis() - event.getEventTime()` 量化「派发延迟」 | [官方文档] AccessibilityEvent#getEventTime |
| 新窗口通常先有 `TYPE_WINDOWS_CHANGED(ADDED)` | 同一次应用启动可能先收到窗口新增，再收到 `TYPE_WINDOW_STATE_CHANGED`；把两个事件都接上可提前几毫秒到几十毫秒 | [AOSP] 窗口状态变化事件派发路径；[需实测] 事件先后顺序 |
| 端到端「目标首帧 → 我们遮挡」 | 公开 API 无法保证在目标应用首帧之前完成遮挡（详见 3.4），只能压缩到 0–2 帧量级 | [需实测] |

**权限/门槛/风险**

- 用户必须手动在系统设置启用；应用无法代码开启（可深链 `Settings.ACTION_ACCESSIBILITY_SETTINGS`）。
- 侧载安装的 APK：Android 13+ 受「受限设置」限制，需在应用信息页「⋮ → 允许受限制的设置」后才能开启无障碍/通知监听等敏感项。[Google 官方帮助：Learn about restricted settings](https://support.google.com/android/answer/12623953) [社区经验]
- Google Play：非无障碍工具使用 AccessibilityService 必须完成 Play Console 权限声明 + 应用内显著披露；`isAccessibilityTool="false"` 的应用不属于「无障碍工具」，声明不实/未声明可能被下架。[Play 政策：Use of the AccessibilityService API](https://support.google.com/googleplay/android-developer/answer/10964491)
- OEM 后台策略可能杀死/回收服务（见 4.18）。
- 无法跨用户/工作资料（见 4.5/4.12）。
- 事件量：不加 `packageNames` 过滤时事件较多；回调解在主线程，必须做轻量过滤与快速返回（pseudocode 见 6.5）。

**结论**：延迟、可靠性、无需轮询三方面综合最优，是 AppLock 类应用的事实标准主方案 [社区经验]（开源实现如 [PranavPurwar/AppLock](https://github.com/PranavPurwar/AppLock) 亦采用无障碍 + overlay）。

### 2.2 方案 B：UsageStatsManager（推荐兜底方案）

**机制**

- `UsageStatsManager.queryEvents(beginTime, endTime)` 查询系统记录的 `UsageEvents`，按事件类型过滤 `ACTIVITY_RESUMED`（API 29+）/`MOVE_TO_FOREGROUND`（旧）、`ACTIVITY_PAUSED`、`ACTIVITY_STOPPED`、`SCREEN_INTERACTIVE`、`KEYGUARD_SHOWN/HIDDEN` 等，从中还原前台应用变化。[官方文档：UsageStatsManager](https://developer.android.com/reference/android/app/usage/UsageStatsManager)
- 需要声明 `android.permission.PACKAGE_USAGE_STATS`；该权限是特殊权限（`signature|privileged|development|appop|retailDemo`），**声明只代表意图，真正生效必须由用户到系统设置授予「使用情况访问权限」**（可深链 `Settings.ACTION_USAGE_ACCESS_SETTINGS`）。[官方文档：Manifest.permission](https://developer.android.com/reference/android/Manifest.permission#PACKAGE_USAGE_STATS) [官方文档：Settings](https://developer.android.com/reference/android/provider/Settings)
- Android R 起，用户未解锁（`UserManager.isUserUnlocked()==false`）时 `queryEvents` 返回 `null`。[官方文档：UsageStatsManager](https://developer.android.com/reference/android/app/usage/UsageStatsManager)

**延迟/可靠性/耗电**

- 延迟 = 轮询间隔 + 系统记录/派发延迟。社区常用 500 ms–1 s 轮询 [社区经验]；具体端到端延迟和事件写入时延需实测 [需实测]。
- 轮询在屏幕关闭/无会话时应停止；只在「保护开启 + 屏幕点亮 + 未解锁会话存在/最近有事件」时运行，避免耗电。
- 优点是**不依赖无障碍**，应用被 OEM 限制无障碍时仍可检测（但遮挡仍需要 overlay 权限）。
- 缺点：无法获得多窗口/PiP 的完整窗口布局，只能知道「应用被 resumed」；不能替代 `getWindows()` 的逐窗口判定。

**结论**：作为主方案的兜底/交叉校验，不作为唯一主方案。

### 2.3 方案 C：ActivityManager.getRunningTasks / getRunningAppProcesses（不可用）

- `getRunningTasks(int)`：API 21 起 deprecated，官方明确「第三方应用不再可用；为兼容只返回调用者自己的 task 以及可能不敏感的 home 等少量 task」。[官方文档：ActivityManager#getRunningTasks](https://developer.android.com/reference/android/app/ActivityManager#getRunningTasks(int))
- `getRunningAppProcesses()`：官方定位是「调试/进程管理 UI」，不保证返回他人进程；Android 5.1 起第三方实际只能拿到自己进程 [社区经验/需实测]。
- 因此这两个 API **不能用于应用锁的前台检测**。root/Shizuku 场景下可改用 shell 权限的其它通道（见 2.5）。

### 2.4 方案 D：NotificationListenerService（仅辅助，不能做检测）

- 需要用户在「通知使用权」里授权；只能收到通知发布/移除事件，**不能得知应用启动**。[官方文档：NotificationListenerService](https://developer.android.com/reference/android/service/notification/NotificationListenerService)
- 可用场景有限：例如检测「被锁应用正在发通知」以在锁屏/通知栏做遮蔽策略（需额外的通知助理/通知权限能力，范围与 Play 政策风险都更大），或做「通知点击」的辅助归因（`onNotificationRemoved` 的 reason），但真正的 Activity 唤起仍由无障碍兜住。
- 结论：**不作为检测方案**，最多是可选隐私增强的补充（不属于最小可行架构）。

### 2.5 方案 E：root / Shizuku 增强检测

| 通道 | 能力 | 延迟 | 前提/风险 | 依据 |
| --- | --- | --- | --- | --- |
| root：`logcat` 监听 ActivityTaskManager | 解析 `ActivityTaskManager` 的 `START u0 {... cmp=...}` 等日志行，可在应用启动早期拿到目标组件 | 经验上低于轮询，几十 ms 量级 [需实测] | 需要 root 或 `READ_LOGS`（shell）；日志格式随版本变，需容错 | [社区经验/需实测] |
| root：`dumpsys activity` / `dumpsys window` 轮询 | 解析 top activity/焦点窗口/可见窗口；可看到多窗口/PiP 布局 | 轮询间隔（200 ms–1 s） | root；文本格式跨版本变化 | [社区经验/需实测] |
| root：`am force-stop <pkg>` | 锁定/退后台时强制停止被锁应用，间接消除 PiP/最近任务内容 | — | 会杀后台任务与通知，体验激进；需 root | [社区经验/需实测] |
| Shizuku（shell 身份，可 root 或无线调试启动） | 以 shell UID 调用隐藏 API / 运行 UserService，可读取任务栈信息、执行 `am`/`dumpsys` 等 | 取决于实现（轮询/监听） | 用户必须安装并授权 Shizuku；非 root 设备每次重启需重新用 adb 启动 Shizuku；Play 分发需谨慎 | [Shizuku-API README](https://github.com/RikkaApps/Shizuku-API) |
| libsu（root shell 库） | 简化 `su` 命令执行/守护进程 | — | 需 root；命令层脆弱 | [libsu](https://github.com/topjohnwu/libsu) |

**结论**：root/Shizuku 只能作为**迭代增强**（提升检测兜底、PiP/最近任务清理、强行拦截），不能作为主路径；产品上必须做到「无 root 完全可用，root 只加 buff」。

### 2.6 检测方案对比总表

| 维度 | AccessibilityService | UsageStatsManager | getRunningTasks | NotificationListener | root logcat/dumpsys | Shizuku |
| --- | --- | --- | --- | --- | --- | --- |
| 检测粒度 | 窗口级（包名/Activity/窗口类型/多窗口） | 应用级（resumed/paused） | 自己的 task（不可用） | 通知事件（非启动） | 任务栈/窗口级 | 任务栈/窗口级 |
| 典型延迟 | 事件驱动，多数设备 <100 ms 量级 [需实测] | 轮询间隔 + 系统记录延迟，≥0.5 s 级 [社区经验/需实测] | — | 不适用 | 数十 ms（logcat）[需实测] | 取决于实现 |
| 可靠性 | 高（服务被关/OEM 杀进程时失效） | 中（需特殊权限；用户未解锁返回 null） | 不可用 | 低（仅通知） | 高（root 稳定时） | 中高（依赖 Shizuku 存活） |
| 权限门槛 | 用户手动启用无障碍（侧载需允许受限设置） | 用户授予「使用情况访问」 | 无（但无数据） | 用户授予通知使用权 | root / shell | 安装 Shizuku + 授权 |
| 耗电 | 极低（事件驱动） | 中（轮询，需控制） | — | 极低 | 低-中（轮询/logcat） | 低-中 |
| 多窗口/PiP 支持 | 好（getWindows） | 差（仅 resumed 事件） | 差 | — | 好 | 较好 |
| 工作资料/多用户 | 不支持（跨用户不可见）[需实测] | 不支持跨用户 | 不支持 | 不支持 | root 可读多用户部分信息 [需实测] | 视权限 |
| Play 政策风险 | **高**（必须声明+披露，滥用下架） | 中（特殊权限，需说明） | 低 | 中 | 仅 sideload/企业 | 仅 sideload 友好 |
| OEM 差异 | 大（后台限制、无障碍被关） | 中 | — | 小 | 视 root 方案 | 中 |
| 推荐角色 | **主方案** | **兜底/校验** | 禁用 | 可选增强 | 增强（root） | 增强（免 root 高级） |

**推荐组合**

1. **主**：AccessibilityService（`TYPE_WINDOW_STATE_CHANGED` + `TYPE_WINDOWS_CHANGED` + `getWindows()`），维护「可见被锁窗口集合」驱动状态机。
2. **兜底**：`UsageStatsManager.queryEvents` 低频率轮询（屏幕点亮且保护开启时，500 ms–1 s）+ 惰性 deadline 判定；用于无障碍事件丢失/服务刚重启的盲区。
3. **交叉校验**：无障碍 + UsageStats 双通道对「当前前台包名」做一致性校验；不一致时以「更安全」的结论为准（倾向锁定）。
4. **增强**：root/Shizuku 打开后可选用 logcat/dumpsys 通道、PiP/最近任务清理、强制停止等（见 6.6）。

---

## 3. 拦截与遮挡实现

### 3.1 两条路线对比：SAW 悬浮窗 vs 拉起解锁 Activity

| 维度 | 路线 1：全屏 overlay 直接作为解锁 UI | 路线 2：检测到后拉起 UnlockActivity |
| --- | --- | --- |
| 是否受 BAL 限制 | **否**（只是 addView，不启动 Activity） | **是**（后台启动 Activity；需依赖 BAL 例外） |
| 首帧速度 | 最快（预创建 View 后 addView，通常几 ms 级） | Activity 冷启动 + 转场，100–300 ms 量级 [需实测] |
| 生物识别 | 不能直接用 AndroidX BiometricPrompt（需要 Activity 宿主），需在用户点击时再起一个透明 Activity 或改用手势/PIN | 原生支持 BiometricPrompt（FragmentActivity 宿主） |
| Compose/输入 | 需要自建 LifecycleOwner/SavedState 宿主（ComposeView 挂到 WindowManager），无 IME 时可用自绘键盘 | 标准 Activity，Compose/Navigation/输入法天然可用 |
| 返回键/生命周期 | overlay 默认不获得焦点，Back 会传给被锁应用；需要自行拦截（见 4.8） | 可 `OnBackPressedDispatcher` 拦截，Home 正常 |
| 遮挡时机 | 可在事件回调里立刻遮挡，最容易做到「先遮挡后启动」 | 依赖 Activity 启动链路，期间需 overlay 盾兜底 |
| 最近任务缩略图 | 若 overlay 常驻且层级高于 recents，可在打开最近任务时遮住缩略图（有代价，见 3.6） | Activity 会短暂改变任务栈；缩略图仍受系统快照影响 |
| 系统 UX 冲突 | 需要处理锁屏、来电、通知栏、IME 的层级关系（见 3.3） | 系统按 Activity 层管理，冲突较少 |
| 失败回退 | 无 | BAL 被拦/OEM 限制时可能失败，需要回退到 overlay UI |

**推荐：混合架构**（下文 3.5 给出时序）：

1. 检测到被锁应用 → **立即加全屏 `TYPE_APPLICATION_OVERLAY` 盾**（显示应用图标 + 「应用名 已上锁」 + 加载态，纯 View 实现保证首帧快）。
2. 同时在后台尝试启动 **UnlockActivity**（带 `FLAG_SECURE`、独立 task、排除最近任务）。
3. UnlockActivity `onResume()` 后 → 移除盾、展示 PIN/手势/生物识别；解锁成功 → finish Activity + 进入「已解锁会话」。
4. 若 800–1200 ms 内 UnlockActivity 未 resume（BAL 被拦/OEM 限制）→ **盾升级为完整 PIN/手势解锁 UI**（纯 overlay，无 BAL 依赖），生物识别按钮隐藏或改为「点击后再试一次 Activity」[需实测]。

这样：默认体验走 Activity（生物识别、Compose、输入法都正常），极端情况下仍有可用解锁路径，且任何时刻屏幕都被遮住。

### 3.2 Background Activity Launch（BAL）限制对本方案的实际影响

**官方规则**

- Android 10（API 29）起，后台应用启动 Activity 默认被拦截。[官方文档：Activity security（BAL）](https://developer.android.com/guide/components/activities/background-starts)
- 官方列出的例外（截至 Android 17 文档）包括：
  1. 应用有**可见窗口**（例如前台 Activity）；
  2. 应用是当前 IME；
  3. 由系统发送的 PendingIntent 启动（如通知点击）；
  4. **应用已被用户授予 `SYSTEM_ALERT_WINDOW` 权限**；
  5. 持有 `START_ACTIVITIES_FROM_BACKGROUND` 权限；
  6. 被绑定的服务授予了 BAL 权限；
  7. 由 Launcher 启动（点桌面图标/小组件）；
  8. 系统核心组件（如 Telephony 来电界面）。
  [官方文档：Activity security](https://developer.android.com/guide/components/activities/background-starts)

**AOSP 实现佐证（Android 17 时代 main 分支）**

- `BackgroundActivityStartController` 在「后台调用者」分支中，只要 `hasSystemAlertWindowPermission(callingUid, callingPid, callingPackage)` 为真就返回 `BAL_ALLOW_SAW_PERMISSION`，**没有附加「overlay 必须可见」的条件**（与前台分支的 `mCallingUidHasVisibleActivity` / `mCallingUidHasNonAppVisibleWindow` 分开判断）。[AOSP: BackgroundActivityStartController](https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/services/core/java/com/android/server/wm/BackgroundActivityStartController.java)
- 前台分支的「可见窗口」判定包含 `BAL_ALLOW_NON_APP_VISIBLE_WINDOW`（非 Activity 窗口，如某些 overlay/wallpaper 类窗口）[AOSP 同上]；因此**先让一个 overlay 窗口可见，再 startActivity 也满足「可见窗口」例外**——但手机 OEM 实现可能有差异，需要实测 [需实测]。

**Android 15+ 的收紧（targetSdk 35+ 生效，本项目 targetSdk 37 会命中）**

- 「Secured background activity launches」：包括 **阻止把不可见窗口计入 BAL 例外**、PendingIntent creator 默认不再授予 BAL 权限、防止他向你的 task 插入 Activity、top Activity finish 规则等。[官方文档：Android 15 行为变更（targeting）](https://developer.android.com/about/versions/15/behavior-changes-15)
- PendingIntent 链：sender 侧（target 34+）需要 `ActivityOptions.setPendingIntentBackgroundActivityStartMode(...)` opt-in；creator 侧（target 35+）需要 `setPendingIntentCreatorBackgroundActivityStartMode(...)` opt-in；两者至少一方「有权限+满足例外」才放行。[官方文档：Activity security](https://developer.android.com/guide/components/activities/background-starts)
- Android 17：`IntentSender.sendIntent()` 也要求 sender 侧 opt-in。[官方文档：Activity security](https://developer.android.com/guide/components/activities/background-starts)
- 官方建议排查方式：Android 16+ 可用 `StrictMode.VmPolicy.Builder().detectBlockedBackgroundActivityLaunch()`；logcat 里被拦的启动会输出 `Background activity launch blocked!`。[官方文档：Activity security](https://developer.android.com/guide/components/activities/background-starts)

**对 AppLock 的实践结论**

1. **遮挡与解锁 UI 尽可能不依赖 BAL**：盾 overlay 与 overlay 内 PIN 是保底路径；BAL 只服务于「更好的 unlock Activity」。
2. 启动 Activity 前先让盾**可见**（`View.getWindowVisibility()`/`onWindowVisibilityChanged` 确认处于 VISIBLE），再 `startActivity`；不要在同一帧里「addView 后立刻 startActivity」就假设满足可见窗口例外。
3. 自建 PendingIntent（如通知里的「立即解锁」按钮）时，若由我们自己的进程发送，注意 Android 14+/15+ 的 opt-in 语义；通知点击由系统发送属于官方例外，不必额外处理。[官方文档]
4. **不要**试图用 `USE_FULL_SCREEN_INTENT` 通知来启动全屏解锁页：Android 14 起该权限只允许通话/闹钟类应用，Play 也会撤销不符合条件应用的默认权限。[官方文档：Android 14 行为变更（targeting）](https://developer.android.com/about/versions/14/behavior-changes-14)
5. **不要**用「通知 trampoline」（点击通知 → Service/BroadcastReceiver → startActivity）：Android 12 起会被系统阻止。[官方文档：Android 12 行为变更](https://developer.android.com/about/versions/12/behavior-changes-12)

### 3.3 Overlay 类型、层级与系统 UX 冲突

| 类型 | 层级（AOSP layer） | 谁能加 | 权限 | 覆盖范围 | 对本方案的含义 |
| --- | --- | --- | --- | --- | --- |
| `TYPE_APPLICATION_OVERLAY` | 11 | 普通应用 | `SYSTEM_ALERT_WINDOW`（用户授予） | 所有 Activity 之上；**状态栏(15)/输入法(13)/通知栏(17)/锁屏宿主(15) 之下** | **默认盾/解锁 UI 的首选**：不会盖住锁屏、紧急拨号、输入法；短板是「最近任务缩略图」不一定能及时盖住（3.6） |
| `TYPE_ACCESSIBILITY_OVERLAY` | 31 | 已连接的无障碍服务 | 无需 SAW（使用无障碍 overlay token） | 状态栏、输入法、通知栏、锁屏、来电（priority phone layer 8）**之上**，仅低于安全系统层/指针等 | 功能强但**非常危险**：会盖住锁屏/来电/通知栏，可能阻碍紧急呼叫与系统交互；仅在无 SAW 或需要「绝对顶层」时条件使用，且必须在 `ACTION_SCREEN_OFF`/来电/锁屏出现时立刻移除 |
| `attachAccessibilityOverlayToWindow/Display`（API 34） | 跟随宿主窗口 | 无障碍服务 | 无额外权限 | 附着到某个窗口/显示层的 SurfaceControl，随窗口移动缩放 | 适合做「只盖住分屏中某个被锁窗口 / PiP 小窗」的视觉遮罩；是否拦截该窗口输入未确认 [未确认/需实测] |

依据：层级来自 AOSP `WindowManagerPolicy.getWindowLayerFromTypeLw()`（`TYPE_APPLICATION_OVERLAY=11`、`TYPE_INPUT_METHOD=13`、`TYPE_STATUS_BAR=15`、`TYPE_NOTIFICATION_SHADE=17`、`TYPE_ACCESSIBILITY_OVERLAY=31`、`TYPE_PRIORITY_PHONE=8`）[AOSP: WindowManagerPolicy](https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/services/core/java/com/android/server/policy/WindowManagerPolicy.java)；`TYPE_APPLICATION_OVERLAY` 文档说明「显示在所有 Activity 窗口之上、状态栏/IME 等关键系统窗口之下，系统可随时改变其位置/大小/可见性，需 SAW」[官方文档：WindowManager.LayoutParams](https://developer.android.com/reference/android/view/WindowManager.LayoutParams)；`TYPE_ACCESSIBILITY_OVERLAY` 文档说明其「仅由无障碍服务添加，用于拦截用户交互且不改变可内省窗口」[官方文档：WindowManager.LayoutParams](https://developer.android.com/reference/android/view/WindowManager.LayoutParams)；无障碍服务通过 overlay window token 添加此类窗口见 AOSP `AccessibilityService` 的 `AccessibilityContext.setDefaultTokenInternal` / `getOverlayWindowToken` [AOSP: AccessibilityService](https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/core/java/android/accessibilityservice/AccessibilityService.java)。

**Android 12+ 不可信触摸（Untrusted touch）的影响**：

- Android 12 起，若 A 应用窗口遮挡了 B 应用且 A 的窗口使用 `FLAG_NOT_TOUCHABLE` 等让触摸穿透，系统在遮挡不透明度超过阈值（默认 0.8）时会阻止触摸下发，除非是「可信窗口」（无障碍窗口、IME、助手窗口等）。`TYPE_APPLICATION_OVERLAY` **不被视为可信窗口**。[官方文档：Android 12 行为变更](https://developer.android.com/about/versions/12/behavior-changes-all)
- 对本方案：
  - 盾/解锁 UI 应当**自己消费触摸**（可触摸、非 `FLAG_NOT_TOUCHABLE`、不透明度 1.0），而不是做「透明穿透式监控」；
  - 若做「只遮罩不拦截」的视觉层，必须注意穿透触摸会被系统阻止（这反而有助于防止用户与被锁应用交互，但也会影响某些系统 UI 的交互可达性）。

**必须处理的三类系统窗口冲突**（否则会伤害基础可用性）：

1. **锁屏（Keyguard）**：SAW 盾在锁屏之下，天然不会遮挡锁屏；Accessibility overlay（layer 31）会盖住锁屏，必须在 `ACTION_SCREEN_OFF` 时移除、`ACTION_USER_PRESENT` 后再按需恢复。可用 `KeyguardManager.isKeyguardLocked()` 判定。[官方文档：KeyguardManager](https://developer.android.com/reference/android/app/KeyguardManager)
2. **来电/通话界面**（`TYPE_PRIORITY_PHONE` layer 8，低于 SAW 11）：被锁应用在前台时来电，来电界面会被 SAW 盾盖住。**检测策略**：任何非被锁应用/系统 UI 的窗口成为顶层时立即移除盾（Accessibility 的 `TYPE_WINDOW_STATE_CHANGED` 会随来电 Activity 到达）；同时避免监听 `PHONE_STATE`（不需要额外敏感权限）。
3. **通知栏/状态栏**：SAW 盾在其下方，用户仍可下拉通知栏，这通常是可接受的；若产品要求「解锁前完全不可见系统 UI」，才考虑 Accessibility overlay，但要承担第 1、2 点的风险。

### 3.4 帧级竞态与冷启动 Splash 空窗

**根因**：无障碍事件在目标窗口「已经可见/激活」后才派发；从事件到我们 overlay 真正上屏之间仍有主线程排队、IPC、Surface 合成时间。因此**公开 API 无法保证目标应用首帧永不可见**。可达成的目标是：把可见窗口压缩到 0–2 帧，并在冷启动 splash 期间只暴露应用图标/名称（通常可接受）。

**工程对策（按收益排序）**

1. **预创建 + 预热 view**：服务启动时就用 `LayoutInflater`/纯 View 建好盾的 View 树（或至少一个「不透明纯色 + 图标 + 文案」的轻量 View），事件到来时只 `WindowManager.addView()`；Compose 内容异步挂载。避免在事件回调里做首次 inflate/Compose 首帧。
2. **先 addView，再做重活**：`onAccessibilityEvent` 回调内只做「包名判断 + addView」，把启动 Activity/加载应用图标等放到后续消息/协程。
3. **两个事件都接**：`TYPE_WINDOWS_CHANGED(ADDED)` + `TYPE_WINDOW_STATE_CHANGED` 去重后取最早者 [需实测]。
4. **窗口参数**：`MATCH_PARENT`、`format = PixelFormat.OPAQUE`、`alpha = 1f`、无入场动画、`FLAG_LAYOUT_IN_SCREEN|FLAG_LAYOUT_NO_LIMITS`、`layoutInDisplayCutoutMode = ALWAYS`、不设 `FLAG_NOT_TOUCHABLE`、不设 `FLAG_NOT_TOUCH_MODAL`（消费窗口外触摸）——首帧就是一块不透明遮罩。
5. **冷启动 Splash 窗口**：Android 12 的 SplashScreen 是系统 starting window，先于应用首帧显示，通常只有图标/应用名/背景色，不含用户内容；盾能在应用首帧前盖住它最好，盖不住也可接受（需产品确认视觉）。[官方文档：Splash screens](https://developer.android.com/develop/ui/views/launch/splash-screen)
6. **不要试图在无障碍里读取目标窗口内容来「判断是否敏感」**：既慢又有隐私/政策风险；本产品是「整应用锁定」，不需要内容内省。
7. **量化**：用 `screenrecord`/高速摄像 + `event.getEventTime()`/`SystemClock.uptimeMillis()` 日志统计「目标可见 → 盾可见」间隔，作为每个候选机型的验收指标 [需实测]。
8. **兜底**：对已知会抢先渲染的 OEM/应用，可退化为「启动器点击时预热遮罩」等启发式（不可靠，不建议作为主路径）或 root 方案（见 2.5）。

### 3.5 解锁界面：Activity 还是 Overlay？

**推荐分层设计**

| 层级 | 组件 | 用途 | 依赖 |
| --- | --- | --- | --- |
| L0 盾 | 预创建的 `TYPE_APPLICATION_OVERLAY` View（或少量 Compose） | 事件触发后**第一时间**全屏不透明遮挡；显示被锁应用图标 + 名称 + 「已上锁」；可先显示 spinner | SAW |
| L1 主解锁页 | `UnlockActivity`（独立 task、`FLAG_SECURE`、排除最近任务） | PIN/手势/生物识别；Compose Material3 UI；支持大屏自适应 | BAL 例外（SAW/可见窗口）；`FragmentActivity` + AndroidX Biometric |
| L2 降级解锁页 | overlay 内自绘 PIN pad + 手势 | L1 启动失败（BAL 被拦/OEM 限制）时保证可解锁 | SAW；无 BAL |
| L3 极端 | 仅通知提示「应用锁已暂停，请重新开启无障碍」 | 权限缺失/服务被关时的降级提示 | 通知权限 |

**为什么主解锁页用 Activity**

- AndroidX `BiometricPrompt` 需要一个 Activity/Fragment 宿主（`FragmentActivity` 或 `Fragment`），用于生命周期与系统生物识别弹窗；官方示例即以 Activity 承载。[官方文档：Add biometric authentication](https://developer.android.com/identity/sign-in/biometric-auth)
- Compose + Navigation + 输入/无障碍/大屏自适应都更自然；`Activity` 的返回键、窗口 insets、`FLAG_SECURE`、`setRecentsScreenshotEnabled(false)` 都是标准能力（后者 API 33+，仅作用于本 Activity）。[官方文档：Activity#setRecentsScreenshotEnabled](https://developer.android.com/reference/android/app/Activity#setRecentsScreenshotEnabled(boolean))
- 注意：**UnlockActivity 不要带 `showWhenLocked`**，否则锁屏下会盖住锁屏；它不是系统级锁屏替代品。

**为什么保留 overlay 解锁页**

- 纯粹规避 BAL：只要 overlay 权限在，任何机型都能显示 PIN UI；
- 在「无障碍被临时重建 / Device 刚启动 / Activity 启动被 OEM 拦」时保证有解锁通道；
- 代价是需要自建 `ComposeView` 的 `ViewTreeLifecycleOwner`/`SavedStateRegistryOwner` 宿主，以及自绘键盘（无 IME）。实现成本可控，建议作为 P1 而不是 P0（先 Activity + 盾，后续再补降级 UI）。

### 3.6 最近任务缩略图泄露（重点）

**事实**

- `WindowManager.LayoutParams.FLAG_SECURE` 是**窗口自身属性**：它只让「本应用自己的窗口」不出现在截图/非安全显示/投屏中；不能替其他应用设置。[官方文档：FLAG_SECURE](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE)
- `Activity.setRecentsScreenshotEnabled(false)`（API 33+）同样只作用于**本应用自己的 Activity**，且仅影响「Activity 不在 started 状态时作为最近任务表示」的场景。[官方文档：Activity#setRecentsScreenshotEnabled](https://developer.android.com/reference/android/app/Activity#setRecentsScreenshotEnabled(boolean))
- 因此：**没有公开 API 能让第三方应用禁止系统为「别的应用」生成最近任务缩略图**。root/系统应用/Device Owner 才有额外手段。
- Device Owner / Profile Owner 可以 `DevicePolicyManager.setScreenCaptureDisabled()` 全局禁止截屏/录屏/assist 截图；文档未提「最近任务缩略图是否随之变空白」，需实测；且 DO/PO 需要设备预配置（企业场景），普通消费者应用不具备。[官方文档：DevicePolicyManager#setScreenCaptureDisabled](https://developer.android.com/reference/android/app/admin/DevicePolicyManager#setScreenCaptureDisabled(android.content.ComponentName,%20boolean)) [需实测]

**可落地缓解（按成本排序）**

1. **「盾在最近任务期间保持」策略**：当被锁应用在前台且处于锁定态时，用户打开最近任务（顶层变成 Launcher/SystemUI 的 Recents），**暂时保持盾**（它的 layer 11 在 Recents 的 Activity 窗口之上），这样缩略图不可见；一旦用户切到其他应用/回到桌面则立刻撤盾。代价：锁定态下最近任务的操作被盾挡住，用户需先返回/解锁。该策略需实测各 OEM 的 Recents 实现（Launcher 版/SystemUI 版/厂商定制）[需实测]。
2. **锁屏即上锁**：`ACTION_SCREEN_OFF` 清空会话并撤盾/重锁，降低「后台被锁应用被截图」的暴露窗口。
3. **最近任务检测**：识别 Recents 顶层（Launcher/SystemUI 的特定 Activity）后按策略 1 处理；不要试图解析缩略图内容。
4. **root/DO 增强**：
   - root：`am force-stop <pkg>`（退后台即杀，需实测是否连带移除最近任务条目/快照）[社区经验/需实测]；
   - 删除快照文件/禁用快照的深层方案受版本与分区加密影响，不建议作为通用承诺 [未确认]；
   - 企业 Device Owner：`setScreenCaptureDisabled` 可控全局截屏（是否覆盖最近任务缩略图需实测）。
5. **产品诚实说明**：在设置页与帮助里注明「系统最近任务可能短暂显示应用缩略图，第三方应用无法完全禁止」；提供「立即上锁 + root 增强清理」选项给高安全用户。

> 注意一个反直觉点：盾是**我们应用的窗口**，而最近任务快照是系统针对**被锁应用的 task** 生成的；即使盾正在遮挡屏幕，快照也可能拍到被锁应用自己的 Surface（是否需要依赖系统实现）→ **不能假设「有盾就没缩略图」** [需实测]。因此策略 1 的价值在于「用户在 Recents 界面时看不到缩略图」，而不是「快照不存在」。

### 3.7 用户从最近任务/多窗口切回被锁应用

- 从最近任务切回本质是「被锁应用的 task 被带到前台」→ 会产生 `TYPE_WINDOW_STATE_CHANGED`/`TYPE_WINDOWS_CHANGED`（窗口 active/focused 变化），检测链路与冷启动相同；盾/解锁页照常触发。
- **关键校验**：不要只依赖「包名变化」；从同一个被锁应用的 Activity A 切到 Activity B 可能不改变包名，但窗口状态事件仍会到达；用窗口 ID/窗口集合变化 + 前台包名双条件。
- **会话放行的边界**：如果用户刚解锁并停留在被锁应用内，此时从最近任务切到别的应用再切回来，若在 N 分钟窗口内应放行；超出则重新锁定（见 3.8）。
- **Reconcile 兜底**：事件丢失（OEM 合并/过滤）时，用低频 reconcile（仅当屏幕点亮且保护开启：500 ms–2 s）通过 `getWindows()`/UsageStats 校验「当前是否有被锁窗口可见但无盾」；发现立即补盾。频率与耗电需要平衡 [需实测]。

### 3.8 「放行」与「重新上锁」：会话状态机（详细）

**核心思想：不用定时器判活，用「惰性 deadline + 事件驱动状态迁移」**，避免 WorkManager/AlarmManager 被系统延迟/杀死的不可靠性。

每应用会话字段（持久化到 DataStore/Room）：

```
pkg
locked: Boolean                 // 是否在锁定列表中
relockPolicy: { IMMEDIATE, AFTER_MINUTES(n) }
unlockedUntil: Long?            // 已解锁会话的截止时间（null=未解锁）
leftAt: Long?                   // 最近一次确认退出该应用的时间
```

判定规则：

1. 触发锁定的条件（任一）：
   - `locked == true` 且 `unlockedUntil == null`；
   - `unlockedUntil != null && now >= unlockedUntil`（会话过期）；
   - `relockPolicy == IMMEDIATE` 且 `leftAt != null`（用户已离开过应用）。
2. 放行条件：`locked == true && unlockedUntil != null && now < unlockedUntil && leftAt == null`（仍在应用内，或未超时且未离开）。
3. **退出检测**：顶层应用从被锁包名变为其他包名时，写 `leftAt = now`；若策略为 IMMEDIATE，立即把 `unlockedUntil` 置空。
4. **重新进入检测**（每次检测到被锁应用窗口成为可见/顶层时）：若 `leftAt != null`，按策略计算：
   - IMMEDIATE → 锁定；
   - AFTER_MINUTES(n) → `now - leftAt >= n` 则锁定，否则放行并清 `leftAt`（或维持会话）。
5. **锁屏/息屏**：`ACTION_SCREEN_OFF` → 所有会话 `unlockedUntil = null`、`leftAt = null`（安全默认，可给用户开关）。`ACTION_USER_PRESENT`/`isKeyguardLocked()==false` 后若被锁应用仍在前台 → 重新上盾。
6. **服务/进程重建**：从持久化状态恢复时，**默认全部视为锁定**（安全优先），除非能证明会话未过期且离开时间为空（保守做法：一律重锁，用户体验影响小）。
7. **立即上锁（UI 操作）**：把 `unlockedUntil = null`；若当前正在解锁页，直接回到锁定态；若用户在其他页面操作设置，不影响当前锁屏。
8. **N 分钟计时语义**：从「退出应用」的 `leftAt` 起算；用户再次进入且未超时 → 免解锁，并清空 `leftAt`（重新开始）；离开后再次计时。无需闹钟；到点只在「下一次进入/Reconcile」时生效——这满足产品语义（内容在后台本来就不可见）。

**持久化与多进程**：状态只在应用进程内持有 + 落盘；不使用闹钟/Job 作为正确性依赖（仅用于 watchdog 健康检查，见 6.2）。

---

## 4. 旁路与边缘场景：清单与逐项对策

### 4.0 总表（按「攻击面 → 对策 → 残留风险」）

| # | 场景/旁路 | 原理 | 对策（可落地） | 可靠性 |
| --- | --- | --- | --- | --- |
| 1 | 通知点击唤起被锁应用 | 系统 PendingIntent 启动 Activity；BAL 例外允许 | 无障碍捕获 Activity/窗口变化 → 盾立即遮挡；通知栏在 SAW 之上，用户看通知本身不泄露应用内容 | 高 |
| 2 | 其他 App deeplink / 广告 SDK / 显式 Activity 唤起 | 同上，目标 Activity 被启动 | 同上；透明/对话框主题 Activity 也会触发窗口事件；盾覆盖整屏 | 高（仍有 0–2 帧竞态） |
| 3 | 最近任务缩略图 | 系统对每个 task 截图作快照，第三方不能替别的应用设 FLAG_SECURE | 锁定态下在 Recents 顶层保持盾（3.6）；息屏即重锁；root/DO 增强；产品说明 | 弱/中 |
| 4 | 从最近任务直接切回被锁应用 | task 被带到前台 | 窗口事件触发 → 盾/解锁页；与会话状态机协同 | 高 |
| 5 | 分屏/自由窗口 | 两个应用同时可见；焦点可能在被锁应用上，也可能在另一侧 | 用 `getWindows()` 判定「是否存在可见的被锁应用窗口」，任一存在即全屏锁定；解锁后仍需在每次窗口变化时重算 | 中（体验取舍） |
| 6 | 画中画（PiP） | 被锁应用保持可见的小窗，切换到其他应用后仍显示内容 | 检测 PiP 窗口存在 → 全屏盾（或按 PiP bounds 定向遮罩，需实测）；root 可 force-stop；必要时提示用户关闭该应用的 PiP | 弱/中 |
| 7 | 工作资料 / 多用户 / 私有空间 | 不同 Android user 的窗口与包可见性相互隔离；无障碍服务按 user 生效 | 明确「单用户单资料」支持范围；工作资料内单独安装/启用；企业场景用 Device Owner 能力；不承诺跨资料拦截 | 不支持（跨用户） |
| 8 | 横竖屏/折叠屏/大屏切换 | 配置变化导致 Activity 重建、窗口尺寸变化、盾尺寸错位 | 盾使用 `MATCH_PARENT` + 监听 `onConfigurationChanged` 重算；UnlockActivity 自适应（Android 16/17 强制）；状态用 ViewModel/SavedState 保存 | 高 |
| 9 | 锁屏解锁后回到前台 | 息屏/解锁期间目标窗口一直是「可见」但没有新事件 | `ACTION_SCREEN_OFF` 清会话；`ACTION_USER_PRESENT`/KeyguardManager 变化后主动 reconcile，必要时重上盾 | 中高 |
| 10 | 返回键 / Home 键 | overlay 不持焦点时 Back 传给被锁应用；Home 使目标退后台 | overlay 全屏可触摸消费输入；解锁 Activity 拦截 Back；Home 后撤盾（目标已不可见）；目标再次可见时重盾 | 高 |
| 11 | 无障碍被系统关闭 | 用户/系统/OEM 关闭服务，检测立即失效 | 状态监听 + 常驻通知提示 + 引导重开；失败即「保护暂停」；可选 UsageStats 降级检测（但无遮挡仍无法保护） | 只能降级 |
| 12 | 无障碍 Service 被杀死/进程被杀 | OEM 内存回收，或系统重建服务 | FGS 保活（specialUse）+ 状态持久化 + 系统自动重绑（需实测）+ WorkManager/通知健康检查；重启后默认全部重锁 | 中 |
| 13 | 悬浮窗权限被撤销 | `Settings.canDrawOverlays` 变 false，`addView` 抛异常 | 监听/检测权限状态；失败时停止拦截并提示；解锁 Activity 路线仍可用（BAL 存疑） | 中 |
| 14 | 系统「应用信息 → 强行停止」 | 进程被杀且进入 stopped 状态，服务/闹钟/Job 全部失效；无障碍服务也不会被重绑 | **无法防**；下次启动时提示；产品需明示这是已知旁路 | 不设防 |
| 15 | 安全模式 | 第三方应用不运行 | **无法防**；退出安全模式后照常 | 不设防 |
| 16 | ADB / USB 调试 | `pm clear`/`am force-stop`/`settings put secure enabled_accessibility_services`/`appops` 等 | **无法防**；可检测 `ADB_ENABLED` 并在 UI 警告「调试期间保护可能失效」 | 不设防 |
| 17 | 卸载 / 清除数据 | 移除应用或清空配置 | 普通应用无法阻止；Device Owner/root 才能 `setUninstallBlocked`；清数据后按首次使用重新配置 | 不设防 |
| 18 | 应用分身/双开 | OEM 分身/虚拟空间运行在独立 user 或容器 UID，窗口包名可能是容器而非目标应用 | 可锁定容器包；对分身内目标应用无法通用识别；在支持列表/帮助中说明「分身/双开请在分身内单独启用」 | 弱/不支持 |
| 19 | OEM 后台限制（MIUI/HyperOS、ColorOS、EMUI/HarmonyOS、One UI 等） | 省电/自启动策略杀进程、冻结应用、重启后禁用无障碍 | 内置 OEM 引导页（自启动、电池无限制、锁定后台）+ 持续健康检查 + 通知常驻；提示用户按指南设置 | 中（依赖用户设置） |
| 20 | Play Protect / 安装警告 | 带 overlay 权限的 APK 可能触发「可能尝试访问敏感信息」警告/拦截 | 官方渠道发布、隐私说明、减少不必要权限；测试分发渠道（F-Droid/内测）告知用户 | 分发风险 |

### 4.1 通知 / deeplink / 广告 SDK 唤起

- 这些场景最终都表现为「某个 Activity/窗口被创建并显示」，因此**无障碍的窗口状态事件是统一拦截点**；不需要为每个来源做特殊适配。
- 但要注意**短生命周期的透明/对话框 Activity**（广告 SDK 常用 `Theme.Translucent`/Dialog 主题）：窗口可能只有一个事件、甚至没有独立窗口状态，需要同时依赖 `TYPE_WINDOWS_CHANGED(ADDED)` 与 `getWindows()` 的可见窗口集合判定。
- **通知栏本身**：SAW 盾在通知栏之下，用户下拉通知栏时看到的是通知内容（不属于被锁应用内容）；如果通知里带敏感信息（聊天内容），那是通知权限/通知可见性策略问题，应用锁不应也无法修改其他应用通知内容（可选的通知监听/通知助理属于额外隐私功能且政策风险更高，不建议纳入 MVP）。
- **全屏 Intent 通知**（如某些来电/闹钟类应用的 `USE_FULL_SCREEN_INTENT`）：可能以系统级方式启动 Activity。我们仍在无障碍层兜住；若目标应用恰好是被锁应用且通过该类通知启动，同样会触发窗口事件。
- 结论：**统一在窗口/前台检测层处理**，不要做「按来源」的分散拦截。

### 4.2 分屏 / 自由窗口

**问题**：Android 10+ 支持多 resumed Activity；分屏/桌面窗口模式下，被锁应用可能处于「可见但非焦点」状态；若只看焦点窗口，会漏锁，导致内容旁窥。

**对策**

1. 事件驱动 + `getWindows()`（需 `FLAG_RETRIEVE_INTERACTIVE_WINDOWS`）：维护「当前可见的 `TYPE_APPLICATION` 窗口集合」，对每个窗口读取其 `packageName`（`AccessibilityWindowInfo.getRoot()` 的包名，或事件携带的包名 + windowId 映射）。任一窗口属于被锁应用且会话未解锁 → 锁定。
2. 锁定形态：**全屏盾**（简单、安全）。代价是用户在分屏另一侧的操作也被挡住；产品上可接受（先解锁再使用）。若要「只遮被锁那一半」，需要 `attachAccessibilityOverlayToWindow`（API 34）按窗口遮罩，但**输入是否被拦截未确认**，且 Android 15+ 分屏任务/窗口行为持续变化 [未确认/需实测]。
3. `TYPE_SPLIT_SCREEN_DIVIDER` 窗口可辅助判断当前处于分屏模式，用于 UI 提示与测试。
4. 自由窗口（桌面窗口/悬浮窗模式）同理：按窗口 bounds 判定是否可见、是否有被锁应用的窗口；必要时全屏遮挡。
5. 兼容性：分屏/桌面窗口是 Android 16 大屏重点方向（自适应强制），必须纳入测试矩阵。

### 4.3 画中画（PiP）

**问题**：被锁应用进入 PiP 后，用户切到别的应用，PiP 小窗持续显示被锁应用内容——这是**最容易被忽视的旁路**。

**对策**

1. 检测：`getWindows()` 中某 `TYPE_APPLICATION` 窗口属于被锁应用且 `isInPictureInPictureMode() == true` 即为 PiP；再用 `getLayer()`/`getBoundsInScreen()` 判断它相对其他窗口的层级与位置（是否还在屏幕上、是否被别的窗口盖住）。API 26+ 直接可用，无需按 bounds 猜类型。[官方文档：AccessibilityWindowInfo#isInPictureInPictureMode](https://developer.android.com/reference/android/view/accessibility/AccessibilityWindowInfo#isInPictureInPictureMode())
2. 处理选项（按产品策略选）：
   - **全屏锁定**：只要存在可见的被锁应用 PiP 窗口 → 显示全屏盾；用户在解锁前无法操作其他应用。最安全、体验最重。
   - **定向遮蔽**：用 SAW overlay 按 PiP bounds 放置不透明遮罩（overlay 层 11 高于应用窗口）；是否位于 PiP 之上需实测；优点是不影响其他应用使用，缺点是无法阻止用户拖动/关闭遮罩、点击穿透等。
   - **root 增强**：检测到被锁应用进入 PiP 时 `am force-stop`，直接消灭小窗（会杀后台，激进）。
3. 进入 PiP 的时机：Android 12+ 应用可主动 `enterPictureInPictureMode()`（用户手势/Home 时）。无障碍可观测到 `TYPE_WINDOW_STATE_CHANGED` 和被锁窗口保留可见；在退出应用/息屏/重锁时重新评估。
4. 建议 MVP 采用「检测到就全屏锁定/提示用户退出 PiP」，并在设置页提供「PiP 保护」开关（默认开，说明体验影响）。

### 4.4 工作资料（work profile）、多用户、私有空间

- **工作资料是独立 Android user（managed profile）**。无障碍服务按用户运行，主用户的服务无法观察/覆盖工作资料应用的窗口（跨用户隔离），第三方应用也没有跨资料窗口监控 API；工作资料内应用需要**在该资料内单独安装本应用并启用无障碍**（受企业策略限制）。[需实测/未确认：不同 OEM 工作资料表现]
- **多用户**：同上，每个用户需要单独配置；应用数据按用户隔离（本应用在各自用户下运行）。
- **私有空间（Private space，Android 15）**：Android 15 引入私有空间，其应用/通知在锁定时对系统其他部分不可见；第三方应用锁无法跨该空间工作，属于明确不支持项。[官方文档：Android 15 私有空间](https://developer.android.com/about/versions/15/features#private-space)
- 企业场景（Device Owner）：可以用 DO 的 `setUninstallBlocked`、`setScreenCaptureDisabled`、`setPermittedAccessibilityServices` 等做增强，但 **DO 仍不能替第三方做跨资料窗口监控**；DO 的部署门槛（设备预配置/企业）不适合消费者应用。
- 产品策略：设置页明确写「应用锁仅对当前用户/资料内应用生效；工作资料/私有空间/分身应用请分别配置」。

### 4.5 横竖屏切换、折叠屏与大屏

- **盾**：`WindowManager` overlay 用 `MATCH_PARENT` + `FLAG_LAYOUT_IN_SCREEN`；注册 `ComponentCallbacks.onConfigurationChanged`（Service 中）重新 `updateViewLayout`。Android 15 起 targetSdk 35+ 强制 edge-to-edge，overlay 坐标需按全屏处理，必要时处理 display cutout/insets。[官方文档：Android 15 行为变更](https://developer.android.com/about/versions/15/behavior-changes-15)
- **UnlockActivity**：不要锁定方向；`android:configChanges` 尽量不接管（让系统重建并用 `ViewModel` 保存 PIN 输入状态/失败计数）。Android 16 起 targetSdk 36 在 sw≥600dp 上忽略方向/可调整性限制；targetSdk 37 强制且不可 opt-out。[官方文档：Android 16 行为变更（targeting）](https://developer.android.com/about/versions/16/behavior-changes-16) [官方文档：Android 17 行为变更（targeting）](https://developer.android.com/about/versions/17/behavior-changes-17)
- **折叠屏/平板**：解锁页采用自适应布局（Material3 窗口尺寸类）；盾的内容仅需居中，尺寸自适应即可。
- 旋转期间可能出现「盾旧尺寸 → 新尺寸」的极短空窗：用 `MATCH_PARENT` + 不透明背景 + 不依赖具体尺寸的布局降低影响 [需实测]。

### 4.6 锁屏/解锁后回到前台

- 用户在被锁应用页面按电源键息屏 → 解锁手机 → 直接回到被锁应用：这个过程中**可能没有任何新的窗口状态事件**（窗口一直是可见的，只是被 Keyguard 覆盖），只在锁屏隐藏/显示时变化。若只靠窗口事件，会漏锁。
- 对策：
  1. 注册 `ACTION_SCREEN_OFF` / `ACTION_SCREEN_ON` / `ACTION_USER_PRESENT` 的**动态广播接收器**（放在 FGS 里；Android 8+ 对 manifest 隐式广播有限制，动态注册可用），并配合 `KeyguardManager.isKeyguardLocked()` 校验。[官方文档：广播限制](https://developer.android.com/develop/background-work/background-tasks/broadcasts) [官方文档：KeyguardManager](https://developer.android.com/reference/android/app/KeyguardManager)
  2. 在 `ACTION_SCREEN_OFF` 时清空会话并**保持/重上盾**（SAW 盾在锁屏之下，不会遮挡锁屏；解锁后盾仍在，用户看到解锁页）。
  3. 在 `ACTION_USER_PRESENT`（或 Keyguard 状态变化监听）后 reconcile：若被锁窗口可见且会话已失效 → 确保盾存在。
  4. UsageStats 兜底：`UsageEvents.Event.KEYGUARD_SHOWN/KEYGUARD_HIDDEN/SCREEN_INTERACTIVE/SCREEN_NON_INTERACTIVE` 可作为交叉校验（需要 usage access）。[官方文档：UsageStatsManager](https://developer.android.com/reference/android/app/usage/UsageStatsManager)
- 注意：`ACTION_SCREEN_OFF` 在 Android 14 的「cached 应用广播延迟」优化下可能被延迟投递；应用处于 FGS/前台服务时影响较小，但必须以「下次前台检测」为最终防线。[官方文档：广播变更](https://developer.android.com/develop/background-work/background-tasks/broadcasts)

### 4.7 返回键 / Home 键

- **overlay 模式**：不设置 `FLAG_NOT_FOCUSABLE` 时 overlay 可获得焦点/接收按键？实践上 overlay 要接收 Back 需要可聚焦窗口和正确的输入配置；按钮/触摸是主路径。若 overlay 不持焦点，Back 会传给下层被锁应用（它可能退出页面/回桌面），但**屏幕仍被盾覆盖**，不会泄露内容；用户按 Home 则被锁应用退后台，顶层的 Launcher 窗口事件触发撤盾（目标已不可见）。
- **UnlockActivity 模式**：必须拦截 Back（`OnBackPressedDispatcher` 添加 callback 且不消费到 finish），否则 finish 后露出被锁应用；Home 允许（Activity 进后台，目标窗口被 Launcher 覆盖）。
- 从解锁页按 Home 再回到被锁应用：目标窗口回到前台会产生窗口事件 → 若会话仍未解锁 → 重新锁定。若刚解锁成功（会话有效），则不重复。
- 预测性返回（Android 16 起默认动画）：注意 `OnBackPressedCallback` 与 predictive back 的兼容，避免「侧滑返回」直接 finish 解锁页 [官方文档：Android 16 行为变更](https://developer.android.com/about/versions/16/behavior-changes-all)。
- 不推荐「禁用导航栏/按键」的 kiosk 式做法（需要 DO/锁任务模式，普通应用不可用）。

### 4.8 无障碍被系统关闭、Service 被杀死、悬浮窗权限被撤销

**检测信号**

1. `AccessibilityManager` 的状态监听 + `getEnabledAccessibilityServiceList()`/`getInstalledAccessibilityServiceList()` 检查自己的服务是否仍在启用列表；
2. `AccessibilityService.onUnbind()` / `onDestroy()` 回调（服务被关闭/被杀时可能触发，但不保证）；
3. 定期（WorkManager 15 分钟 + FGS 内 30–60 s 轻量自检）检查三项权限：无障碍启用、`Settings.canDrawOverlays()`、通知权限。
   [官方文档：AccessibilityManager](https://developer.android.com/reference/android/view/accessibility/AccessibilityManager) [官方文档：Settings#canDrawOverlays](https://developer.android.com/reference/android/provider/Settings#canDrawOverlays(android.content.Context))

**降级策略**

- 无障碍被关/不可用：**无法拦截**（除非用户还开了 UsageStats 且 SAW 有效，可做低频检测 + 盾，但延迟大、可靠性低）。正确做法是：
  1. 立即标记 `ProtectionState.Degraded(reason=ACCESSIBILITY_OFF)`；
  2. 常驻通知 + 应用内红色横幅：「应用锁已暂停，点击重新开启」→ 深链无障碍设置；
  3. 所有会话失效（安全默认）；
  4. 若用户拒绝恢复，不静默假装保护中（避免误导）。
- 悬浮窗权限被撤销：无法用 overlay 遮挡；UnlockActivity 路线在部分场景仍可启动（BAL 例外消失，系统可能拦截；Android 15 起可见窗口例外的判定更严格），整体视为降级，同样提示用户。
- 服务被系统重建后：从持久化状态恢复，**默认全部重锁**，重新校验权限，必要时重新 addView。

### 4.9 「受限设置」（Restricted settings）与侧载

- Android 13+：从 Play 以外来源安装的应用，默认**不能启用无障碍服务/通知使用权等受限设置**；用户需在「设置 → 应用 → 本应用 → ⋮ → 允许受限制的设置」后重试。[Google 官方帮助](https://support.google.com/android/answer/12623953)
- 对本项目：内测/侧载很常见，必须在引导页内置**分步骤图文指引**（含「允许受限制的设置」入口），否则用户会卡在无障碍开关灰掉。
- 上架 Play 后无此限制，但 Play 对 AccessibilityService 有额外声明/披露要求（见 5.7）。
- 厂商侧（如 ESET/Kaspersky 的支持文档）也记录了同一机制，可作为用户指南参考 [社区经验：ESET KB8366](https://support.eset.com/kb8366)。

### 4.10 系统「应用信息 → 强行停止」

- 强停会杀死进程并把应用置于 stopped 状态：FGS、闹钟、Job、无障碍绑定全部失效；在用户再次主动打开本应用前，系统不会恢复。
- **无法防御**。可做的只有：
  1. 在应用内「安全中心」说明该风险；
  2. 进程下次启动时检测「上次运行时间跨度」并提示保护曾中断；
  3. 企业场景用 Device Owner 做更强管控（仍非绝对）。
- 竞品/SaaS 常宣传「防强停」，实际只能靠系统级/企业能力，普通应用不应承诺。

### 4.11 安全模式

- 安全模式只运行系统应用，本应用及其无障碍服务不会运行 → **无保护**。
- 无法防御；退出安全模式后恢复。可作为已知限制写入帮助页。

### 4.12 ADB / USB 调试 / root

- 拥有 ADB（或 root）的用户可执行：`pm clear`、`am force-stop`、`settings put secure enabled_accessibility_services`（shell 具备 `WRITE_SECURE_SETTINGS`）、`appops set ... SYSTEM_ALERT_WINDOW deny/allow`、`dumpsys`、卸载等，应用锁无法防御。
- 可做的仅是**感知与提示**：读取 `Settings.Global.ADB_ENABLED`，若开启则在首页提示「USB 调试已开启，应用锁可能被绕过」；不要尝试阻止（也无权限）。
- root 场景反而是本项目「增强能力」的来源（见 2.5/6.6），产品上应区分「root 增强」与「防 root 攻击」——后者不可能。

### 4.13 卸载、清除数据、应用分身/双开

| 项 | 结论 | 说明/对策 |
| --- | --- | --- |
| 卸载 | 无法防（消费者应用） | 只有 Device Owner 的 `setUninstallBlocked` 或系统应用/root 方案可限制；普通应用最多做「设备管理器」提醒（用户仍可解除） |
| 清除数据 | 无法防 | 配置被清空 = 回到初次使用；不要用「云端备份」规避（反而泄露锁列表） |
| 应用分身/双开（OEM） | 视实现，多为独立 user/容器 | 分身内应用需要对分身环境单独配置；本应用无法通用识别分身内目标包名 [需实测] |
| 虚拟空间/双开助手（Parallel Space 类） | 目标应用运行在容器 UID，窗口包名常为容器包名 | 可把容器应用加入锁定列表达到「锁整个容器」；无法精细到容器内某个应用 [需实测] |
| 第二空间/隐私空间（OEM） | 通常为独立 user | 同多用户：需在该空间单独安装/启用 |

### 4.14 OEM 后台限制与保活（重点工程现实）

| OEM / 系统 | 典型行为 | 用户需开启的设置 / 应用内引导 |
| --- | --- | --- |
| 小米 MIUI / HyperOS | 自启动管理、省电策略「智能限制后台」、内存清理会杀服务；无障碍/悬浮窗可能被回收 | 自启动允许；省电策略「无限制」；最近任务卡片下拉锁定；后台弹出界面权限；「显示在其他应用上层」 |
| 华为 EMUI / HarmonyOS | 应用启动管理默认自动管理、省电模式杀后台；DKMA 排名靠前 | 应用启动管理改为手动管理（允许自启动/关联启动/后台活动）；忽略电池优化 |
| OPPO/一加/realme ColorOS | 自启动、耗电管理、后台冻结 | 允许自启动；允许后台运行；关闭「智能省电」限制 |
| vivo/iQOO OriginOS | 自启动、后台高耗电、后台运行权限 | 自启动；后台高耗电允许；电池优化白名单 |
| 三星 One UI | 「睡眠应用/深度睡眠应用」会限制后台；「如果应用未使用则移除权限」可能回收权限 | 电池 → 后台使用限制设为「不受限制」；关闭「移除未使用应用权限」 |
| 原生 Android / Pixel | Doze/App Standby、电池优化 | 忽略电池优化（引导用户到设置页，避免直接请求受限权限） |
| 通用建议 | — | 常驻通知（FGS）+ 明确状态 + OEM 引导页 + 健康检查；不要依赖盲目自启动对抗 |

- 通用依据：Don't Kill My App! 对各家厂商后台策略的长期跟踪与评分（社区事实标准）[社区经验](https://dontkillmyapp.com/)。
- 注意：**不要**使用 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 直接弹系统白名单授权（Play 对「忽略电池优化」权限有政策限制/审核）；应引导用户进入 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` 设置页手动调整。[需核实 Play 具体条款]

### 4.15 分发与 Play Protect

- 带 `SYSTEM_ALERT_WINDOW` 的 APK 可能在安装/更新时触发 Play Protect 的「可能尝试访问敏感信息」警告甚至拦截（开源 AppLock 项目在 README 中明确记录了该现象并建议用户临时关闭 Play Protect）[社区经验：AppLock README](https://github.com/PranavPurwar/AppLock)。
- 上架 Play 时：需要在 Play Console 完成 AccessibilityService 权限声明 + 应用内显著披露；否则存在下架风险。[Play 政策](https://support.google.com/googleplay/android-developer/answer/10964491)
- 建议分发策略：Play 主渠道（合规声明、最小权限），F-Droid/内测渠道（功能完整，含 root 增强）。

---

## 5. 平台行为变化（Android 12 → 17，只写有官方依据的内容）

> 以下只列与本项目相关的变化；「影响」列是本项目的工程结论。

### 5.1 Android 12（API 31）

| 变化 | 官方事实 | 对本项目影响 |
| --- | --- | --- |
| 不可信触摸被阻止（Untrusted touch） | 若遮挡窗口来自其他 UID 且让触摸穿透、遮挡不透明度 > 0.8，系统阻止触摸下发；无障碍窗口/IME/助手窗口属于可信窗口，`TYPE_APPLICATION_OVERLAY` 不可信 [官方文档] | 盾必须自己消费触摸；「透明穿透式监控」不可行 |
| 精确闹钟权限 | 使用精确闹钟需声明 `SCHEDULE_EXACT_ALARM`（后续版本继续收紧）[官方文档] | 本方案**不需要**精确闹钟（3.8 惰性 deadline），不要申请 |
| 通知 trampoline 限制 | 用户点击通知后，应用不能再通过 Service/BroadcastReceiver 中转到 Activity；应直接用 `PendingIntent.getActivity` [官方文档] | 若做通知入口，直接指向 Activity |
| SplashScreen API | Android 12 统一启动画面（系统 starting window）[官方文档] | 冷启动时先出现应用图标/名称的 splash，属于可接受暴露；盾尽量盖住 |
| `android:exported` 必须显式声明 | targetSdk 31+ 含 intent-filter 的组件必须声明 exported [官方文档] | Manifest 注意（UnlockActivity/AccessibilityService/BootReceiver） |

来源：[Android 12 行为变更（所有应用）](https://developer.android.com/about/versions/12/behavior-changes-all)、[Android 12 行为变更（targeting）](https://developer.android.com/about/versions/12/behavior-changes-12)。

### 5.2 Android 13（API 33）

| 变化 | 官方事实 | 影响 |
| --- | --- | --- |
| 通知运行时权限 `POST_NOTIFICATIONS` | Android 13 引入；FGS 仍需提供通知，但用户拒绝后通知可能不在通知栏展示（Task Manager 可见）[官方文档] | 常驻通知/告警需要请求权限；拒绝时降级用应用内状态 + Tile |
| 侧载受限设置 | 非 Play 安装的应用启用无障碍/通知监听等受限设置前需用户「允许受限制的设置」[官方帮助] | 侧载引导必须包含该步骤 |
| 最近任务截图开关 API | `Activity.setRecentsScreenshotEnabled(false)`（仅本应用 Activity）[官方文档] | 可保护 UnlockActivity 自己的缩略图，不能保护其他应用 |
| 通知权限拒绝后的行为 | targetSdk 13+ 可以再次请求（12L 及以下被拒后不再弹）[官方文档] | 引导用户去系统设置开启 |

来源：[Android 13 行为变更（所有应用）](https://developer.android.com/about/versions/13/behavior-changes-all)、[通知运行时权限](https://developer.android.com/develop/ui/views/notifications/notification-permission)。

### 5.3 Android 14（API 34）

| 变化 | 官方事实 | 影响 |
| --- | --- | --- |
| FGS 类型强制 | targetSdk 34+ 必须为每个前台服务声明类型并申请对应权限；否则抛 `MissingForegroundServiceTypeException` 等 [官方文档] | 本应用用 `specialUse` + `FOREGROUND_SERVICE_SPECIAL_USE`（见 6.4） |
| 精确闹钟默认拒绝 | targetSdk 34+ 新安装默认不授予 `SCHEDULE_EXACT_ALARM`；`USE_EXACT_ALARM` 仅限闹钟/日历类 [官方文档] | 不申请、不用 |
| 全屏 Intent 收紧 | `USE_FULL_SCREEN_INTENT` 仅通话/闹钟类应用可用，Play 会撤销不符合者的默认权限 [官方文档] | 不用它启动解锁页 |
| 隐式 Intent/PendingIntent 限制 | targetSdk 34+ 隐式 Intent 只送达 exported 组件；可变 PendingIntent 必须指定组件/包 [官方文档] | 内部组件显式 Intent；PendingIntent 用 `FLAG_IMMUTABLE` + 显式组件 |
| 动态注册 receiver 必须声明导出标志 | targetSdk 34+ `registerReceiver` 需 `RECEIVER_EXPORTED`/`RECEIVER_NOT_EXPORTED`（仅系统广播例外）[官方文档] | FGS 内注册屏亮/屏灭/解锁广播时注意 |
| 更安全的动态代码加载 | targetSdk 34+ 动态加载的 DEX/JAR 必须只读 [官方文档] | 不用动态加载（本项目无插件化需求） |

来源：[Android 14 行为变更（所有应用）](https://developer.android.com/about/versions/14/behavior-changes-all)、[Android 14 行为变更（targeting）](https://developer.android.com/about/versions/14/behavior-changes-14)、[FGS 类型要求](https://developer.android.com/about/versions/14/changes/fgs-types-required)、[前台服务类型](https://developer.android.com/develop/background-work/services/fgs/service-types)。

### 5.4 Android 15（API 35）

| 变化 | 官方事实 | 影响 |
| --- | --- | --- |
| BAL 加固（targetSdk 35+） | 阻止非可见窗口被计入 BAL 例外；PendingIntent creator 默认不再授予 BAL 权限；禁止向他人 task 插入 Activity；top Activity finish 规则调整 [官方文档] | 3.2 节策略：先让盾可见再 startActivity；不依赖他人 task |
| 持 SAW 权限启动 FGS 的例外收窄 | targetSdk 35+：应用需同时有 **可见的 overlay 窗口** 才能凭 SAW 从后台启动 FGS，否则 `ForegroundServiceStartNotAllowedException` [官方文档] | 启动 FGS 的顺序：先 addView 可见 overlay，再 startForeground；或用 BOOT_COMPLETED（specialUse 不在限制列表） |
| BOOT_COMPLETED 启动 FGS 的限制 | 不允许从 BOOT_COMPLETED 启动 dataSync/camera/mediaPlayback/phoneCall/mediaProjection/microphone 类型的 FGS [官方文档] | `specialUse` 不在限制列表，允许 |
| edge-to-edge 默认强制 | targetSdk 35+ 默认全屏，需处理 insets [官方文档] | 盾/UnlockActivity 的 insets/裁切处理 |
| 私有空间 | Android 15 引入 Private space，内容对系统其余部分受限可见 [官方文档] | 明确不支持跨私有空间拦截 |

来源：[Android 15 行为变更（所有应用）](https://developer.android.com/about/versions/15/behavior-changes-all)、[Android 15 行为变更（targeting）](https://developer.android.com/about/versions/15/behavior-changes-15)。

### 5.5 Android 16（API 36）

| 变化 | 官方事实 | 影响 |
| --- | --- | --- |
| 大屏方向/可调整性约束被忽略 | targetSdk 36 起在 sw≥600dp 屏幕忽略 orientation/resizable/aspect ratio 约束（可临时 opt-out）[官方文档] | 解锁页必须自适应；盾使用全屏布局 |
| 预测性返回默认动画 | targetSdk 36 起 predictive back 系统动画默认开启 [官方文档] | UnlockActivity 的 Back 拦截需兼容 predictive back |
| 无障碍公告 API 弃用 | Android 16 弃用 `announceForAccessibility`/`TYPE_ANNOUNCEMENT` 等打断式公告 [官方文档] | 本应用不使用这些 API；无障碍策略层面无新增限制 |
| JobScheduler 配额/停止原因 | 与 FGS 并行的 Job 会计入配额等 [官方文档] | watchdog 用 WorkManager 时可能被延迟，不能作为正确性依赖 |
| 广播优先级不再跨进程保证 | manifest priority 不再跨进程保证 [官方文档] | 不要依赖有序广播顺序做事件调度 |

来源：[Android 16 行为变更（所有应用）](https://developer.android.com/about/versions/16/behavior-changes-all)、[Android 16 行为变更（targeting）](https://developer.android.com/about/versions/16/behavior-changes-16)。

### 5.6 Android 17（API 37）

| 变化 | 官方事实 | 影响 |
| --- | --- | --- |
| 大屏自适应强制 | targetSdk 37 在 sw≥600dp 上强制忽略方向/可调整性/宽高比约束，**移除 opt-out** [官方文档] | UnlockActivity/盾在大屏/折叠屏必须自适应（本项目 targetSdk 37 直接命中） |
| ContentCapture 关闭方式变更 | targetSdk 37：`ContentCaptureManager.setContentCaptureEnabled(false)` 不再生效；需用 `FLAG_SECURE` 阻止内容捕获/截屏 [官方文档] | 解锁页/盾用 `FLAG_SECURE`；不要依赖 ContentCapture API |
| BAL 继续加固 | `IntentSender.sendIntent()` 需要 sender 侧 BAL opt-in；BAL 相关 opt-in 收紧 [官方文档] | 3.2 节策略继续适用；不用 IntentSender 做拦截启动 |
| Activity 安全（ASM）可选加固 | 可用 `android:allowCrossUidActivitySwitchFromBelow="false"` 开启跨 UID 任务栈防护（target 37 opt-in）[官方文档] | 与本应用无直接冲突；可作为解锁页的额外加固（注意可能影响合法跨应用启动） |
| 其他（SMS OTP 延迟、本地网络权限、后台音频、远程视图内存等） | 与本项目无关 [官方文档] | — |

来源：[Android 17 行为变更（所有应用）](https://developer.android.com/about/versions/17/behavior-changes-all)、[Android 17 行为变更（targeting）](https://developer.android.com/about/versions/17/behavior-changes-17)。

### 5.7 无障碍服务与权限的政策/审核趋势（非版本 API，但同等重要）

- Play 自 2021-11 起要求含 AccessibilityService 的应用完成权限声明；`isAccessibilityTool` 只给真正服务残障用户的应用；非无障碍工具必须做**应用内显著披露 + 取得同意**，且不得将无障碍数据用于未声明用途；违规可导致下架/封号。[Play 政策：Use of the AccessibilityService API](https://support.google.com/googleplay/android-developer/answer/10964491)
- 自动化使用限制：允许「确定性、规则驱动」的自动化（本项目的「检测到被锁应用 → 展示解锁页」属于此列），禁止自主规划/执行动作的自动化；`isAccessibilityTool="true"` 才能豁免该禁令。[同上]
- 系统侧趋势（Android 12–17）：不可信触摸、BAL、FGS 类型、精确闹钟、全屏 Intent 都在持续收紧；无障碍服务本身没有出现「第三方 AppLock 可用的新特权」，反而 OEM/Play 的审核更严。工程上应把「无障碍 + overlay」视为**随时可能被平台收紧的依赖**，保持 overlay 解锁页（无 BAL）这条退路。

---

---

## 6. 推荐总体架构

### 6.1 组件清单

| 组件 | 类型 | 职责 | 是否 MVP 必需 |
| --- | --- | --- | --- |
| `AppLockAccessibilityService` | `AccessibilityService` | 接收窗口事件、维护「可见窗口集合」、驱动 `LockEngine`；可使用无障碍 overlay token 作为无 SAW 时的备用遮挡 | ✅ |
| `LockEngine` | 应用内单例（内存状态机） | 唯一决策中心：前台/可见窗口 → 锁定/放行/撤盾/起解锁页；会话状态机；与 UI/服务解耦 | ✅ |
| `OverlayShield` | `WindowManager` overlay 管理 | 预创建盾 View、addView/removeView/updateViewLayout、配置变化、权限异常处理；Kotlin 侧封装为 `LockOverlayController` | ✅ |
| `UnlockActivity` | `FragmentActivity`（Compose） | PIN/手势/生物识别；`FLAG_SECURE`；独立 task、排除最近任务；拦截 Back；`onResume` 上报给 Engine | ✅ |
| `GuardForegroundService` | `Service`（`specialUse`） | 常驻保护状态、屏幕/解锁广播、低频 reconcile、健康自检、通知与快捷入口；是进程存活的主要手段 | ✅ |
| `BootCompletedReceiver` | `BroadcastReceiver` | `BOOT_COMPLETED` 后重启 FGS 与保护（`specialUse` 允许） | ✅ |
| `SessionStore` / `LockedAppsRepository` | DataStore + 包信息缓存 | 锁定列表、每应用重新上锁策略、解锁会话 deadline、最近退出时间；持久化 | ✅ |
| `AppListRepository` | `LauncherApps` + `PackageManager` | 列出用户可启动的应用（含图标/名称），避免 `QUERY_ALL_PACKAGES`；用于列表 UI 与包名校验 | ✅ |
| `WatchdogWorker` | `WorkManager` `PeriodicWorkRequest` | 15 分钟级别健康检查：无障碍是否启用、overlay 权限、FGS 是否存活；不承担正确性依赖 | 建议 |
| `GuardTileService` | `TileService`（可选） | 快捷开关「暂停/恢复保护」、状态展示；需要 `BIND_QUICK_SETTINGS_TILE` | 可选 P1 |
| `PermissionHealthMonitor` | 工具类 | 无障碍/overlay/通知/电池优化状态检测与深链设置页 | ✅ |
| `OemGuideRepository` | 静态配置 | 按 `Build.MANUFACTURER`/ROM 提供自启动/省电设置图文引导 | 建议 P1 |
| `RootBridge` | 可选（libsu） | root 增强：force-stop、dumpsys/logcat 通道、PiP/最近任务清理 | 可选 P2 |
| `DeviceAdminReceiver` | `DeviceAdminReceiver` | **不需要**。消费者场景下 Device Admin 无法阻止卸载、无法拦截窗口，只会增加用户困惑；仅企业 DO/PO 方案才有意义 | ❌ |

### 6.2 状态机

**全局保护状态**

```
              ┌──────────────┐  权限齐全+服务运行   ┌──────────────┐
  首次启动 →  │   Disabled   │ ───────────────────→ │    Active    │
              └──────────────┘                      └──────┬───────┘
                     ↑  用户关闭保护/权限缺失                │ 权限丢失/服务被关
                     └──────────────────────────────┐       ↓
                                              ┌──────────────┐
                                              │   Degraded   │
                                              └──────────────┘
```

**每应用/每次进入的锁定状态**

| 状态 | 触发事件 | 行为 | 迁移 |
| --- | --- | --- | --- |
| `Idle`（未拦截） | 顶层非被锁应用；或会话有效 | 确保无盾、无解锁页；维护 `leftAt` | 顶层变为被锁应用且未解锁 → `Shielding` |
| `Shielding`（遮挡中） | 被锁应用成为可见/顶层 | 立即显示盾；尝试启动 `UnlockActivity`；启动失败 800–1200 ms 后盾切换为完整 PIN UI | UnlockActivity `onResume` → `Prompting`；解锁成功 → `Unlocked`；被锁应用不可见 → `Left` |
| `Prompting`（解锁页显示） | UnlockActivity `onResume` | 移除盾（解锁页自身不透明）；等待 PIN/手势/生物识别结果 | 成功 → `Unlocked`；取消/按 Home → 重新评估（被锁应用仍可见则回 `Shielding`） |
| `Unlocked`（已解锁会话） | 验证成功 | 关闭解锁页；`unlockedUntil = now + n 分钟`（或 `IMMEDIATE` 时 null）；放行 | 顶层离开被锁应用 → `Left`；会话过期后再次可见 → `Shielding` |
| `Left`（已退出计时） | 顶层变为其他包名 | 记录 `leftAt = now`；`IMMEDIATE` 则清会话；撤盾 | 再次进入：未超时 → `Unlocked`；超时 → `Shielding` |
| 特殊情况：锁屏/息屏 | `ACTION_SCREEN_OFF` | 全部会话失效；若被锁应用仍是「最后前台」则保持盾（SAW 在锁屏之下） | `ACTION_USER_PRESENT` 后 reconcile → `Shielding` / `Idle` |
| 特殊情况：权限丢失 | 无障碍关闭 / overlay 撤销 | 进入 `Degraded`；清会话；通知用户 | 权限恢复 → `Active`，全部重锁 |

**判定伪逻辑**（要点：任何不确定都倾向锁定）

```
onTopOrVisibleWindowsChanged(visibleWindows):
    lockedVisible = visibleWindows.filter { type == APPLICATION && visible && pkg in lockedSet }
    if lockedVisible.isEmpty():  onLeftAll(); return
    if session.allowsLockedVisible(lockedVisible):  # 已解锁且在有效期内
        ensureNoShield(); return
    requestLock(first(lockedVisible))
```

### 6.3 进程与线程模型

- **单进程**：AccessibilityService、FGS、UnlockActivity 同进程（`com.monish.applocker`），共享 `LockEngine` 单例与内存会话，避免多进程状态同步复杂度。
- **线程**：
  - 无障碍回调、WindowManager、Activity 都在主线程；`LockEngine.handle*()` 同步轻量执行（包名比较、状态迁移），**禁止在回调里做 IO/首次 inflate/Binder 节点树遍历**。
  - 应用图标/名称、DataStore 读写放 `Dispatchers.IO`，结果回主线程更新 UI/盾内容（盾先显示占位）。
  - 事件风暴用 `mainHandler.postDelayed(runnable, 16–32ms)` 合并，避免一帧多次 add/remove。
  - FGS 的 reconcile 用主线程 `Handler` 定时（仅屏幕点亮且保护 Active 时）；屏幕灭时停止。
- **进程被杀/服务重建**：
  - FGS 用 `START_STICKY`；无障碍服务由系统绑定（进程重启后是否自动重连需实测 [需实测]）。
  - 启动时从 DataStore 恢复，**默认全部重锁**；重新校验权限；重新 addView（若之前有盾）。
  - 不做「用闹钟/Job 保证解锁计时」的设计；计时是惰性计算（3.8）。
- **内存/性能**：窗口事件回调里只做 `packageName` 字符串与 `windowId` 映射；`getWindows()` 只在高频事件触发时按需调用，并做 100–300 ms 节流；`AccessibilityWindowInfo.getRoot()` 是 Binder 调用，**必须缓存 windowId → packageName**，避免每次 reconcile 遍历全部窗口 root。

### 6.4 Manifest 权限清单与理由

| 权限 / 声明 | 级别 | 理由 | 备注 |
| --- | --- | --- | --- |
| `android.permission.BIND_ACCESSIBILITY_SERVICE` | 服务级（system 持有） | 无障碍服务必需 | 服务声明 `android:permission=...`，`exported="true"` |
| `android.permission.SYSTEM_ALERT_WINDOW` | 特殊权限（用户授予） | 全屏盾/降级解锁 UI；同时是 BAL 例外 | 用 `Settings.canDrawOverlays()` 校验；深链 `ACTION_MANAGE_OVERLAY_PERMISSION` |
| `android.permission.FOREGROUND_SERVICE` | normal | 前台服务基础权限 | — |
| `android.permission.FOREGROUND_SERVICE_SPECIAL_USE` | normal | `specialUse` FGS 类型必需 | Manifest `<service android:foregroundServiceType="specialUse">` + `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" .../>`，Play 审核需填写用途 |
| `android.permission.POST_NOTIFICATIONS` | runtime（13+） | 常驻通知/暂停告警/解锁入口 | 拒绝时仍可跑 FGS（通知在 Task Manager 可见），但不要假设用户能看到通知 |
| `android.permission.RECEIVE_BOOT_COMPLETED` | normal | 开机恢复保护 | 配合 BootReceiver；`specialUse` 允许从 BOOT_COMPLETED 启动 FGS |
| `android.permission.PACKAGE_USAGE_STATS` | 特殊权限（用户授予） | 仅兜底检测模式使用 | 在设置中显式说明；不授予则仅用无障碍 |
| `android.permission.USE_BIOMETRIC` | normal | AndroidX BiometricPrompt | 通常由库自动合并；`BiometricManager.canAuthenticate()` 判定可用性 |
| `<queries>`（MAIN/LAUNCHER intent） | manifest | 包可见性：枚举用户可启动应用 | **不要**声明 `QUERY_ALL_PACKAGES`（Play 受限）；优先 `LauncherApps.getActivityList()` |
| `android.permission.QUERY_ALL_PACKAGES` | 特殊 | ❌ 不申请 | 用 LauncherApps 替代；如确需全应用列表，Play 需申报理由 |
| `android.permission.SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM` | 特殊 | ❌ 不申请 | 本方案不需要精确闹钟（3.8 惰性 deadline）；Android 14 起默认拒绝且 Play 限制用途 |
| `android.permission.USE_FULL_SCREEN_INTENT` | 特殊 | ❌ 不申请 | Android 14 起仅通话/闹钟类应用可用 |
| `android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 特殊 | ❌ 不申请 | Play 限制；改为引导用户到电池优化设置页 |
| `android.permission.READ_PHONE_STATE` | runtime | ❌ 不需要 | 用窗口/包名变化区分来电界面即可 |
| `android.permission.BIND_QUICK_SETTINGS_TILE` | 服务级 | 可选 QSTile | `exported="true"` + intent-filter `android.service.quicksettings.action.QS_TILE` |

**关键 Manifest 片段**

```xml
<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED" />
<uses-permission android:name="android.permission.PACKAGE_USAGE_STATS" />
<uses-permission android:name="android.permission.USE_BIOMETRIC" />

<queries>
    <intent>
        <action android:name="android.intent.action.MAIN" />
        <category android:name="android.intent.category.LAUNCHER" />
    </intent>
</queries>

<service
    android:name=".service.AppLockAccessibilityService"
    android:exported="true"
    android:label="@string/acc_service_label"
    android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
    <intent-filter>
        <action android:name="android.accessibilityservice.AccessibilityService" />
    </intent-filter>
    <meta-data
        android:name="android.accessibilityservice"
        android:resource="@xml/accessibility_service_config" />
</service>

<service
    android:name=".service.GuardForegroundService"
    android:exported="false"
    android:foregroundServiceType="specialUse">
    <property
        android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
        android:value="app_lock_guard" />
</service>

<receiver
    android:name=".receiver.BootCompletedReceiver"
    android:exported="true">
    <intent-filter>
        <action android:name="android.intent.action.BOOT_COMPLETED" />
    </intent-filter>
</receiver>

<activity
    android:name=".ui.unlock.UnlockActivity"
    android:exported="false"
    android:excludeFromRecents="true"
    android:launchMode="singleTask"
    android:taskAffinity="com.monish.applocker.lock"
    android:showWhenLocked="false"
    android:turnScreenOn="false" />
```

`res/xml/accessibility_service_config.xml`：

```xml
<accessibility-service xmlns:android="http://schemas.android.com/apk/res/android"
    android:accessibilityEventTypes="typeWindowStateChanged|typeWindowsChanged"
    android:accessibilityFeedbackType="feedbackGeneric"
    android:accessibilityFlags="flagRetrieveInteractiveWindows"
    android:canRetrieveWindowContent="true"
    android:notificationTimeout="50"
    android:isAccessibilityTool="false"
    android:description="@string/acc_description"
    android:summary="@string/acc_summary" />
```

> `isAccessibilityTool="false"` 是合规声明：本应用不是残障辅助工具，需按 Play 政策做显著披露（第 5.7 节）。`typeAllMask` 不需要，只会放大事件量。

### 6.5 关键 Kotlin 伪代码（检测 → 决策 → 拦截主循环）

**① 检测：AccessibilityService**

```kotlin
class AppLockAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                         AccessibilityEvent.TYPE_WINDOWS_CHANGED
            flags = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            notificationTimeout = 50
        }
        LockEngine.onAccessibilityReady(this)
        GuardForegroundService.ensureRunning(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // 主线程回调：只做轻量归一化，交给 Engine
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val pkg = event.packageName?.toString()
                if (pkg != null) LockEngine.onWindowStateChanged(
                    pkg = pkg,
                    cls = event.className?.toString(),
                    windowId = event.windowId,
                    eventUptime = event.eventTime
                )
            }
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                LockEngine.onWindowsChanged(
                    changes = event.windowChanges,
                    snapshot = windowsSnapshot()
                )
            }
        }
    }

    /** 轻量快照：windowId → (pkg, bounds, layer, active, pip)，避免在回调里做节点树遍历
     *  getWindows() 只返回可交互窗口且按 layer 降序；分屏两侧都会出现，非焦点侧不一定 active */
    private fun windowsSnapshot(): List<WinSnap> =
        windows.orEmpty()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { w ->
                val pkg = LockEngine.cachedPackageOf(w.id)
                    ?: runCatching { w.root?.packageName?.toString() }.getOrNull()
                pkg?.let {
                    WinSnap(
                        windowId = w.id, pkg = it,
                        bounds = Rect().also(w::getBoundsInScreen),
                        layer = w.layer, active = w.isActive,
                        pip = w.isInPictureInPictureMode
                    )
                }
            }

    override fun onUnbind(intent: Intent?): Boolean {
        LockEngine.onAccessibilityLost()
        return super.onUnbind(intent)
    }
}
```

**② 决策：Engine（单线程、状态唯一来源）**

```kotlin
object LockEngine {
    private val main = Handler(Looper.getMainLooper())
    private var state: LockState = LockState.Idle
    private var currentPkg: String? = null
    private var lastWindows: List<WinSnap> = emptyList()

    /** 事件入口（无障碍） */
    fun onWindowStateChanged(pkg: String, cls: String?, windowId: Int, eventUptime: Long) {
        if (pkg == ownPackage || pkg in SYSTEM_UI_PKGS) return
        currentPkg = pkg
        scheduleEvaluate()
    }

    fun onWindowsChanged(changes: Int, snapshot: List<WinSnap>) {
        lastWindows = snapshot
        scheduleEvaluate()
    }

    private fun scheduleEvaluate() {
        main.removeCallbacks(evaluateRunnable)
        main.postDelayed(evaluateRunnable, DEBOUNCE_MS) // 16–32ms 合并
    }

    private val evaluateRunnable = Runnable { evaluate() }

    fun evaluate() {
        if (!protectionActive()) { overlay.hide(); return }
        val visibleLocked = lastWindows.filter {
            it.pkg in repo.lockedPackages && it.visible && it.pkg != ownPackage
        }
        if (visibleLocked.isEmpty()) { onNoLockedVisible(); return }
        val pkg = visibleLocked.first().pkg
        if (session.allows(pkg, now())) { overlay.hide(); return } // 已解锁会话有效
        requestLock(pkg)
    }

    private fun requestLock(pkg: String) {
        if (state == LockState.Shielding && currentPkg == pkg) return
        state = LockState.Shielding
        val app = repo.appInfo(pkg)
        overlay.showShield(app)                 // 第一优先级：立即遮挡
        unlockLauncher.launch(pkg)              // 第二优先级：尝试 Activity（BAL 例外）
        main.postDelayed({                       // 失败兜底：盾升级为 PIN UI
            if (state == LockState.Shielding) overlay.showPinFallback(app)
        }, ACTIVITY_TIMEOUT_MS)                 // 800–1200ms，需实测调优
    }

    // UnlockActivity 生命周期回调（Application.registerActivityLifecycleCallbacks）
    fun onUnlockActivityResumed(pkg: String) { state = LockState.Prompting; overlay.hide() }
    fun onUnlockSuccess(pkg: String) {
        session.markUnlocked(pkg, now(), repo.relockPolicy(pkg))
        state = LockState.Unlocked
        overlay.hide(); unlockLauncher.finishAll()
    }
    fun onUnlockCancelled(pkg: String) { state = LockState.Shielding; overlay.showPinFallback(repo.appInfo(pkg)) }

    // 顶层离开被锁应用
    private fun onNoLockedVisible() {
        currentPkg?.let { session.markLeft(it, now(), repo.relockPolicy(it)) }
        if (state != LockState.Idle) { state = LockState.Idle; overlay.hide() }
    }

    fun onScreenOff() { session.invalidateAll(); currentPkg = null; overlay.hide() }
    fun onUserPresent() { scheduleEvaluate() }
    fun onAccessibilityLost() { state = LockState.Degraded(AccessibilityLost); overlay.hide() }
}
```

**③ 遮挡：预创建盾 + overlay**

```kotlin
class LockOverlayController(private val app: AppCompatActivity /* 用 app context */) : ComponentCallbacks {
    private val wm = app.getSystemService(WindowManager::class.java)
    private var view: View? = null
    private var shown = false
    private val params = WindowManager.LayoutParams(
        MATCH_PARENT, MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        // 不设 NOT_TOUCHABLE / NOT_TOUCH_MODAL：全屏消费触摸
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        WindowManager.LayoutParams.FLAG_SECURE,
        PixelFormat.OPAQUE
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        alpha = 1f
    }

    fun showShield(info: AppInfo) {
        if (!Settings.canDrawOverlays(app)) { LockEngine.onOverlayRevoked(); return }
        if (view == null) view = buildShieldView(app, info)   // 提前 inflate
        if (!shown) {
            try { wm.addView(view, params); shown = true }
            catch (e: WindowManager.BadTokenException) { LockEngine.onOverlayRevoked() }
        }
    }
    fun hide() { if (shown) { runCatching { wm.removeView(view) }; shown = false } }
    // onConfigurationChanged：updateViewLayout + 重排盾内容
}
```

**④ 解锁页：Activity + Biometric**

```kotlin
class UnlockActivity : FragmentActivity() {
    private val pkg by lazy { intent.getStringExtra(EXTRA_PKG)!! }
    private lateinit var prompt: BiometricPrompt

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setFlags(FLAG_SECURE, FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        setContentView { AppLockerTheme { UnlockScreen(pkg = pkg, onSuccess = ::onUnlocked) } }

        onBackPressedDispatcher.addCallback(this) { /* 拦截：不 finish */ }
        prompt = BiometricPrompt(this, mainExecutor, object : AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: AuthenticationResult) = onUnlocked()
            override fun onAuthenticationError(code: Int, msg: CharSequence) { /* 回退 PIN，保持解锁页 */ }
        })
        if (BiometricManager.from(this).canAuthenticate(BIOMETRIC_STRONG or BIOMETRIC_WEAK)
                == BIOMETRIC_SUCCESS) prompt.authenticate(promptInfo())
    }

    override fun onResume() { super.onResume(); LockEngine.onUnlockActivityResumed(pkg) }
    override fun onUserLeaveHint() { super.onUserLeaveHint() /* 允许 Home；回前台会重新评估 */ }

    private fun onUnlocked() { LockEngine.onUnlockSuccess(pkg); finishAndRemoveTask() }
}
```

**⑤ 常驻服务 + 屏幕/解锁广播 + 通知**

```kotlin
class GuardForegroundService : Service() {
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) = when (intent.action) {
            Intent.ACTION_SCREEN_OFF -> LockEngine.onScreenOff()
            Intent.ACTION_SCREEN_ON -> LockEngine.scheduleEvaluate()
            Intent.ACTION_USER_PRESENT -> LockEngine.onUserPresent()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(FGS_ID, buildNotification(), FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        startReconcileLoop()          // 1–2s 校验一次「可见被锁窗口 vs 盾状态」，屏幕灭时暂停
        return START_STICKY
    }
    override fun onDestroy() { unregisterReceiver(receiver); super.onDestroy() }
    companion object { fun ensureRunning(ctx: Context) { /* ContextCompat.startForegroundService */ } }
}
```

**⑥ BootReceiver / Watchdog / 可选 root**

```kotlin
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        if (ProtectionPrefs.enabled(ctx)) GuardForegroundService.ensureRunning(ctx)
    }
}

class WatchdogWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        if (!ProtectionPrefs.enabled(applicationContext)) return Result.success()
        if (!PermissionHealthMonitor.isAccessibilityEnabled(applicationContext)) {
            NotificationHelper.postProtectionPaused(applicationContext)
            return Result.success()
        }
        GuardForegroundService.ensureRunning(applicationContext)
        return Result.success()
    }
}

/** 可选 root 增强（P2） */
class RootBridge(private val shell: Shell) {
    fun forceStop(pkg: String) = shell.exec("am force-stop ${pkg.shellQuote()}")
    fun topActivity(): String? = shell.exec("dumpsys activity activities | grep -m1 topResumedActivity")
}
```

**⑦ reconcile 兜底（伪代码）**

```kotlin
private fun reconcile() {
    if (!screenOn || !protectionActive()) return
    val visible = accessibilityService.windows
        .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        .mapNotNull { w -> cachedPkg(w.id)?.let { p -> w.id to p } }
    val lockedVisible = visible.filter { (_, p) -> p in repo.lockedPackages }
    when {
        lockedVisible.isEmpty() && overlay.shown -> LockEngine.onNoLockedVisible()
        lockedVisible.isNotEmpty() && !overlay.shown && !session.allows(lockedVisible.first().second)
            -> LockEngine.requestLock(lockedVisible.first().second)
    }
}
```

### 6.6 首次使用与授权引导（顺序很重要）

1. **显著披露页**（Play 要求）：说明为什么需要无障碍（检测前台应用）、会读取哪些数据（仅包名/窗口状态，不采集内容），需用户主动同意。
   [Play 政策：Use of the AccessibilityService API](https://support.google.com/googleplay/android-developer/answer/10964491)
2. **无障碍服务**：深链 `Settings.ACTION_ACCESSIBILITY_SETTINGS`；**侧载**安装时先引导「允许受限制的设置」（第 4.9 节）。
3. **悬浮窗权限**：`Settings.canDrawOverlays()` + `ACTION_MANAGE_OVERLAY_PERMISSION`（带包名 URI）。
4. **通知权限**（Android 13+）：说明用于常驻保护状态与告警。
5. **电池优化 / OEM 后台设置**：按 `Build.MANUFACTURER` 展示图文引导（MIUI/ColorOS/OriginOS/EMUI/One UI 等，见 4.14）；不要直接请求「忽略电池优化」权限。
6. **设置锁屏凭据**：PIN（4/6 位）/ 手势 + 可选生物识别（`BiometricManager.canAuthenticate`）；凭据只用加盐哈希存储（如 PBKDF2/Argon2 + Android Keystore 保护），禁止明文/可逆加密。
7. **选择锁定应用**：`LauncherApps.getActivityList(null, Process.myUserHandle())` 列应用（含图标/名称/包名），分「已上锁/未上锁」两组，支持多选与每应用策略。
8. **启动保护**：`GuardForegroundService.ensureRunning()` + 无障碍就绪后 `Active`。
9. **首页/设置页常驻「保护状态」卡片**：Active / Degraded(原因) / Disabled，并给出修复入口；用户随时能确认保护是否真的在生效。

---

## 7. 可靠性分级（明确「能承诺」与「不能承诺」）

### 7.1 分级总表

| 环节 | 等级 | 说明 | 依据 |
| --- | --- | --- | --- |
| 常规应用启动/通知点击/deeplink 唤起 → 盾遮挡 | **高（≈99%+，视设备）** | 无障碍开启且 SAW 有效时，事件驱动；极端情况有 0–2 帧竞态，且 OEM 可能延迟/合并事件 | 3.4、第 4 节 |
| 解锁页显示/生物识别/PIN 体验 | **高** | 标准 Activity + AndroidX Biometric；失败回退 overlay PIN | 3.5 |
| 会话与「N 分钟后重锁」逻辑 | **高（架构内可保证）** | 惰性 deadline + 持久化，不依赖闹钟/Job；息屏默认重锁 | 3.8 |
| 解锁页/盾自身内容不泄露（截图/投屏/最近任务） | **高（本应用窗口范围内）** | `FLAG_SECURE` + `setRecentsScreenshotEnabled(false)` 只保护本应用 Activity | [官方文档] |
| 最近任务缩略图不泄露被锁应用内容 | **低（无公开 API）** | 只能策略性遮挡/root/DO 增强；不能承诺 | 3.6 |
| 分屏/自由窗口中被锁内容不可见 | **中** | 可检测并全屏锁定；「只遮半边」不可靠 | 4.2 |
| 画中画保护 | **中/低** | 可检测并遮挡，但窗口类型/层级/输入行为需逐 OEM 实测 | 4.3 |
| 锁屏解锁后立即恢复保护 | **中高** | 依赖广播/KeyguardManager + reconcile；cached 广播可能延迟 | 4.6 |
| 无障碍服务被关后仍保护 | **低（只能降级）** | 无检测则无拦截；UsageStats 兜底延迟大且仍缺 overlay 时无效 | 4.8 |
| OEM 后台保活 | **中（强依赖用户设置）** | FGS+通知+引导；MIUI/EMUI 等仍可能杀 | 4.14 |
| 工作资料/多用户/私有空间/分身 | **不支持** | 跨 user 隔离，第三方无跨资料窗口监控 API | 4.4/4.13 |
| 防强停/安全模式/ADB/root/卸载/清数据 | **不设防** | 平台与物理权限层面无法防；只能提示与事后恢复 | 4.10–4.12 |
| 检测延迟 0 帧无闪现 | **best-effort** | 公开 API 上限；需按机型验收 | 3.4 |
| 无 root 设备上的全部功能 | **高** | 核心路径不依赖 root | 2.5/6.1 |

### 7.2 用户关闭无障碍后的降级产品策略（建议按此实现）

1. **立即感知**：`AccessibilityManager` 监听 + 健康自检（≤60 s）+ `onUnbind` → `Degraded`。
2. **立即失效会话**：全部重锁，清空 shield（避免残留遮挡或误导）。
3. **明确告知**：高优先级通知：「应用锁已暂停：无障碍服务已关闭。点击重新开启」。同时首页顶部红色横幅；QSTile 图标变灰（若实现）。
4. **可选兜底模式（设置项，默认关）**：若用户同时授予了「使用情况访问」且 SAW 仍有效 → 启用 UsageStats 低频检测 + overlay 遮挡；在 UI 标注「兼容模式：可能有延迟，且无法拦截所有场景」。
5. **绝不静默失败**：`ProtectionState` 必须反映真实状态；避免「看起来在锁、实际没锁」。
6. **恢复后**：重新校验权限 → 全部重锁 → 显示「保护已恢复」提示。
7. **OEM 引导**：Degraded 状态时给出对应厂商的自启动/省电设置入口（4.14）。

### 7.3 建议的测试矩阵（验收用）

| 维度 | 用例 |
| --- | --- |
| 冷/热启动 | 桌面点击被锁应用（冷启动）、最近任务切回（热启动）、通知点击、deeplink 唤起 |
| 旁路 | 分屏（左右/上下）、PiP、旋转/折叠、锁屏后解锁返回、Home/Back、透明主题广告 Activity |
| 权限 | 无障碍关闭/重开、overlay 撤销/恢复、通知权限拒绝、侧载受限设置、电池优化 |
| 状态 | 立即上锁 / N 分钟重锁（超时/未超时/息屏）、多应用连续切换、服务进程被杀（`adb shell am kill`） |
| 机型 | 原生（Pixel/模拟器 Android 12–17）+ 小米/华为/OPPO/vivo/三星各一台，记录「目标首帧→盾可见」帧数与事件延迟日志 |
| 指标 | `event.getEventTime()` 延迟、盾上屏时间、可见内容帧数、漏锁率、误锁率、待机耗电（mAh/h） |

---

## 8. 未确认 / 需实测清单（写进研发计划，避免产品承诺）

1. **Android 15+ 上「可见 overlay 窗口」是否被官方计入 BAL 的「visible window」例外**（AOSP 有 visible/non-app-visible 分支，但 OEM 行为与 targetSdk 阈值需实测；SAW 权限例外本身在 AOSP main 是无条件的）。
2. **TYPE_ACCESSIBILITY_OVERLAY 在目标机型上是否真的位于锁屏/状态栏/来电之上**（AOSP layer 31 如此，但 OEM 可能调整；且 `ACTION_SCREEN_OFF` 后窗口是否仍可见需实测）。
3. **`attachAccessibilityOverlayToWindow/Display`（API 34）能否拦截被附着窗口的输入**（文档只说视觉 overlay；输入行为未确认）。
4. **`AccessibilityWindowInfo.isInPictureInPictureMode()` 在各 OEM/分屏+PiP 组合下是否准确**（API 26+ 有官方方法；`getLayer()`/`getBoundsInScreen()` 是否足以判定 PiP 仍可见，需实测）。
5. **无障碍服务进程被杀后系统自动重绑的时机与可靠性**（不同 OEM/版本差异大）。
6. **`TYPE_WINDOW_STATE_CHANGED` 与 `TYPE_WINDOWS_CHANGED(ADDED)` 的实际先后与端到端延迟分布**（需在目标机型 + 目标应用上测）。
7. **最近任务快照是否包含其他应用的 overlay**（即「盾在时快照是否仍拍到被锁应用内容」）。
8. **DeviceOwner `setScreenCaptureDisabled` 是否使最近任务缩略图变空白**（企业场景）。
9. **工作资料/多用户/私有空间/分身场景下无障碍的可见范围与包名表现**。
10. **各 OEM 的 Recents 实现（Launcher 版/SystemUI 版/厂商定制）下「锁定期保持盾」的用户体验与可行性**。
11. **`ACTION_SCREEN_OFF` 在 Android 14+ cached 状态下的投递延迟**（FGS 常驻时应较小）。
12. **使用 UsageStats 兜底时 `queryEvents` 的端到端延迟与耗电**（不同机型差异）。
13. **root 通道（logcat/dumpsys）的日志格式稳定性与延迟**；`am force-stop` 后最近任务条目/快照是否消失。
14. **`android:exported`/BOOT_COMPLETED receiver 在 targetSdk 37 + OEM 上的投递表现**（BOOT_COMPLETED 为 protected broadcast，系统可送达）。
15. **Android 17 上 `FLAG_SECURE` 对 ContentCapture/投屏/最近任务的实际覆盖范围**（文档只说阻止内容捕获；具体行为需实测）。

---

## 9. 参考资料

**官方文档（developer.android.com / Google 支持）**

- [Activity security（BAL 限制与例外）](https://developer.android.com/guide/components/activities/background-starts)
- [AccessibilityService API 参考](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService)
- [Create your own accessibility service](https://developer.android.com/guide/topics/ui/accessibility/service)
- [AccessibilityServiceInfo（事件/flag/notificationTimeout）](https://developer.android.com/reference/android/accessibilityservice/AccessibilityServiceInfo)
- [AccessibilityEvent（事件类型）](https://developer.android.com/reference/android/view/accessibility/AccessibilityEvent)
- [AccessibilityWindowInfo（窗口类型/bounds）](https://developer.android.com/reference/android/view/accessibility/AccessibilityWindowInfo)
- [WindowManager.LayoutParams（overlay 类型/FLAG_SECURE/不可信触摸）](https://developer.android.com/reference/android/view/WindowManager.LayoutParams)
- [UsageStatsManager](https://developer.android.com/reference/android/app/usage/UsageStatsManager) / [UsageEvents](https://developer.android.com/reference/android/app/usage/UsageEvents)
- [ActivityManager#getRunningTasks](https://developer.android.com/reference/android/app/ActivityManager#getRunningTasks(int))
- [Manifest.permission（PACKAGE_USAGE_STATS / SYSTEM_ALERT_WINDOW）](https://developer.android.com/reference/android/Manifest.permission)
- [Settings（canDrawOverlays / ACTION_MANAGE_OVERLAY_PERMISSION / ACTION_USAGE_ACCESS_SETTINGS）](https://developer.android.com/reference/android/provider/Settings)
- [NotificationListenerService](https://developer.android.com/reference/android/service/notification/NotificationListenerService)
- [前台服务类型](https://developer.android.com/develop/background-work/services/fgs/service-types)
- [Android 14 FGS 类型要求](https://developer.android.com/about/versions/14/changes/fgs-types-required)
- [通知运行时权限（POST_NOTIFICATIONS）](https://developer.android.com/develop/ui/views/notifications/notification-permission)
- [精确闹钟（SCHEDULE_EXACT_ALARM/USE_EXACT_ALARM）](https://developer.android.com/develop/background-work/services/alarms/schedule)
- [广播与隐式广播限制](https://developer.android.com/develop/background-work/background-tasks/broadcasts)
- [Activity#setRecentsScreenshotEnabled](https://developer.android.com/reference/android/app/Activity#setRecentsScreenshotEnabled(boolean))
- [KeyguardManager](https://developer.android.com/reference/android/app/KeyguardManager) / [Biometric 认证](https://developer.android.com/identity/sign-in/biometric-auth)
- [WorkManager PeriodicWorkRequest（最小 15 分钟）](https://developer.android.com/reference/androidx/work/PeriodicWorkRequest)
- [LauncherApps](https://developer.android.com/reference/android/content/pm/LauncherApps) / [包可见性](https://developer.android.com/training/package-visibility)
- [TileService](https://developer.android.com/reference/android/service/quicksettings/TileService)
- [DevicePolicyManager#setScreenCaptureDisabled](https://developer.android.com/reference/android/app/admin/DevicePolicyManager#setScreenCaptureDisabled(android.content.ComponentName,%20boolean))
- [点按劫持（Tapjacking）与 SYSTEM_ALERT_WINDOW 风险](https://developer.android.com/privacy-and-security/risks/tapjacking)
- [Android 12 行为变更（所有应用）](https://developer.android.com/about/versions/12/behavior-changes-all) / [（targeting）](https://developer.android.com/about/versions/12/behavior-changes-12)
- [Android 13 行为变更（所有应用）](https://developer.android.com/about/versions/13/behavior-changes-all)
- [Android 14 行为变更（所有应用）](https://developer.android.com/about/versions/14/behavior-changes-all) / [（targeting）](https://developer.android.com/about/versions/14/behavior-changes-14)
- [Android 15 行为变更（所有应用）](https://developer.android.com/about/versions/15/behavior-changes-all) / [（targeting）](https://developer.android.com/about/versions/15/behavior-changes-15) / [私有空间](https://developer.android.com/about/versions/15/features#private-space)
- [Android 16 行为变更（所有应用）](https://developer.android.com/about/versions/16/behavior-changes-all) / [（targeting）](https://developer.android.com/about/versions/16/behavior-changes-16)
- [Android 17 行为变更（所有应用）](https://developer.android.com/about/versions/17/behavior-changes-all) / [（targeting）](https://developer.android.com/about/versions/17/behavior-changes-17)
- [Google 帮助：Learn about restricted settings（Android 13+ 侧载受限设置）](https://support.google.com/android/answer/12623953)
- [Play 政策：Use of the AccessibilityService API](https://support.google.com/googleplay/android-developer/answer/10964491)

**AOSP 源码（平台实现事实）**

- [BackgroundActivityStartController.java（BAL 判定逻辑）](https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/services/core/java/com/android/server/wm/BackgroundActivityStartController.java)
- [WindowManagerPolicy.java（窗口层级 getWindowLayerFromTypeLw）](https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/services/core/java/com/android/server/policy/WindowManagerPolicy.java)
- [WindowManagerService.java（sanitizeWindowType / overlay token / checkAddPermission 调用）](https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/services/core/java/com/android/server/wm/WindowManagerService.java)
- [AccessibilityService.java（AccessibilityContext / overlay window token）](https://cs.android.com/android/platform/superproject/main/+/main:frameworks/base/core/java/android/accessibilityservice/AccessibilityService.java)

**社区与开源实现（经验参考，非官方）**

- [PranavPurwar/AppLock（开源 AppLock：无障碍 + overlay + 生物识别；README 记录 Play Protect 对 overlay 的警告）](https://github.com/PranavPurwar/AppLock)
- [Shizuku-API（shell/root 身份调用隐藏 API 的框架与限制）](https://github.com/RikkaApps/Shizuku-API)
- [libsu（root shell 库）](https://github.com/topjohnwu/libsu)
- [Don't Kill My App!（各 OEM 后台策略跟踪）](https://dontkillmyapp.com/)
- [ESET KB8366：Android 13 侧载应用无障碍限制与「允许受限制的设置」](https://support.eset.com/kb8366)

> 说明：社区链接仅用于印证工程经验/用户引导流程，不构成对具体行为的官方保证；正式实现前请按第 8 节清单在目标机型上实测。

---

## 附录 A：术语表

| 术语 | 含义 |
| --- | --- |
| BAL | Background Activity Launch，后台启动 Activity 限制 |
| SAW | `SYSTEM_ALERT_WINDOW` 权限 |
| FGS | Foreground Service，前台服务 |
| Recents | 最近任务/概览（Overview） |
| PiP | Picture-in-Picture，画中画 |
| DO/PO | Device Owner / Profile Owner（企业设备管理角色） |
| ASM | Activity Sandwich Mitigation（跨 UID 任务栈/任务劫持防护） |
| DMKMA | Don't Kill My App（OEM 后台策略社区项目） |

## 附录 B：本报告与产品需求的对齐检查

| 需求 | 本报告对应方案 | 备注 |
| --- | --- | --- |
| 已上锁/未上锁分组、圆角图标 + 开关 | `AppListRepository`（LauncherApps）+ Compose 列表（UI 细节见 `docs/research/md3-ui.md`） | 本报告不展开 UI |
| 打开即全屏解锁页（图标/应用名/已上锁/PIN/手势/生物识别优先） | 3.5 混合架构（盾 → UnlockActivity → 降级 overlay PIN）；BiometricPrompt 优先 | 生物识别失败自动回退 PIN |
| 解锁前任何方式不可见内容 | 第 4 节逐项对策 | 最近任务缩略图/工作资料等有明确限制，见 3.6/4.4 |
| 立即上锁 / N 分钟后重锁 | 3.8 会话状态机（惰性 deadline + 息屏重锁） | 无精确闹钟依赖 |
| 多选批量操作 | 与拦截层无关，纯 UI/数据操作 | — |
| root 增强 | 2.5 / 6.1 RootBridge 可选 P2 | 无 root 功能完整可用 |



---

## 附录 C：2026-11-29 真机实测更正

- 原文 §3.6 提到 root 下 `am force-stop` 可能移除最近任务条目：**实测不成立**。在 Android 17（Redmi）上：单独 `am force-stop` 后 task 仍保留在最近任务（Activities=[]），缩略图仍显示原内容；先 force-stop 再删快照文件才变空白。
- 实测可让最近任务卡片与缩略图一起消失的命令是 `su -c 'cmd activity stack remove <taskId>'`（root），代价是 task 被销毁、应用冷启动。
- 删除 `/data/system_ce/0/snapshots/<uuid>/<taskId>.*` 文件后，recent 画面不变（TaskSnapshotCache 内存命中）；重启桌面/`cmd activity idle-maintenance` 均无效，需框架/整机重启才可能生效（推断）。
- 详见 `docs/research/recents-thumbnail.md`。

