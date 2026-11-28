# 应用锁（AppLocker）功能可行性与实现方案研究

- 项目：`com.monish.applocker`（Compose / Material3；minSdk 31 = Android 12，compileSdk & targetSdk 37 = Android 17；AGP 9.3.3，Kotlin 2.2.10，Compose BOM 2026.02.01）
- 研究范围：Android 12（31）– Android 17（37），重点覆盖 31/33/34/35/36/37 的行为差异
- 研究时间：2026-11
- 证据分级：**[官方文档]** = developer.android.com / AOSP 官方文档；**[AOSP 源码]** = AOSP 实现（可 grep 复核的方法名）；**[社区经验]** = 知名开源项目 / StackOverflow / XDA 等非官方来源；**[需实测]** = 无可靠公开依据或依赖 OEM/版本，必须在目标机型上验证。
- 验证说明：除公开文档与 AOSP 源码外，本次在**一台 Android 17（API 37）真机**上做了只读 shell 复核（`cmd notification help`、`dpm help`、`pm help`、`cmd appops help`、`get-distracting-restriction` 等），未安装 APK、未修改设备设置。凡标「API37 实测」者仅指**命令/接口存在性**被复核，不代表具体行为已实测。
- 总原则（重要）：**所有客户端「应用锁」防护都属于 UX 层防线，root/ADB 用户可以绕过**。本报告会逐项说明能防住谁、防不住谁，UI 文案不应承诺「绝对安全」。

---

## 0. 结论速览

| 需求 | 无 root（普通权限） | root 下 | 核心限制 | 建议 |
|---|---|---|---|---|
| 显示通知（= 拦截该应用通知） | **只能 best-effort**：NotificationListenerService 收到后取消；会短暂闪现、ongoing/前台服务/媒体/通话类可能拦不住、监听被用户随时收回 | Android 13+ 可用 `pm revoke android.permission.POST_NOTIFICATIONS` **真拦截**（媒体会话、自管理通话仍豁免）；Android 12 需 `pm set-distracting-restriction --flag hide-notifications`（隐藏而非取消）或更深层方案 | 系统不提供第三方「预拦截」API；无 root 无法阻止通知被 enqueue | 无 root 用 NLS + 「尽力拦截」文案；root 作为增强项并按 Android 版本分流命令 |
| 允许卸载（root 下默认禁止卸载已锁应用） | **不可行**。第三方应用没有任何普通权限手段阻止别的应用被卸载 | **中等可行**：正规路径是 Device Owner + `setUninstallBlocked()`；root 可协助成为 DO；隐藏 API/文件系统改写在技术上可能但脆弱 | DO 要求设备无账号/无额外用户、副作用大、一台设备只有一个 DO；ADB/root 仍可能绕过 | 无 root 时开关灰色禁用并解释；root 下引导「增强模式（设备所有者）」；默认 block，开关打开才 allow |
| 应用内获取 root | — | 标准做法：libsu（6.0.0）+ `su` 授权弹窗 + RootService；Magisk / KernelSU / APatch 通用 | root 被拒/被隐藏/超时；OEM 弹窗差异；误报检测 | 独立「root 增强」设置页；以实际 `su` 请求结果为准，不做「已 root」的强断言 |
| 4/6 位 PIN、手势密码 | **完全可行** | — | 4–6 位 PIN 熵只有 13–20 bit，离线暴力可破；root 可绕过 | Keystore 信封加密 + Argon2id/PBKDF2 + 每凭据随机 salt + 失败限速 |
| 生物识别（优先于密码） | **完全可行**（androidx.biometric） | — | 人脸多为 Class 2（WEAK）；CryptoObject 只允许 STRONG；系统凭据 ≠ 应用内 PIN | `BIOMETRIC_WEAK` + 负向按钮「使用应用密码」，失败/取消回落到 App 内 PIN 键盘 |
| 每应用独立密码 | **可行** | — | 需求语义模糊（独立 PIN？独立手势？） | 每应用独立 salt+hash 凭据；改全局不影响独立；批量操作排除该项 |
| 关闭软件后上锁时间（立即 / 1–10 分钟） | **可行，且不必依赖精确闹钟** | — | 精确闹钟权限收紧；进程死亡/重启 | 语义定义为「离开应用后 N 分钟内免解锁」，用**惰性判定**（下次进入应用时比较时间戳），不申请 `SCHEDULE_EXACT_ALARM` |
| 多选批量操作 | **可行** | root 批量操作可合并为一次 su 会话 | 独立密码不能批量；派生状态一致性 | Room 事务 + 单一数据源 + 批量命令合并 |

---

## 1. 通知拦截

### 1.1 NotificationListenerService（NLS）能做什么、怎么授权

- NLS 是系统绑定的服务：manifest 中声明 `BIND_NOTIFICATION_LISTENER_SERVICE` 权限与 `android.service.notification.NotificationListenerService` intent-filter；服务必须等 `onListenerConnected()` 后再执行操作。**[官方文档]**
  <https://developer.android.com/reference/android/service/notification/NotificationListenerService>
- 关键权限不是运行时权限，而是**「通知使用权」特殊访问权限**，只能由用户在系统设置里授予，第三方 App 无法用代码直接申请。可跳转：
  `Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`（Activity Action: Show Notification listener settings）。**[官方文档]**
  <https://developer.android.com/reference/android/provider/Settings#ACTION_NOTIFICATION_LISTENER_SETTINGS>
- 自动化授权（仅 ADB/root 场景）：
  `adb shell cmd notification allow_listener <pkg>/<service>`（反向为 `disallow_listener`）。这是 AOSP shell 命令，Android 12 与 Android 17 均存在；本次在 API 37 真机用 `cmd notification help` 复核到该子命令。**[AOSP 源码 + API37 实测]**
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/notification/NotificationShellCmd.java>
- 用户可在系统设置里随时关闭「通知使用权」；`requestRebind()` 对未获用户授权的 listener 会失败。**[官方文档]**
- `onNotificationPosted` 从 Android N 起在主线程回调；服务被系统解绑后只能调用 `requestRebind(ComponentName)`。**[官方文档]**
- 监听器可被用户在设置中按「通知类型/应用」过滤（`META_DATA_DEFAULT_FILTER_TYPES`、`migrateNotificationFilter`），因此**不能假设一定能收到全部通知**。**[官方文档]**

### 1.2 取消通知的真实语义（AOSP）

- `cancelNotification(String key)` / `cancelNotifications(String[] keys)` / `cancelAllNotifications()` 都会走 `INotificationManager.cancelNotificationsFromListener`。AOSP 实现：
  - 单条取消：`cancelNotificationFromListenerLocked()` 设置 `mustNotHaveFlags = FLAG_ONGOING_EVENT`，即**带 `FLAG_ONGOING_EVENT` 的通知（典型：导航、媒体播放、带 `setOngoing(true)` 的前台服务、通话等）无法被 listener 取消**。**[AOSP 源码]**
  - 全部取消：`cancelAllLocked(..., mustNotHaveFlags = FLAG_ONGOING_EVENT | FLAG_NO_CLEAR)`（cancel-all 还额外排除 bubble）。**[AOSP 源码]**
  - 该实现与 Android 12/13/14 release 分支及 main 一致；**Android 12–17 均可按此理解**。**[AOSP 源码]**
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/notification/NotificationManagerService.java>
- 取消是「通知已经产生之后」的撤销，不是「阻止通知产生」。**先闪现再消失**（时长取决于 SystemUI 布局与 OEM，几十毫秒到数百毫秒）——这一点无官方文档可引，属 [社区经验][需实测]。
- 目标应用可以重发/更新通知；系统对通知 enqueue 有频率限制（AOSP `DEFAULT_MAX_NOTIFICATION_ENQUEUE_RATE = 5f`，即约 5 条/秒/包），但 listener 仍可能需要反复取消。**[AOSP 源码]**
- listener 断线重连后，可用 `getActiveNotifications()` 补取消已存在的通知（实现「重连后同步」）。**[官方文档]**
- **较新 Android（AOSP main；API 37 对应版本）新增监控信号**：对「近期（< 5 秒）通知被 listener 快速清除」会记录 AppOps `RAPID_CLEAR_NOTIFICATIONS_BY_LISTENER`（默认 allow，用于内容保护/恶意行为识别）。`cmd notification help` 在 API 37 真机上另有 `redact_otp_from_untrusted_listeners [true|false]`，说明不可信 listener 可能读不到 OTP 等敏感通知内容。对「按 key 取消」影响不大，但**大量/快速地清除别家通知可能被系统标记**，需实测其对上架审核与用户可见提示的影响。**[AOSP 源码 + API37 实测 + 需实测]**
- `NotificationListenerService.updateNotificationChannel()` 虽然 API 文档写了「用于反映用户对渠道的修改」，但 AOSP 强制 `verifyPrivilegedListener()`：只有**已关联的伴生设备（companion device）或通知助理（notification assistant）**才能改别家应用的渠道；普通 listener 调用会抛 `SecurityException`。**[AOSP 源码]** → 结论：**普通应用无法通过 listener 把目标应用的通知渠道改成「关闭」**。

### 1.3 进程存活与被系统杀

- NLS 由 NotificationManagerService 统一绑定，不需要自己做前台服务即可获得回调；系统在需要时会重新绑定（`onListenerDisconnected` 后 `requestRebind`）。**[官方文档]**
- 低内存设备（Android Q 及以下）上 listener 可能拿不到通知使用权/不被绑定；工作资料（work profile)中的 listener 会被系统忽略。**[官方文档]**（API 31+ 上主要是「被绑定/被杀后重绑」的问题）
- 无官方保活承诺。OEM（MIUI/HyperOS、ColorOS 等）对第三方后台限制会延迟/阻断绑定；可做的事：
  1. 用前台服务（FGS）提升进程优先级。Android 12+ 后台启动 FGS 受限，需在用户可见时启动；Android 14+ 必须声明 `foregroundServiceType`，若没有更贴切的类型只能用 `specialUse`，并在 Play Console 申报。**[官方文档]**
     <https://developer.android.com/develop/background-work/services/fgs/service-types>
  2. 引导用户把 App 加入 OEM「自启动/省电白名单」（社区经验，无统一 API）。
  3. 断线重连后用 `getActiveNotifications()` 补取消；但这期间新通知仍会亮屏/响铃。
- `onNotificationPosted` 在主线程回调；如需降低取消延迟，可把 `cancelNotification` 丢到后台线程尽快执行，但**无法消除首帧闪现**。

### 1.4 不可拦截 / 例外类别（重要，直接影响 UI 承诺）

- **媒体通知**：Android 13+ 即使目标 App 的通知运行时权限被拒，媒体会话（MediaSession）通知仍会显示——官方文档明确列为例外。**[官方文档]**
  <https://developer.android.com/develop/ui/views/notifications/notification-permission#exemptions>
- **自管理通话**：声明 `MANAGE_OWN_CALLS` + `ConnectionService` + `registerPhoneAccount()` 的 App，其 `Notification.CallStyle` 通知无需 `POST_NOTIFICATIONS` 权限。**[官方文档]**
- **前台服务（FGS）**：通知权限被拒时，FGS 通知不在通知栏显示，但用户仍能在系统「任务管理器」看到并停止它。**[官方文档]**
- **ongoing 通知**：AOSP 明确 listener 单条/全部取消都会跳过 `FLAG_ONGOING_EVENT`（见 §1.2）。**[AOSP 源码]**
- **Android 15+ 媒体通知不可清除**：AOSP main 中 `ENFORCE_NO_CLEAR_FLAG_ON_MEDIA_NOTIFICATION` compat change 会强制给 targetSdk ≥ 35 的 MediaStyle 通知加 `FLAG_NO_CLEAR`（用户不可滑动清除）。listener 路径的 `mustNotHaveFlags` 只含 `FLAG_ONGOING_EVENT`，理论上仍可能取消，但这属于实现细节，**必须以目标应用实测为准**。**[AOSP 源码][需实测]**
- **Android 15+ OTP 脱敏**：系统会阻止「不可信 App」的 NotificationListenerService 读取被识别为 OTP 的通知的未脱敏内容（companion device manager 等受信任应用豁免）。应用锁只需要通知的 key/包名来取消，不受影响；但如果未来做「通知内容审计」功能，必须先评估该限制。**[官方文档]**
  <https://developer.android.com/about/versions/15/behavior-changes-all#otp-redaction>
- 系统级通知（系统 UI、SystemUI、电话、告警等）通常无法取消或不允许取消。
- 其他限制：用户可对 listener 设置通知类型过滤；工作资料里的通知受 DPC 策略约束（`DevicePolicyManager` 可阻止工作资料通知被个人 listener 读取）。**[官方文档]**

### 1.5 root 下的「更底层」方案（逐条核实）

| 方案 | 命令/API | 版本适配 | 确定性 | 说明 |
|---|---|---|---|---|
| 撤销通知运行时权限 | `pm revoke <pkg> android.permission.POST_NOTIFICATIONS`；恢复 `pm grant` | **Android 13+**（API 33 起才有该运行时权限） | 高（官方 ADB 测试命令同一路径） | 官方文档把它列为模拟用户「不允许」的标准测试命令；等效于用户关闭「允许通知」。副作用：**撤销运行时权限会杀目标应用进程**（PermissionManager 撤销后 kill UID），需在 UI 说明。媒体会话/自管理通话仍豁免。**[官方文档]** |
| AppOps 关通知 | `cmd appops set <pkg> POST_NOTIFICATION ignore`（可选 `--uid`） | 版本相关，**争议大** | **低（Android 12 预计无效；13+ 未确认）** | 源码事实：Android 12 的 NMS 判定走 `PreferencesHelper` 的 importance（appops 只是被 Settings 开关写入，NMS 不读它）；Android 13+ 判定走 `PermissionHelper.hasPermission()`（运行时权限），`AppOpsService.setMode()` 不改写该权限；`--uid` 模式也只更新 runtime permission 的 `REVOKED_COMPAT` 标志，而权限检查不读取 appop。社区脚本仍在用（多用于 Android 13/14 的 degoogle），GitHub issue 也有「API 35 设置成功但无效」的报告。**必须实测，不要作为主路径**。**[AOSP 源码 + 社区经验 + 需实测]** |
| 系统级「隐藏通知」限制 | `pm set-distracting-restriction --flag hide-notifications <pkg>`；清除：`pm set-distracting-restriction <pkg>` | Android 12 起即有；API37 真机存在 | **中高（命令确实可用）**，但语义是「隐藏」不是「丢弃」 | AOSP 中该 flag 会让 NMS 在 enqueue 时 `setHidden(true)`、不进入通知栏展示，并把已存在通知标记为 hidden；清除 flag 后隐藏的通知会「重新出现」。需要 `SUSPEND_APPS` 权限（shell/root 可用）。不取消、不响铃（音量/震动是否完全抑制需实测），是 **Android 12 root 下最可用的系统级隐藏方案**。**[AOSP 源码: Android 12 NMS + PackageManagerShellCommand][需实测]** |
| 修改通知策略文件 | 直接改 `/data/system/notification_policy.xml` 等 | 全版本但极脆弱 | 未确认/不推荐 | 可改包/渠道 importance，但文件格式、加密/校验、system_server 缓存导致必须重启且容易变砖式不生效；不建议产品化。**[未确认]** |
| Magisk / LSPosed 模块 | hook `NotificationManagerService` 或 `AppOpsService` | 依赖 root 方案与 Android 版本 | 未确认/高风险 | 能做到真正「入队前丢弃」，但需要维护模块、版本兼容、用户安装模块；与「应用内一键开关」的体验不匹配，且应用商店/审核风险高。**[社区经验][未确认]** |
| 设备所有者（DO） | 无公开 API 可按包关闭通知 | — | 不适用 | DO 的公开能力里没有「禁止某应用发通知」；`setPackagesSuspended()` 会让应用不可用（不满足「应用可用但无通知」）。**[官方文档]**

结论：
- **Android 13+ + root：** `pm revoke POST_NOTIFICATIONS` 是唯一「官方语义」级的真拦截，优先使用；媒体/通话/FGS 任务管理器等例外必须写进 UI 说明。
- **Android 12 + root：** 没有 `POST_NOTIFICATIONS` 运行时权限；AOSP 12 中 appops 不是通知开关的数据源。可用 `set-distracting-restriction --flag hide-notifications` 做「系统级隐藏」（不是取消），或继续用 NLS 取消；真正的「入队前拦截」需要 hook/模块级别（未确认、不建议产品化）。
- **无 root：** 只有 NLS 取消 = best-effort。

### 1.6 替代方案评估

| 方案 | 能否做 | 结论 |
|---|---|---|
| 全局勿扰（DND） | `NotificationManager.setInterruptionFilter()` 需要「勿扰访问权」；且 **targetSdk 35+ 的应用不能再改全局 DND 状态/策略**，只能贡献 `AutomaticZenRule`（AOSP/Android 15 行为变更）。DND 本身是全局的，无法按应用 | 不满足「每应用」需求；Android 15+ 上更受限。不作为方案。**[官方文档]** |
| 修改通知渠道 | 第三方只能改自己渠道；NLS 的 `updateNotificationChannel` 需要 companion/assistant 特权（§1.2） | 不可行。**[AOSP 源码]** |
| 跳转系统设置让用户手动关 | `Settings.ACTION_APP_NOTIFICATION_SETTINGS` + `EXTRA_APP_PACKAGE`（官方 intent，可直接打开目标应用通知设置页） | 可作为无权限/无 root 时的兜底引导，UX 文案「前往系统设置关闭」；缺点是需要用户操作、无法程序化。**[官方文档]** |
| 通知助手（NotificationAssistant）角色 | 需要系统角色/特权，普通应用无法获得 | 不现实。 |

### 1.7 建议的 UI 文案（避免虚假承诺）

- 开关名称建议改为「**拦截通知**」或「**隐藏通知（尽力而为）**」，不要沿用容易误解的「显示通知」（开=阻止显示，语义反直觉）。
- 无 root 时副标题：
  - 「通过系统通知使用权，在本应用收到通知后立即清除。可能短暂闪现；媒体播放、通话、导航等持续通知可能无法拦截。」
  - 引导授权：「授予通知使用权」（跳 `ACTION_NOTIFICATION_LISTENER_SETTINGS`）；若被系统关闭：「通知使用权已被关闭，拦截失效」。
- root 且 Android 13+ 时：
  - 「已通过 root 撤销该应用的通知权限（系统级拦截）。媒体播放与通话通知按系统设计仍可能显示。」
  - 关闭拦截时提示：「将恢复该应用的通知权限（会重启该应用进程）」。
- root 且 Android 12 时：
  - 「已通过系统隐藏该应用的通知（root）；通知被系统暂存，取消拦截后可能重新出现。」
- 统一免责：「应用锁无法阻止 root/ADB 用户或系统级工具绕过。」（见 §4.4）

---

## 2. 卸载限制

### 2.1 正规途径只有一个：DevicePolicyManager（DO/PO）

- `DevicePolicyManager.setUninstallBlocked(ComponentName admin, String packageName, boolean uninstallBlocked)`：API 21+，**只能由 device owner、profile owner、被授予 `DELEGATION_BLOCK_UNINSTALL` 委托的包，或持有 `MANAGE_DEVICE_POLICY_APPS_CONTROL` 权限者调用**，否则 `SecurityException`；Android 14（UPSIDE_DOWN_CAKE）起有 `PolicyUpdateReceiver` 回执。**[官方文档]**
  <https://developer.android.com/reference/android/app/admin/DevicePolicyManager#setUninstallBlocked(android.content.ComponentName,%20java.lang.String,%20boolean)>
- **普通应用（无 root、无 DO/PO）无法调用**：这不是「权限没申请」的问题，而是该 API 的授权模型要求管理角色；`MANAGE_DEVICE_POLICY_APPS_CONTROL` 也不是普通应用可申请的普通权限。**[官方文档]**
- 系统层落实：`IPackageManager.setBlockUninstallForUser()` 需要 `DELETE_PACKAGES` 签名级权限（**[AOSP 源码: PackageManagerService]**）；删除包时 `DeletePackageHelper.deletePackageAsUser()` 发现 `getBlockUninstallForUser()` 为 true 就返回 `PackageManager.DELETE_FAILED_OWNER_BLOCKED`（**[AOSP 源码: DeletePackageHelper]**）。
  - 关键细节：默认 `pm uninstall <pkg>` 会带 `DELETE_ALL_USERS` 标志，AOSP 在 all-users 路径里仍会排除被 block 的用户并最终返回 `DELETE_FAILED_OWNER_BLOCKED`，**不会把被 block 的那份卸载掉**。也就是说常规 ADB `pm uninstall` **不能**绕过 DO 的卸载禁止。**[AOSP 源码 + 需实测（不同 OEM 可能改写）]**
  - root 用户仍可通过文件系统/清除 DO 配置等方式绕过（见 §2.4）。

### 2.2 如何获得 DO：ADB 或 root 均可（root 在 AOSP 里被视为 adb caller）

- 官方 ADB 命令（面向 DPC 开发/测试）：
  `adb shell dpm set-device-owner <admin-receiver-component>`；也可 `set-profile-owner`；`remove-active-admin` 要求清单里 `android:testOnly`。**[官方文档]**
  <https://developer.android.com/tools/adb#dpm>（Call device policy manager 一节）
- AOSP 源码关键点：`DevicePolicyManagerService.isAdb(caller) = isShellUid(caller) || isRootUid(caller)`。因此 **root 进程执行 `dpm set-device-owner` 与 adb shell 同权**，这是「root 下开启卸载保护」的官方代码路径依据。**[AOSP 源码]**
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/devicepolicy/java/com/android/server/devicepolicy/DevicePolicyManagerService.java>（`isAdb`、`checkDeviceOwnerProvisioningPreConditionLocked`）
- DO 设置的系统约束（来自 AOSP `checkDeviceOwnerProvisioningPreConditionLocked`）：
  - 设备上不能已有 device owner；目标用户不能已有 profile owner；
  - 已过 setup wizard 的设备：**不能存在非预创建/非 FOR_TESTING 的额外用户**；**不能存在不兼容账号**（通常理解为「设备上不能有账号」）；`testOnly` 管理组件在「账号兼容」时是特例（普通 release 应用不适用）。
  - 失败信息常见：`Not allowed to set the device owner because there are already some accounts on the device` / `...several users...`。**[社区经验: OwnDroid FAQ]**
- 实践要点：
  - 常规做法要求**设备未登录账号**（Dhizuku 官方 README 也建议设备初始化时不要登录账号）。**[社区经验]**
  - OwnDroid 声称自 v8.4 起在用 Shizuku/root 激活 DO 时会自动绕过账号限制；是否对所有 ROM 有效**未确认**。可能的思路包括临时 `settings put secure user_setup_complete 0`、冻结账号持有应用、删除账号等，均需实测。**[社区经验][需实测]**
  - 已 root 的设备也可以通过 Magisk 模块/root shell 执行 `dpm set-device-owner`；MIUI/HyperOS 上可能需要 root shell 而非普通 adb（`MANAGE_DEVICE_ADMINS` 限制）。**[社区经验]**
- **DO 的副作用（必须让产品/用户知情）**：
  - 一台设备只能有一个 DO；设置 DO 时系统会关闭备份服务（AOSP `setDeviceOwner` 中 `toggleBackupServiceActive(false)`），并加 `DISALLOW_ADD_MANAGED_PROFILE` 等用户限制；DO 卸载/转移都很麻烦。**[AOSP 源码]**
  - DO 意味着「设备被组织管理」，用户心理与商店合规成本高；家庭/个人用户设备不合适。**[社区经验]**
- 备选：把「极小的 DO/管理员组件」做成独立模块/伴侣 App，主 App 通过 `setDelegatedScopes(..., DELEGATION_BLOCK_UNINSTALL)` 获得别家应用卸载阻止能力。工程复杂度高，且 Play 对「个人设备管理」类 App 审核严格，**建议作为 v2 可选项，而不是首发方案**。**[官方文档: setUninstallBlocked / setDelegatedScopes][社区经验]**

### 2.3 「允许卸载」建议实现

需求原文：「允许卸载：开启后该应用允许被卸载；仅支持在提供 root 权限时关闭，否则显示灰色不可用状态」。
建议语义：

1. 默认（root 增强模式可用时）：**所有已锁定应用默认禁止卸载**（`setUninstallBlocked(admin, pkg, true)`）。
2. 打开「允许卸载」：`setUninstallBlocked(..., false)`，恢复用户可卸载。
3. 无 root / 未启用增强模式：开关**灰色禁用**，副文案：「需要 root 增强模式（设备所有者）才能限制其他应用被卸载；当前设备不支持。」
4. 实现路径优先级：
   - P0：**引导式 DO**：检测能否成为 DO（`dpm list-owners` 为空、无账号/无多用户）→ 用 root 执行 `dpm set-device-owner` → 成功后调用官方 API；失败给出具体原因。
   - P1（P0 不可行时）：root 隐藏 API `IPackageManager.setBlockUninstallForUser()`（`DELETE_PACKAGES` 签名权限；root 进程是否通过需实测）。**不推荐作为唯一实现**：未公开 API、Android 版本/厂商差异、随时可能被收紧。
   - P2（无 DO、root 也不可用）：只展示「本功能需 root，当前不可用」，绝不假装已保护。
5. 冲突提示：若设备已有 DO/PO（企业设备、Dhizuku 等），不要再尝试抢占；检测到已有 DO 时提示「设备已由其他应用管理」。
6. 「允许卸载」变更时应同步刷新列表状态图标，并写入审计日志（谁在何时改了策略）。

### 2.4 无正规途径的说明与 root 绕过声明

- 普通应用无法阻止别的应用被卸载（没有对应权限/API；`pm disable-user`、`pm hide`、`pm suspend` 都不是「阻止卸载」，只是禁用/隐藏/暂停）。本次在 API 37 真机复核 `pm help`：**不存在** `set-uninstall-blocked` 之类的 shell 子命令；AOSP `PackageManagerShellCommand` 同样没有该命令。**[API37 实测 + AOSP 源码]**
- 通过 ADB/root 绕过 DO 禁止卸载：
  - 普通用户从「设置」「Play 商店」发起卸载 → 系统返回 `DELETE_FAILED_OWNER_BLOCKED`，卸载失败（Play 商店具体提示文案需实测）。**[AOSP 源码][需实测]**
  - `adb shell pm uninstall`：默认 all-users 路径同样被拦（§2.1）。**[AOSP 源码][需实测]**
  - **root 用户**：可删除/修改 `/data/system/device_owner.xml`、`device_policies.xml`、`package-restrictions.xml` 等系统数据，或直接 `rm -rf /data/app/...`，或先让 DO 失效再卸载 → **客户端无法阻止 root**。**[社区经验]**
- 「防止被停用/清数据」：只有 DO 的 `setUserControlDisabledPackages()` 能阻止用户清除数据/强行停止指定应用（API 30+，DO/PO 或 `MANAGE_DEVICE_POLICY_APPS_CONTROL`）。无 DO 时，root 最多只能检测并重启自己的服务，不能阻止用户强行停止。**[官方文档 + AOSP 源码]**
  <https://developer.android.com/reference/android/app/admin/DevicePolicyManager#setUserControlDisabledPackages(android.content.ComponentName,%20java.util.List)>

### 2.5 其他 root 「卸载保护」旁路方案评估（均不推荐作为主实现）

| 方案 | 做法 | 问题 | 结论 |
|---|---|---|---|
| Magisk 模块转系统应用 | 把目标 App 的 APK 放进 `/system/app` 或 `/system/priv-app`（模块），系统应用只能「卸载更新」/停用 | 需重刷模块并重启；不可按开关即时恢复；写入系统分区侵入性极强；不同 ROM 分区布局不同 | 不做。**[社区经验][未确认]** |
| 卸载后自动重装（看门狗） | root 守护进程/广播监听 `PACKAGE_REMOVED`，从备份 APK 自动 `pm install` | 应用数据已被清除、用户明显感知；卸载→重装之间存在空窗；只能算「事后恢复」，不是需求的「防止卸载」 | 可做兜底提示，不作为功能承诺。**[社区经验]** |
| 直接改系统配置文件 | 改 `package-restrictions.xml` 的 block-uninstall 节点、或删除 DO 配置 | 文件格式/版本差异、system_server 缓存、需重启，改错可能破坏用户设备 | 禁止产品化。**[未确认]** |

---

## 3. root 获取与能力

### 3.1 应用内获取 root 的可行做法

- 技术栈：**[libsu（topjohnwu）v6.0.0，JitPack]**
  - `implementation "com.github.topjohnwu.libsu:core:6.0.0"`，可选 `:service`（RootService）、`:nio`；最低要求 Java 8。**[社区经验/官方 README]**
  - `Shell.setDefaultBuilder(Shell.Builder.create().setTimeout(10).setFlags(Shell.FLAG_REDIRECT_STDERR))` 预配置；
  - 申请：`Shell.getShell(callback)`（异步，避免主线程阻塞在 su 弹窗）；或 `Shell.cmd(...).exec()` 隐式触发；
  - 状态：`Shell.isAppGrantedRoot()` 返回 `Boolean`（`null`=尚未确定；`true` 需至少一个 root shell）；**不要用 `su` 二进制探测/Magisk 包名探测作为结论**；
  - 需要长期 root 进程时用 `RootService.bind(intent, connection)`（类似 Bound Service，跑在 root 进程，Binder IPC）。
  <https://github.com/topjohnwu/libsu> / <https://topjohnwu.github.io/libsu/>
- 兼容的 root 方案（对应 su 提供方）：
  - **Magisk**：MagiskSU 提供 root；Zygisk/模块体系。**[社区经验]** <https://github.com/topjohnwu/Magisk>
  - **KernelSU**：内核级 root（su 由内核模块提供，管理器授权）。**[社区经验]** <https://github.com/tiann/KernelSU>
  - **APatch**：基于 KernelPatch 的内核 root；支持类似 Magisk 的模块；SuperKey 权限高于 root。**[社区经验]** <https://github.com/bmax121/APatch>
- 检测策略建议：
  - 不展示「已 root」的自动检测结论；展示「**是否已授权 root**」三态：已授权 / 未授权（被拒） / 未检测到 root 或不可用。
  - 用户点「获取 root 权限」→ 后台线程 `Shell.getShell` → 超时（10s）→ 弹窗解释三种结果：
    - 已授权：显示绿色 + `su -c id` 返回的 uid=0 摘要（不要展示完整输出）；
    - 被拒绝：`Shell.isAppGrantedRoot() == false` → 「已在 root 管理器中拒绝。请在 Magisk/KernelSU/APatch 中重新允许本应用。」
    - 超时/不可用：`null` → 「未检测到可用的 root。请确认设备已 root，且未将本应用加入拒绝名单（DenyList/隐藏）。」
  - 部分 ROM 会把 su 用于系统功能（本次 API 37 真机 `/product/bin/su` 存在但未执行），因此「su 存在」≠「拿到了 root」。
- 安全：所有包名做严格校验（`^[a-zA-Z0-9_.]+$`），避免 shell 注入；root 命令只执行白名单命令；不要执行来自网络的命令；在 UI 明示 root 操作的风险与可逆方式。

### 3.2 哪些能力依赖 root：逐项确定性

| 能力 | 实现 | 确定性 | 备注 |
|---|---|---|---|
| 卸载限制 | DO + `setUninstallBlocked`；root 可协助成为 DO | **中**（AOSP 路径明确，但受设备账号/用户约束与 DO 副作用影响） | 见 §2 |
| 通知真拦截 | Android 13+ `pm revoke POST_NOTIFICATIONS` | **高**（官方语义） | 媒体/通话豁免、会杀目标进程 |
| 系统级隐藏通知 | `pm set-distracting-restriction --flag hide-notifications` | **中高**（AOSP 命令存在，语义为隐藏） | 适合 Android 12；清除后通知会重新出现 |
| 强制停止目标应用（回到桌面重新上锁） | `am force-stop <pkg>` | **高** | 需 `FORCE_STOP_PACKAGES`（shell/root 具备）；频繁使用可能被系统/用户察觉 |
| 后台保活 | RootService 守护 + Magisk `service.d`/`post-fs-data.d` 脚本拉起 | **中**（root 下可行，但需处理 SELinux/启动阶段；Magisk 模块方式社区常用，未确认所有设备） | 无 root 时只能 FGS+JobScheduler+OEM 白名单 |
| 防止被「设置-应用信息」强行停止/清数据 | DO `setUserControlDisabledPackages` | **高**（有公开 API），但仅 DO；root 不能阻止，只能恢复 | 见 §2.4 |
| 最近任务缩略图隐藏 | 无公开 API 能对「别家应用」设置 `FLAG_SECURE`；需无障碍悬浮遮罩、自绘覆盖或 Xposed/Magisk 模块 | **低/未确认** | root 本身不够；系统级改需模块，版本维护成本高 |
| 读取/修改别家权限 | `pm grant/revoke`、`cmd appops set`、`settings put ...` | **高**（命令能力），但**生效范围逐项不同**（见通知 appops 争议） | 不要用 root 改敏感权限后不恢复 |
| 查询前台应用 | root shell 轮询 `dumpsys activity` / `am stack list`，或 root 守护进程读 ActivityManager | **中高（但延迟/耗电/需适配版本）** | 比无障碍方案更隐蔽，但仍非实时 |
| 卸载/禁用/暂停别家应用 | `pm uninstall/disable-user/suspend` | **高** | suspend 会在系统 UI 出现「已暂停」提示（不适合应用锁场景） |
| 阻止自身被抓包/改机检测 | 客户端不可靠 | — | 不建议过度投入 |

### 3.3 商店政策风险（简要）

- **Google Play / Play Protect**
  - Play「Device and Network Abuse」政策禁止未授权地干扰其他应用/设备；有用户明示授权、核心功能的设备管理类场景存在解释空间。**[官方文档]**
    <https://support.google.com/googleplay/android-developer/answer/9888379>
  - Play Protect 的开发者指引明确把「**未经用户事先同意隐藏/阻止其他应用通知**」列入不允许行为（`Bind Notification Listener` 一节的 Not allowed 项），并点名「未获明确同意访问通知内容」；因此**通知拦截必须是用户逐应用显式开启、有清晰披露**。**[官方文档]**
    <https://developers.google.com/android/play-protect/warning-dev-guidance>
  - 通知使用权本身不是 Play「受限权限」列表中的一项，但审核对「通知读取/清除」类用途敏感；上架材料需说明「仅用于应用锁的通知拦截，不采集内容」。**[社区经验][需核实]**
  - 应用锁通常需要 `QUERY_ALL_PACKAGES`（列出全部应用）→ Play **受限权限**，需申报核心功能与使用理由。**[官方文档]**
    <https://support.google.com/googleplay/android-developer/answer/9888170>
  - 若用无障碍服务做前台应用检测：Play 对 `AccessibilityService` 有专门政策与披露要求（禁止用来绕过系统安全/隐私控制），`isAccessibilityTool` 不得虚假声明。**[官方文档]**
    <https://support.google.com/googleplay/android-developer/answer/10964491>
  - Device Owner 类个人设备管理 App 有在架先例（Dhizuku 在 Google Play），但审核门槛高；普通消费级 App 抢 DO 容易被拒/被移除。**[社区经验]**
- **国内应用商店（华为/小米/OPPO/vivo 等）**
  - 普遍对**root 权限、通知监听、无障碍、Device Owner**敏感；要求功能必要性与隐私合规说明（个人信息保护法）。root 相关功能通常只能旁路分发（官网/三方市场），不建议作为主渠道卖点。
  - 本次真机检测到系统已允许 11 个通知监听器（含第三方工具），说明通知监听在国产 ROM 上并非被禁，但**普通应用商店审核不透明**，以实际提审为准。**[需实测/社区经验]**

---

## 4. 密码与生物识别安全存储

### 4.1 威胁模型（先对齐预期）

- 4 位 PIN = 10^4 组合（约 13.3 bit），6 位 = 10^6（约 20 bit）。任何 KDF 都无法让 4 位 PIN 抵抗「拿到 hash 后的离线暴力」；真正的防线是：**Keystore 信封加密（hash 不裸奔）+ 失败限速 + 生物识别**。
- root 用户可以：hook 应用、读进程内存、直接调用 App 内部方法、清 App 数据（若未被 DO 保护）、甚至改系统。**客户端密码校验只能防「拿到手机但不会 root」的人**。报告与 UI 都要写清楚。
- 本方案不承诺抵御「设备已被 root/解锁 bootloader/被调试」的场景；也不承诺抵御系统级无障碍恶意软件。

### 4.2 存储方案对比与推荐

| 方案 | 依赖 | 抗 GPU/ASIC 离线 | 移动端成本 | 备注 |
|---|---|---|---|---|
| PBKDF2-HMAC-SHA256, 600k 迭代 | JDK/Android 自带 | 弱于内存硬 KDF，但调高迭代可接受 | 中（低端机几十~几百 ms） | OWASP 在 FIPS 场景推荐 600,000 次 HMAC-SHA-256；Android 平台对 `PBKDF2WithHmacSHA256` 支持需按 ROM 实测（SHA1 版肯定可用） |
| Argon2id | 需引入 `argon2kt`（native）或 BouncyCastle | **强**（内存硬） | 高（需调参） | OWASP 首选：m=19 MiB, t=2, p=1；注意低端机 ANR/耗时，需后台线程并做基准 |
| scrypt | BouncyCastle / 自实现 | 强 | 高 | OWASP 次选；Android 锁屏密码体系本身也用 scrypt 方向的设计 |
| SHA-256(salt+pin) 单次 | 自带 | 极弱 | 低 | **禁止**用于新设计（AOSP 自己也在从 legacy SHA-1/MD5 迁移） |

推荐（对本项目）：
1. **P0**：`PBKDF2WithHmacSHA256`，随机 16–32 字节 salt，迭代数写入记录（当前建议 300k–600k，按真机基准调到单次 ≤300ms），输出 32 字节；**每条凭据独立 salt**。
2. **P1（有 native 依赖预算时）**：`argon2id`（argon2kt），参数写入记录（m/t/p/version），用户无感迁移（下次成功验证时 rehash）。
3. **外层信封加密**：用 Android Keystore 生成不可导出的 AES-256-GCM 密钥（`AndroidKeyStore` + `KeyGenParameterSpec`），把 `{salt, hash, kdfParams, type}` 序列化后加密存储。Keystore 密钥无法被离线复制，能显著抬高「拖库/备份泄密」成本。**[官方文档: Keystore]**
   <https://developer.android.com/privacy-and-security/keystore>
4. **不要依赖 `androidx.security:security-crypto`**：其 1.1.0 已发布，但自 1.1.0-beta01（2025-06）起**全部 API 被标为 deprecated**，官方建议改用平台 API / 直接使用 Android Keystore；`EncryptedFile` 文档建议改用 `java.io.File` + 自行加解密。**[官方文档: AndroidX Security release notes]**
   <https://developer.android.com/jetpack/androidx/releases/security#security-crypto-1.1.0>
5. 比较时使用**常量时间比较**（`MessageDigest.isEqual`），不要 `String.equals`；不要记录 PIN/图案明文到日志、不要放进 `SharedPreferences` 明文、不要进入崩溃日志/备份。
6. 可选加固：`KeyGenParameterSpec.setUserAuthenticationRequired(true)` + `setUserAuthenticationParameters(0, AUTH_DEVICE_CREDENTIAL)`（API 30+）把 Keystore 密钥绑定设备凭据；但注意应用锁的 App 内 PIN 与**设备锁屏凭据**是两套东西，绑定后未解锁设备时无法校验 App PIN，取舍需产品确认。**[官方文档: Keystore 密钥授权]**

### 4.3 手势密码编码

- 3×3 九点，索引 0–8；一次手势是**不重复点的序列**，长度建议 ≥4（AOSP 锁屏 `MIN_LOCK_PATTERN_SIZE = 4`；`MIN_PATTERN_REGISTER_FAIL` 同样为 4）。**[AOSP 源码: LockPatternUtils]**
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/com/android/internal/widget/LockPatternUtils.java>
- 规范化编码：`byte[] patternSeq = {p0,p1,...,pn}`（每点 1 字节），可选加前缀 `"PATTERN:"` 做域分离；**不要存点序列明文**，只存 KDF 结果与 salt；可存点数用于 UI 回显（可接受的少量信息泄露）。
- 校验：`KDF("PATTERN:"+seq, salt, params) == storedHash`（常量时间比较）。
- 手势熵：合法图案（4–9 点、不重复）数量为几十万量级，强于 4 位 PIN、弱于 6 位随机 PIN；仍然不能替代限速。
- 防「画图偷窥」：可提供「抬手即隐藏轨迹」等 UI 选项，非安全必需。

### 4.4 防暴力破解（以及必须承认的局限）

- 失败计数与冷却：持久化 `failedAttempts` 与 `lockUntilWallMs`；建议指数退避：0s → 5s → 30s → 2min → 10min（封顶），成功后清零；冷却期间禁用手势/PIN 输入与生物识别（或生物识别单独走系统 lockout）。
- 记录层：`attempt` 记录写入必须落盘（DataStore/Room 同步写），防止杀进程重置计数；冷启动先读冷却状态。
- 生物识别失败由系统 `BiometricPrompt` 自己 lockout（`ERROR_LOCKOUT` / `ERROR_LOCKOUT_PERMANENT`），App 只需回落到 PIN 并提示。
- **必须承认**：
  - root/调试器可以 hook 校验逻辑、改计数、直接改存储；没有可信执行环境时无法保证。
  - 清 App 数据会清掉锁定配置（除非设备是 DO 并且该被锁应用也被 `setUserControlDisabledPackages` 保护——即便如此也只保护被锁应用的数据，App 自己的数据清除策略受 DO 控制）。
  - 忘记密码的恢复通道（若有）必须设计成不比密码更弱；需求未提，建议**不提供**「重置应用锁密码」网络后门（会成为绕过点），可提供「卸载重装=清空」并明确说明会被 root/DO 政策影响。

### 4.5 BiometricPrompt（androidx.biometric）要点（Android 12–17）

- 版本：`androidx.biometric:biometric` **stable 1.1.0**；**1.4.0-rc01** 为最新 RC（2026-11-18 发布，另有 `biometric-compose` 1.4.0-rc 系列）。Compose 项目可选 1.1.0（稳定、API 足够）或跟进 1.4.0-rc01（新 API `registerForAuthenticationResult` 等）。**[官方文档: releases]**
  <https://developer.android.com/jetpack/androidx/releases/biometric>
- 认证器（`BiometricManager.Authenticators`）：
  - `BIOMETRIC_STRONG` = Class 3（强）；
  - `BIOMETRIC_WEAK` = Class 2（弱），**是 STRONG 的超集**（`BIOMETRIC_STRONG | BIOMETRIC_WEAK == BIOMETRIC_WEAK`）；
  - `DEVICE_CREDENTIAL` = 设备锁屏 PIN/图案/密码（**不是** App 内 PIN）。
  **[androidx 源码 / 官方文档]**
- 能力检查：`BiometricManager.canAuthenticate(authenticators)` 返回 `BIOMETRIC_SUCCESS` 或错误码（`ERROR_NONE_ENROLLED`、`ERROR_NO_HARDWARE`、`ERROR_HW_UNAVAILABLE`、`ERROR_SECURITY_UPDATE_REQUIRED`、`STATUS_UNKNOWN`）；可配合 `Settings.ACTION_BIOMETRIC_ENROLL` 引导录入。**[官方文档]**
  <https://developer.android.com/reference/androidx/biometric/BiometricManager#canAuthenticate(int)>
- **人脸兼容性**：多数设备的 2D 人脸是 Class 2 → 只能用 `BIOMETRIC_WEAK` 通过；用 `BIOMETRIC_STRONG` 会把这些设备挡掉。应用锁场景建议用 `BIOMETRIC_WEAK`。**[官方文档 CDD + 社区经验]**
- `CryptoObject`：`BiometricPrompt.authenticate(CryptoObject, ...)` 支持 Cipher/Signature/Mac/KeyAgreement；**CryptoObject 只允许 `BIOMETRIC_STRONG`**（源码：`BIOMETRIC_WEAK` 仅用于 non-crypto 认证，crypto 用 `BIOMETRIC_STRONG`）。若坚持 CryptoObject，就意味着大量 2D 人脸用户只能退回 PIN。**[androidx 源码]**
  <https://github.com/androidx/androidx/blob/androidx-main/biometric/biometric/src/main/java/androidx/biometric/BiometricPrompt.java>
- `PromptInfo` 约束：显式包含 `DEVICE_CREDENTIAL` 时，系统凭据按钮会替代负向按钮，此时不能再调 `setNegativeButtonText()`；两者同用会抛 `IllegalArgumentException`（源码注释）。App 内 PIN 兜底方案应**只注册生物识别、不加 DEVICE_CREDENTIAL**，用负向按钮「使用应用密码」。**[androidx 源码]**
- 推荐流程（每个被锁应用弹锁时）：
  1. 读配置：该应用是否 `不使用生物识别`；全局生物识别开关；`canAuthenticate(BIOMETRIC_WEAK)`。
  2. 若可用：立即 `authenticate(PromptInfo(allowedAuthenticators=BIOMETRIC_WEAK, negativeButtonText="使用应用密码"))`。
  3. 成功 → 进入应用（写会话时间戳）；`onAuthenticationError(ERROR_NEGATIVE_BUTTON / ERROR_USER_CANCELED / ERROR_LOCKOUT)` → 展示 App 内 PIN/手势键盘；`ERROR_NO_DEVICE_CREDENTIAL / ERROR_NONE_ENROLLED` → 禁用生物识别选项并给出说明。
  4. 生物识别弹窗被取消（用户按返回/切后台）→ 回到 PIN 键盘，不要自动再次弹。
  5. 支持锁定屏消失时 `cancelAuthentication()`，防止在后台弹出。
- 「优先于密码」的语义：默认自动弹生物识别；弹窗出现失败/取消后必须仍显示 App 内密码入口（不能只有系统凭据）。每应用「不使用生物识别」= 直接跳过步骤 2；建议全局开关 + 每应用覆盖。
- Android 12+ 兼容：`setDeviceCredentialAllowed` 已废弃，统一用 `setAllowedAuthenticators`；minSdk 31 无需再写 API 28/29 兼容分支。**[官方文档]**
- 隐私/体验：认证弹窗文案不要透出应用名之外的敏感信息；`setConfirmationRequired(false)` 可让 2D 人脸少一次确认（仅用于低风险动作，应用锁是否使用需产品权衡）。

### 4.6 独立密码的数据模型建议

- 语义建议（需求只写「设置独立密码」，必须细化）：
  - 「独立密码」= 该应用拥有**独立凭据记录**（类型跟随全局：全局是 PIN 则独立 4/6 位 PIN；全局是手势则独立手势；也允许每应用在 PIN/手势中二选一，建议 v1 只支持与全局相同类型，减少 UI 复杂度）；
  - 独立后：**全局密码不再能解锁该应用**；生物识别仍可用（除非该应用勾选「不使用生物识别」）；
  - 修改全局密码：**不影响**任何独立密码；修改独立密码：只影响该应用；
  - 批量操作（多选）：明确**排除**「设置独立密码」（与需求一致），其余功能项可批量。
- 存储实体：`AppCredential(appPackage PRIMARY KEY, type ENUM(PIN4,PIN6,PATTERN), salt BLOB, hash BLOB, kdfParams TEXT, version INT, updatedAtMs)`；全局凭据同样一条记录（`scope=GLOBAL`）。
- 校验顺序（每个被锁应用）：独立凭据存在 → 校验独立；否则校验全局。生物识别优先于两者。
- UI 建议：应用详情页展示「使用全局密码 / 设置独立密码」；设置独立密码需二次输入确认；提供「移除独立密码（需验证独立密码或全局密码之一）」；所有凭据变更写审计日志。

---

## 5. 多选 / 批量操作 与 自动上锁计时

### 5.1 「立即上锁 / N 分钟后上锁」的状态语义（建议这样定义）

- 目标语义：**解锁一次后，离开该应用；若离开时长 < N 分钟，再次进入无需解锁；≥ N 分钟（或 N=0 立即）则重新上锁。**
  - 「立即上锁」= N=0：只要离开应用（Activity 不可见/切后台/锁屏）后再次进入，就要求解锁。
  - 用户停留在被锁应用前台期间**不会**到点锁屏（应用锁的常规语义）；若产品要求「停留 N 分钟后也锁」，需要额外的前台计时器，见 §5.2 的取舍。
- 状态记录（每应用一条）：
  - `lastForegroundAtMs`（进入被锁应用时间，wall clock）
  - `lastBackgroundAtMs`（离开时间）
  - `unlockedUntilMs = lastUnlockAtMs + N*60_000`（可在解锁时直接算好并持久化）
  - 判定：`now < unlockedUntilMs` → 放行；否则弹锁。
- **惰性判定（lazy）**：锁屏的强制执行只发生在「目标应用下一次进入前台」这一时刻，由应用锁的检测层（无障碍/UsageStats/root 轮询）触发校验；**不依赖后台定时器精确唤醒**。这样：
  - 进程被杀、设备重启后，时间戳仍在 DataStore/Room 中，下一次进入应用时自然恢复；
  - 无需 WorkManager/AlarmManager 做核心逻辑，规避 Doze 与精确闹钟限制。
- 时钟考虑：持久化用 wall clock（`System.currentTimeMillis`），进程内可用 `SystemClock.elapsedRealtime` 做辅助锚点；用户手动改系统时间可能造成「提前/延后上锁」，属可接受的边缘（不做安全承诺）。锁屏（`ACTION_SCREEN_OFF`）时可选择立即标记离开，进一步收紧。

### 5.2 定时/闹钟方案取舍（为什么建议不用精确闹钟）

- `WorkManager` 周期任务最小 15 分钟（官方文档明确），且执行时间不精确，不能做 1–10 分钟的精确定时。**[官方文档]**
  <https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work>
- `AlarmManager`：
  - Android 12+ 使用精确闹钟需要「闹钟和提醒」特殊权限 `SCHEDULE_EXACT_ALARM`（用户可授予/撤销，App 需 `canScheduleExactAlarms()` 校验）；官方文档明确：**target 33+ 的全新安装不预授予** `SCHEDULE_EXACT_ALARM`，从备份恢复到 Android 14 新设备也会被拒，已有该权限的应用升级到 Android 14 才继续预授予。`USE_EXACT_ALARM` 自动授予且用户不可撤销，但受 Google Play 政策限制（仅闹钟/日历类核心用途），应用锁不应使用。**[官方文档]**
    <https://developer.android.com/develop/background-work/services/alarms/schedule>（`USE_EXACT_ALARM` 一节）
    <https://support.google.com/googleplay/android-developer/answer/12253906#exact_alarm_preview>（Play 精确闹钟政策）
  - 非精确闹钟（`set()`/`setAndAllowWhileIdle()`）在 Android 12+ 系统可能延迟到「触发时间后 1 小时内」执行（受电池优化/Doze 影响）；`setWindow()` 最小窗口 10 分钟。**[官方文档]**
  - `AlarmManager` 的精确闹钟用 `OnAlarmListener` 形式不需要 `SCHEDULE_EXACT_ALARM`，但那是进程内对象，进程被杀即失效，不能用于跨进程恢复。
- 结论：**核心上锁判定用惰性时间戳**；如果需要「到点自动刷新 UI/通知」，用非精确闹钟或前台服务自计时即可（可失败，不承担正确性）。若产品未来坚持「停留前台 N 分钟后强制锁」，再评估：前台服务 + Handler 计时（App 在前台时可靠；App 不在前台时本来就无需锁）。
- 进程被杀/重启/开机：
  - 时间戳持久化已足够；如需自愈/清理过期状态，监听 `BOOT_COMPLETED`（`RECEIVE_BOOT_COMPLETED` 普通权限）做一次清理即可，不是必需。
  - 不要依赖「后台常驻定时器」；OEM 后台限制下它本就不可靠。

### 5.3 多选与批量操作实现要点

1. **单一数据源**：`AppEntry`（应用清单）+ `PerAppConfig`（每应用开关）在 Room；`GlobalSettings`/`SessionState` 在 DataStore。批量写配置用 Room `withTransaction {}`（一次成功/失败），避免「一半应用开了通知拦截、一半没开」。
2. **批处理项**：显示通知/拦截通知、不使用生物识别、允许卸载、上锁延迟。**明确排除「设置独立密码」**（需要每个应用单独输入，无法批量；与需求一致）。「取消上锁/移除锁定」可作为独立批量动作。
3. **派生状态重算**：批量改完后，在一个事务/串行队列里重算派生数据：
   - 通知拦截目标包集合（供 NLS 过滤；以及 root 命令差异集）；
   - root 策略差异（哪些应用需要 block/unblock 卸载、哪些需要 revoke/grant 通知权限）；
   - 每个包的 session 是否因配置变化而失效。
4. **root 批量命令必须合并**：libsu 一次 `Shell.cmd(...)` 里提交多条/循环脚本（一次 su 授权、一次 IPC），不要每个应用一次 su；同时严格校验包名、命令可回滚、逐条记录结果。
5. **UI 状态**：多选模式用 `Set<String>` 记录选中包名；批量操作按钮显示「将修改 N 个应用」的风险提示；执行期间禁用重复点击；失败项汇总展示（例如 `root 命令对 2 个应用失败`）；列表用 Flow 响应式刷新，避免直接改内存列表造成与数据库不一致。
6. **回滚/幂等**：批量操作记录一条 operation，失败可按差异回滚；重复执行同一批操作应幂等（根据当前派生状态计算 diff，而不是盲发命令）。
7. **权限/前置条件校验**：批量开启「拦截通知」前检查 NLS 已授权；批量开启「允许卸载」前检查 DO/root 就绪；不满足时给出行内错误，不得部分静默成功。

---

## 6. 数据与配置持久化建议

### 6.1 选型：Room + DataStore 组合（推荐）

| 数据 | 建议存储 | 理由 |
|---|---|---|
| 应用列表 `AppEntry(packageName, label, isLocked, sortIndex, lastUsedAtMs)` | **Room** | 列表查询、批量事务、排序、Flow |
| 每应用配置 `PerAppConfig(packageName, blockNotifications, noBiometric, allowUninstall, lockDelayMinutes, credentialOverride)` | **Room** | 与 AppEntry 关联、需要事务一致性 |
| 凭据 `Credential(id, scope(GLOBAL/APP), appPkg, type, salt, hash, kdfParams, version, updatedAtMs)` | **Room**（hash/salt 可再经 Keystore AES-GCM 加密后存 BLOB） | 关系清晰、可迁移、可审计 |
| 全局设置 `GlobalSettings(pinLength, credentialType, biometricEnabled, rootEnhancedMode, theme...)` | **DataStore (Preferences)** | 小、单值、原子更新 |
| 会话 `SessionState(packageName, unlockedUntilMs, lastForegroundAtMs, lastBackgroundAtMs)` | **DataStore** 或 Room | 高频写、按包读写；两者皆可，建议 DataStore 单文件 atomic 写 |
| 审计日志（可选） | Room | 按时间查询、裁剪 |

- DataStore 适合小数据、异步、一致性强的事务更新；Room 适合关系数据与复杂查询。官方 DataStore 文档定位为「替代 SharedPreferences 的键值/类型化存储」。**[官方文档]**
  <https://developer.android.com/topic/libraries/architecture/datastore>
  <https://developer.android.com/training/data-storage/room>
- 不建议：SharedPreferences 存凭据/状态（无加密、非事务、易被备份）；`MODE_WORLD_*` 文件；把 hash 明文放 Room 且允许备份。

### 6.2 加密策略

1. **必做**：`android:allowBackup="false"`；同时为 Android 12+ 配置 `android:dataExtractionRules`（`<cloud-backup>`/`<device-transfer>` 都显式排除数据库/文件/凭据）。
   - 原因：官方文档明确说明，**某些厂商设备上 `allowBackup=false` 只关闭云备份，不关闭 D2D 传输**；必须用 data-extraction-rules 对 D2D 也排除。**[官方文档: Android 12 行为变更 / Auto Backup]**
     <https://developer.android.com/about/versions/12/behavior-changes-12#backup-restore>
     <https://developer.android.com/identity/data/autobackup>
   - Android 12 起 target 31+ 的 App 默认不支持 `adb backup` 导出数据（除非 debuggable 显式 opt-in），这是额外保护。**[官方文档]**
2. **凭据信封加密**：Keystore AES-256-GCM 密钥（`AndroidKeyStore`，不可导出）加密 `salt+hash+params` 后再入库；密钥别名与版本写入表；处理密钥失效（如用户清 Keystore/恢复出厂）→ 引导重新设置密码，而不是崩溃。
3. **SQLCipher 是否必要**：不必要（作为默认）。理由：
   - 敏感数据（PIN hash）已用 Keystore 信封加密；数据库里没有明文秘密；
   - SQLCipher 增加 native 库体积与性能开销，并需要一个可信的数据库口令管理方案（口令仍要放 Keystore）。
   若未来存储通知内容、使用记录等敏感明文字段，再考虑 SQLCipher（社区维护，注意版本与 ABI）。**[社区经验]**
   <https://github.com/sqlcipher/sqlcipher>
4. 敏感值不允许出现在：logcat、崩溃上报、`dumpsys` 可读的静态字段、`Intent` extra、`Clipboard`；调试构建设置 `android:debuggable=false`（release 默认）。
5. 恢复出厂/清除数据会丢 Keystore 密钥 → 应用锁配置应可重建（用户重新设置），并明确告知。

---

## 7. 与产品需求原文的偏差提示（需要产品拍板）

1. **「显示通知（开启后本软件将阻止这个应用显示通知）」**：开关标签与行为相反，极易误解。建议改文案为「拦截通知」/「隐藏通知（尽力而为）」；如果 PM 坚持「显示通知」，语义应改成「是否允许该应用通知显示」，默认「允许」，打开拦截才关闭显示（即开关 = 拦截）。
2. **「允许卸载」+「仅支持在提供 root 权限时关闭」**：建议明确为「未启用 root 增强模式时，该功能整个不可用（灰色）；启用后默认禁止卸载，打开开关才允许」。这需要产品接受「不 root 就不能保护卸载」的硬限制。
3. **「设置独立密码」**：需明确是「独立 PIN」还是「独立手势」、是否允许独立后全局密码仍可解锁（建议不允许）、是否允许移除独立密码。批量操作排除该项（需求已暗示，建议在 UI 注明「独立密码需逐个设置」）。
4. **「关闭软件后上锁时间」**：需明确计时起点是「离开应用」而不是「关闭/杀死应用」；「立即上锁」= 无宽限期。若产品要求「后台 N 分钟后即使应用仍在前后台也自动锁」，需要额外前台计时器与产品确认。
5. **生物识别优先**：需明确「系统人脸/指纹失败后回落到 App 内 PIN/手势，而不是设备锁屏密码」；否则用户会以为系统凭据能解锁 App。
6. **安全承诺**：需求未提「防 root」，UI 不应出现「无法破解」「绝对安全」等词；建议统一加一句「应用锁用于防他人临时使用，无法防 root/ADB 高级攻击」。

---

## 8. 待实测清单（建议在目标机型矩阵上验证）

> 建议矩阵：Android 12 / 13 / 14 / 15 / 16 / 17，至少含小米 HyperOS、一台 AOSP/类原生、一台三星/OPPO/vivo。

1. **NLS 取消**：Android 12–17 上对微信/QQ/系统短信/邮件/日历等目标应用，`onNotificationPosted → cancelNotification(key)` 的可见闪现时长；`FLAG_ONGOING_EVENT` 的实际覆盖范围；媒体播放中、通话中、导航中、FGS 更新通知能否取消；listener 被杀后重绑延迟与丢通知窗口。
2. **通知授权**：`cmd notification allow_listener` 在 Android 12–17 各版本是否一致；用户关闭后再授权的 UI 路径。
3. **无 root 通知禁用替代**：跳转 `ACTION_APP_NOTIFICATION_SETTINGS` 的用户完成率。
4. **Android 12 root 通知**：`cmd appops set ... POST_NOTIFICATION ignore` 是否真的拦截（预计不拦，需证伪）；`pm set-distracting-restriction --flag hide-notifications` 的音效/震动/横幅行为与取消后回显；隐藏 API `INotificationManager.setNotificationsEnabledForPackage` 作为 root 进程是否被 `enforceSystemOrSystemUI` 拒绝。
5. **Android 13+ root 通知**：`pm revoke POST_NOTIFICATIONS` 对 targetSdk<33、未声明该权限的旧应用是否生效/可 grant 恢复；撤销是否杀进程、通知是否立刻消失；媒体/通话/任务管理器例外的实际呈现。
6. **卸载限制**：`dpm set-device-owner` 在带账号/带多用户/带工作资料的设备上的失败信息；root shell 下执行是否被 OEM 额外拦截；成功 DO 后 `setUninstallBlocked` 在「设置」「Play 商店」「ADB `pm uninstall`」「第三方卸载器」下的表现与文案；DO 后系统备份/用户限制的实际副作用；`setUserControlDisabledPackages` 对强行停止/清数据的效果。
7. **隐藏 API**：root 进程直接调用 `IPackageManager.setBlockUninstallForUser`（`DELETE_PACKAGES` 权限）是否成功、是否持久化、重启是否保留。
8. **密码/生物识别**：`PBKDF2WithHmacSHA256` 各 ROM 可用性；600k 迭代在低端机耗时；2D 人脸设备上 `BIOMETRIC_WEAK` 认证成功/失败表现；`ERROR_LOCKOUT` 与 PIN 回落；指纹/人脸在 App 锁 Activity 上的兼容（尤其 Compose + 深色模式）。
9. **计时**：进程被杀/重启/开机后时间戳恢复；手动改时间的影响；屏幕关闭/分屏/画中画/最近任务切换时「离开」事件的捕获可靠性（依赖检测层方案）。
10. **OEM 保活**：MIUI/HyperOS、ColorOS、OriginOS、One UI 下 NLS/FGS 被杀的频率与恢复延迟。
11. **商店合规**：Play Console 对 `QUERY_ALL_PACKAGES`、通知监听用途、无障碍声明的实际审核反馈；国内商店对 root 增强功能的政策。

---

## 9. 参考来源

### 官方文档（developer.android.com / AOSP 文档）

- NotificationListenerService API 参考（取消语义、`requestRebind`、`onListenerConnected`、过滤 meta-data、`updateNotificationChannel` 特权限制）：
  <https://developer.android.com/reference/android/service/notification/NotificationListenerService>
- 通知运行时权限（POST_NOTIFICATIONS；媒体会话与自管理通话豁免；FGS 在任务管理器仍可见；官方 `pm revoke/grant` 测试命令）：
  <https://developer.android.com/develop/ui/views/notifications/notification-permission>
- Settings（`ACTION_NOTIFICATION_LISTENER_SETTINGS`、`ACTION_APP_NOTIFICATION_SETTINGS`、`EXTRA_APP_PACKAGE`）：
  <https://developer.android.com/reference/android/provider/Settings>
- ADB `dpm` 命令（`set-device-owner`、`set-profile-owner`、`remove-active-admin`）：
  <https://developer.android.com/tools/adb#dpm>
- DevicePolicyManager（`setUninstallBlocked`、`setUserControlDisabledPackages`、`setPackagesSuspended`、委托 `DELEGATION_BLOCK_UNINSTALL`）：
  <https://developer.android.com/reference/android/app/admin/DevicePolicyManager#setUninstallBlocked(android.content.ComponentName,%20java.lang.String,%20boolean)>
- 生物识别登录指南（`BIOMETRIC_STRONG/WEAK/DEVICE_CREDENTIAL`、`canAuthenticate`、`ACTION_BIOMETRIC_ENROLL`、CryptoObject、设备凭据回落）：
  <https://developer.android.com/identity/sign-in/biometric-auth>
- androidx.biometric 版本与发行说明（stable 1.1.0 / 1.4.0-rc01）：
  <https://developer.android.com/jetpack/androidx/releases/biometric>
- BiometricManager 参考（`canAuthenticate(int)` 与错误码）：
  <https://developer.android.com/reference/androidx/biometric/BiometricManager#canAuthenticate(int)>
- Android Keystore 系统（TEE/StrongBox、不可导出密钥、用户认证绑定）：
  <https://developer.android.com/privacy-and-security/keystore>
- AndroidX Security 发行说明（security-crypto 1.1.0 起全部 API deprecated，改平台 Keystore）：
  <https://developer.android.com/jetpack/androidx/releases/security#security-crypto-1.1.0>
- 闹钟/精确闹钟（`SCHEDULE_EXACT_ALARM`/`USE_EXACT_ALARM` 授予差异、非精确闹钟 1 小时内延迟、`setWindow` 10 分钟下限、Android 12+ 特殊访问）： 
  <https://developer.android.com/develop/background-work/services/alarms/schedule>
- WorkManager（周期任务最小 15 分钟、执行不精确）：
  <https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work>
- 前台服务类型（Android 14+ `foregroundServiceType`、`specialUse` 与 Play Console 申报）：
  <https://developer.android.com/develop/background-work/services/fgs/service-types>
- Auto Backup / 备份规则（`allowBackup`、`dataExtractionRules`）：
  <https://developer.android.com/identity/data/autobackup>
- Android 12 行为变更（D2D 下 `allowBackup=false` 可能不生效；`adb backup` 限制）：
  <https://developer.android.com/about/versions/12/behavior-changes-12>
- Android 15 行为变更（target 35+ 不能改全局 DND，只能 AutomaticZenRule）：
  <https://developer.android.com/about/versions/15/behavior-changes-15>
- Android 15 行为变更（所有应用；OTP 脱敏、不可信 NotificationListenerService 限制）：
  <https://developer.android.com/about/versions/15/behavior-changes-all#otp-redaction>
- DataStore / Room 官方指南：
  <https://developer.android.com/topic/libraries/architecture/datastore>
  <https://developer.android.com/training/data-storage/room>
- Google Play：Device and Network Abuse 政策：
  <https://support.google.com/googleplay/android-developer/answer/9888379>
- Google Play：敏感权限与受限权限（含 `QUERY_ALL_PACKAGES`）：
  <https://support.google.com/googleplay/android-developer/answer/9888170>
- Google Play Protect 开发者警告指引（「隐藏/阻止其他应用通知」列为不允许项）：
  <https://developers.google.com/android/play-protect/warning-dev-guidance>
- Google Play：AccessibilityService API 政策：
  <https://support.google.com/googleplay/android-developer/answer/10964491>
- OWASP Password Storage Cheat Sheet（Argon2id 19 MiB/t=2/p=1；PBKDF2 600k HMAC-SHA256）：
  <https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html>

### AOSP 源码（可 grep 复核的方法名）

- NotificationManagerService（main 分支）：`cancelNotificationsFromListener` / `cancelNotificationFromListenerLocked`（`mustNotHaveFlags = FLAG_ONGOING_EVENT`）、`cancelAllLocked`、`checkDisqualifyingFeatures`（媒体/通话豁免）、`updateNotificationChannelFromPrivilegedListener`（`verifyPrivilegedListener` 要求 companion/assistant）、`mAppOps.startWatchingMode(OP_POST_NOTIFICATION)`、`isNotificationRecent`（5 秒快速清除语义）：
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/notification/NotificationManagerService.java>
- NotificationManagerService（android12-release）：`isBlocked()` 基于 `PreferencesHelper` importance（非 appops）：
  <https://github.com/aosp-mirror/platform_frameworks_base/blob/android12-release/services/core/java/com/android/server/notification/NotificationManagerService.java>
- NotificationManagerService（android13-release）：`areNotificationsEnabledForPackageInt()` 基于 `mPermissionHelper.hasPermission(uid)`：
  <https://github.com/aosp-mirror/platform_frameworks_base/blob/android13-release/services/core/java/com/android/server/notification/NotificationManagerService.java>
- PermissionHelper：`hasPermission()` = `checkPermission(POST_NOTIFICATIONS)`：
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/notification/PermissionHelper.java>
- AppOpsService（`setUidMode` 对 runtime permission 的一致性告警；package mode 不重置权限）与 AppOpsManager（`OP_POST_NOTIFICATION` 绑定 POST_NOTIFICATIONS、`OP_RAPID_CLEAR_NOTIFICATIONS_BY_LISTENER`）：
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/appop/AppOpsService.java>
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/android/app/AppOpsManager.java>
- PermissionManagerServiceImpl（权限检查不读取 appops；安装器/权限变更同步 appop 的方向）：
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/pm/permission/PermissionManagerServiceImpl.java>
- NotificationShellCmd（`allow_listener`、`disallow_listener`、`redact_otp_from_untrusted_listeners`、`snooze/unsnooze`）：
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/notification/NotificationShellCmd.java>
- PackageManagerShellCommand（`set-distracting-restriction --flag hide-notifications`、`pm uninstall` 的 DELETE_ALL_USERS、无 uninstall-block 子命令）：
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/pm/PackageManagerShellCommand.java>
- DeletePackageHelper（`getBlockUninstallForUser` → `DELETE_FAILED_OWNER_BLOCKED`；all-users 路径不会卸载被 block 用户）：
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/pm/DeletePackageHelper.java>
- PackageManagerService（`setBlockUninstallForUser` 需要 `DELETE_PACKAGES`）：
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/core/java/com/android/server/pm/PackageManagerService.java>
- DevicePolicyManagerService（`isAdb(caller)=isShellUid||isRootUid`、`checkDeviceOwnerProvisioningPreConditionLocked`、`setDeviceOwner` 副作用、`setUninstallBlockedUnchecked`）：
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/services/devicepolicy/java/com/android/server/devicepolicy/DevicePolicyManagerService.java>
- LockPatternUtils（`MIN_LOCK_PATTERN_SIZE = 4`）：
  <https://android.googlesource.com/platform/frameworks/base/+/refs/heads/main/core/java/com/android/internal/widget/LockPatternUtils.java>
- androidx.biometric `BiometricPrompt.java`（WEAK 仅 non-crypto、crypto 用 STRONG；DEVICE_CREDENTIAL 与负向按钮互斥）：
  <https://github.com/androidx/androidx/blob/androidx-main/biometric/biometric/src/main/java/androidx/biometric/BiometricPrompt.java>
- androidx.biometric `BiometricManager.java`（`BIOMETRIC_WEAK` 是 STRONG 超集）：
  <https://github.com/androidx/androidx/blob/androidx-main/biometric/biometric/src/main/java/androidx/biometric/BiometricManager.java>

### 开源项目 / 社区一手资料

- libsu（v6.0.0，JitPack；`Shell.getShell`、`isAppGrantedRoot`、`RootService`）：
  <https://github.com/topjohnwu/libsu>
  <https://topjohnwu.github.io/libsu/com/topjohnwu/superuser/Shell.html>
- Magisk（MagiskSU / Zygisk / 模块）：
  <https://github.com/topjohnwu/Magisk>
- KernelSU：
  <https://github.com/tiann/KernelSU>
- APatch（KernelPatch；SuperKey 权限说明）：
  <https://github.com/bmax121/APatch>
- Dhizuku（把 DeviceOwner 权限共享给其他 App；建议无账号设备）：
  <https://github.com/iamr0s/Dhizuku>
- OwnDroid（DO 管理工具；Shizuku/Dhizuku/root/ADB 激活；账号限制 FAQ）：
  <https://github.com/BinTianqi/OwnDroid>
- SQLCipher（可选数据库加密）：
  <https://github.com/sqlcipher/sqlcipher>
- argon2kt（Android 上的 Argon2 实现，可选）：
  <https://github.com/lambdapioneer/argon2kt>
- StackOverflow：ADB `cmd notification allow_listener` 授予通知监听（Android 9+ 起旧方法失效）：
  <https://stackoverflow.com/questions/74866986/can-notification-permissions-be-disabled-via-adb-command>
- AOSP/社区讨论：`cmd appops set POST_NOTIFICATION ignore` 在较新 API 上「设置成功但无效」的 issue（供 [需实测] 参考）：
  <https://github.com/kaeawc/auto-mobile/issues/17100>

---

## 10. 最终建议（给决策层）

1. **首发版本（无 root）**：PIN/手势 + 生物识别 + 每应用锁定 + 「离开后 N 分钟/立即」+ 通知 best-effort 拦截 + 多选批量；卸载限制、root 增强入口作为「实验性/高级功能」单独页面，未 root 时置灰并解释。核心链路不依赖 root、不依赖精确闹钟、不依赖后台常驻，可靠性最高。
2. **root 增强（Android 13+ 为主）**：按 §3.2 实施；优先「通知真拦截（pm revoke）」+「DO 卸载禁止」；所有 root 命令以「一次授权会话 + 白名单命令 + 可回滚」实现。
3. **Android 12 root 用户**：明确能力降级——通知只能「系统隐藏」或 NLS 取消；卸载限制需要 DO（引导）或接受不可用。UI 上按 API level 显示不同说明，避免虚假承诺。
4. **安全与合规**：凭据存储用 Keystore 信封 + Argon2id/PBKDF2；关闭备份并配置 dataExtractionRules；Play 上架前准备权限声明、隐私政策、通知监听/无障碍用途说明；国内商店单独评估 root/通知监听政策。
