# 「应用锁」AppLocker — Material 3 UI/UX 规格（Compose 实现版）

> 文档版本：v1.0（方案讨论阶段） · 适用工程：`E:\Project\AppLocker`
> 读者：Compose 开发、视觉设计、产品
> 范围：信息架构、逐屏 UI/UX 规格、组件 API 选型、交互/动效/无障碍规格、实现要点、待确认问题。
> 约束：本阶段**不修改任何 `app/src` 源码**；本文档是唯一交付物。文中所有 Compose API 状态均以本工程实际解析到的依赖版本为准（见 §0）。
> 约定：`dp` / `sp` 为 Android 设计单位；所有触摸目标 ≥ 48×48dp；所有颜色只允许通过 `MaterialTheme.colorScheme` 角色引用，禁止硬编码色值（动态取色下会无法保证对比度）。

---

## 目录（阅读导航）

| 章节 | 内容 |
| --- | --- |
| §0 | 事实基线：依赖版本、组件 API 可用性、设计原则 |
| §1 | 信息架构、路由与全局状态 |
| §2 | Design Token：颜色 / 排版 / 形状 / 间距 / 海拔 / 动效 |
| §3 | 通用组件：应用图标、列表行、功能标签、分组标题、搜索、状态组件、Snackbar |
| §4 | 主列表页（搜索、排序、状态机、验收点） |
| §5 | 每应用设置面板（1/4 屏 ModalBottomSheet + 时间滚轮方案对比） |
| §6 | 多选态与批量操作 |
| §7 | 解锁页（PIN / 手势 / 生物识别 / 错误冷却 / 成功动效） |
| §8 | 首次使用引导与跳过策略 |
| §9 | 设置页与关于页 |
| §10 | 无障碍、深色模式、横屏与大屏 |
| §11 | 实现蓝图（代码骨架）、依赖与 BOM 升级路径 |
| §12 | 待产品确认的 24 个 UI 歧义点及建议 |
| §13 | 整体验收清单（Release Gate） |
| §14 | 参考与事实来源 |
| 附录 A/B | 中文字符串资源、颜色 / 形状 / 字号速查 |

---

## 0. 事实基线（实现前必读）

### 0.1 本工程实际依赖版本（本机 Gradle 缓存 + Google Maven POM 核实，2026-11-28）

| 项目 | 声明/实际 | 事实来源 |
| --- | --- | --- |
| Compose BOM | `2026.02.01` | `gradle/libs.versions.toml` |
| Compose 基础库（ui/foundation/animation/runtime） | **1.10.4** | BOM POM 条目；`.gradle/caches` 实际解析 |
| `androidx.compose.material3:material3` | **1.4.0** | BOM POM；本地 AAR `material3-android-1.4.0.aar` |
| `material-icons-core / extended` | BOM 条目 **1.7.8**，但**工程未声明、material3 也不传递依赖** | material3-1.4.0.pom 依赖列表 |
| `activity-compose` | 声明 1.8.0；material3 传递 1.8.2 | POM 依赖；最终解析 **1.8.2** |
| `lifecycle-runtime-ktx` | 声明 2.6.1 | `libs.versions.toml` |
| Kotlin / AGP | 2.2.10 / 9.3.3 | `libs.versions.toml` |
| minSdk / compileSdk / targetSdk | 31 / 37 / 37 | `app/build.gradle.kts` |
| 导航库 | 无 | `app/build.gradle.kts` 依赖列表 |
| 生物识别库 | 无 | 同上 |

**由此得到的硬结论：**

1. **Material 3 Expressive 组件在本 BOM 中不可用。** `material3 1.4.0` 的公开 API 中不存在 `MaterialExpressiveTheme`、`MotionScheme`、`MaterialShapes`、`ButtonGroup`、`FloatingToolbar`、`SplitButton`、`LoadingIndicator`，也不存在 `largeIncreased(20dp)/extraLargeIncreased(32dp)/extraExtraLarge(48dp)` 三个公开 shape 属性（源码中 `internal`）。Expressive 相关类只有内部 token 占位。`Material 3 1.5.0` 于 2026-11-18 起 stable（[官方博客](https://m3.material.io/blog/compose-material-3-is-stable)），但**不在本 BOM**。
   → 本项目的「M3 Expressive 方向」通过**自有 token（色/字/形/动效参数）+ 径向/胶囊化组件 + 有弹性的 spring 动效**实现，不依赖 Expressive 组件；升级 BOM 到含 material3 1.5.0 的版本后可平滑替换（见 §11.4）。
2. **图标依赖缺失。** material3 1.4.0 不再传递 `material-icons-core`（其内部已自绘图标）。本工程要使用 `Icons.Default.Search / Sort / Settings / Lock / Fingerprint…` 必须显式添加 `androidx.compose.material:material-icons-core:1.7.8`（BOM 管理）或 `material-icons-extended`（体积大，注意本工程 release 未开启优化，见 §11.3 建议）。
3. **生物识别依赖缺失。** 需添加 `androidx.biometric:biometric:1.4.0-rc01`（Google Maven 最新版，非 BOM 管理），或直接使用平台 `android.hardware.biometrics.BiometricPrompt`（API 28+，minSdk 31 满足）。本规格 UI 不依赖具体实现，只定义回调时序。
4. **无导航库。** 采用「单 Activity + 自研状态导航」，解锁页用**独立 Activity**（安全隔离/任务栈可控）。详见 §1.4。
5. **targetSdk 37 ⇒ 强制 edge-to-edge。** 所有页面必须消费 `WindowInsets`；`Scaffold`/`TopAppBar` 自带 inset 处理，列表内容需 `contentPadding = PaddingValues(bottom = …)` 与 `navigationBarsPadding()`。
6. **minSdk 31 ⇒ 动态取色始终可用**（`dynamicLightColorScheme / dynamicDarkColorScheme`，Android 12+）。
7. 当前 BOM 内 `activity-compose` 仅 1.8.2：`enableEdgeToEdge()` 可用，但**没有** `PredictiveBackHandler`（1.9+ 才有）。本项目自定义返回（多选退出/引导回退）用 `BackHandler`；M3 `ModalBottomSheet` 自带预测性返回（1.4.0 已内建 `PredictiveBackOnBackPressedCallback`），无需额外处理。

### 0.2 组件 API 可用性核对表（BOM 2026.02.01 / material3 1.4.0）

| 组件/API | 状态 | 备注 |
| --- | --- | --- |
| `Scaffold`、`ListItem`、`Switch`、`Checkbox`、`RadioButton`、`Slider`、`AlertDialog`、`Snackbar/SnackbarHost`、`Button/OutlinedButton/TextButton/FilledTonalButton`、`IconButton`、`AssistChip/FilterChip/InputChip/SuggestionChip`、`SegmentedButton` + `SingleChoiceSegmentedButtonRow/MultiChoiceSegmentedButtonRow`、`DropdownMenu/DropdownMenuItem`、`Surface`、`Divider(HorizontalDivider)` | **稳定** | 源码无 `@ExperimentalMaterial3Api` |
| `TopAppBar`（small/medium/large）、`TopAppBarDefaults` | `@ExperimentalMaterial3Api` | 需 `@OptIn`；本项目主界面使用 small 版（64dp） |
| `ModalBottomSheet`、`rememberModalBottomSheetState`、`SheetState`、`ModalBottomSheetProperties` | `@ExperimentalMaterial3Api` | 1.4.0 默认带 drag handle、预测性返回；内容高度决定 expanded 锚点（§5.2） |
| `SearchBar`（新 API：`state: SearchBarState`）、`TopSearchBar`、`ExpandedFullScreenSearchBar`、`ExpandedDockedSearchBar`、`SearchBarState`、`SearchBarDefaults.InputField` | `@ExperimentalMaterial3Api` | 1.4.0 新 API，基于 `TextFieldState`；旧 `query/onQueryChange` 重载仍保留但已废弃 |
| `HorizontalPager` / `rememberPagerState`（foundation） | 稳定 | 引导页可用；本项目引导改用 step index + `AnimatedContent`，减少状态复杂度 |
| `FlowRow/FlowColumn`（foundation-layout 1.10.4） | 基础重载稳定 | 行内标签换行使用；若编译器仍提示实验性重载，加 `@OptIn(ExperimentalLayoutApi::class)` |
| `Modifier.combinedClickable` | 稳定 | 长按进入多选用 |
| `Modifier.animateItem()` | 稳定 | 列表行跨分组迁移动画（非 experimental） |
| `HapticFeedbackType.Confirm / Reject / ToggleOn / ToggleOff / SegmentTick` | 可用（Compose UI 1.10.4） | 见 §2.6、§7.6 反馈规范；若目标设备 API 不支持则自动降级 |
| M3 Expressive 组件（ButtonGroup/FloatingToolbar/SplitButton/MaterialShapes/MaterialExpressiveTheme/MotionScheme） | **不可用** | 1.4.0 内部实现；1.5.0 才 stable |

> 引用来源：AndroidX `compose-material3` 1.4.0 源码（本机 AAR 的 `-sources.jar`）、[Compose Material 3 版本页](https://developer.android.com/jetpack/androidx/releases/compose-material3)、[BOM 映射页](https://developer.android.com/develop/ui/compose/bom/bom-mapping)、[Compose Material 3 1.5.0 发布说明](https://m3.material.io/blog/compose-material-3-is-stable)。

### 0.3 设计原则（用于裁决后续歧义）

1. **开关语义单一化**：主列表行内只有 `Switch` 能改变上锁状态；行的其他区域只做「查看/更多设置」。这一条优先于「整行可点更省事」的便利性。
2. **M3 优先 + 最小自研**：能用官方组件（`TopAppBar`、`SearchBar`、`ModalBottomSheet`、`SegmentedButton`、`Switch`）就不自绘；官方没有的（上下文多选顶栏、滚轮选择器、PIN/手势键盘、功能标签）才自绘，并复用 M3 token。
3. **可达性优先**：所有交互 ≥48dp；手势必须有无障碍替代；颜色只用角色（动态取色下仍满足 3:1/4.5:1）。
4. **状态可预期**：每个页面/组件必须定义 默认/按下/选中/禁用/加载/空/错误/无权限 8 类状态中的适用项。
5. **安全默认值**：解锁页不展示上一次输入、不写入 `rememberSaveable`、`FLAG_SECURE`；默认「立即上锁」；生物识别优先但不作为唯一方式。

---

## 1. 信息架构与导航

### 1.1 页面清单与路由

| # | 页面 | 路由常量 | 类型 | 入口 | 出口 | 关键状态 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | 启动路由（判断引导/主界面） | `boot` | 无 UI | 应用启动 | 引导 or 主列表 | 读取密码是否已设置 |
| 2 | 首次引导（分步） | `onboarding` | 全屏页面（6~7 步） | boot、主列表横幅 | 主列表 | `stepIndex`、各权限状态、保存中 |
| 3 | 主列表 | `main` | 全屏 + 搜索态 + 多选态 | boot、引导完成 | 设置、每应用面板、解锁页（外部触发） | 加载/空/搜索空/无权限横幅/多选 |
| 4 | 每应用设置面板 | `sheet:app/{pkg}` | `ModalBottomSheet`（覆盖在主列表上，非路由） | 主列表点击已上锁行 | 关闭回列表 | 开关保存中、独立密码跳转、时间选择 |
| 5 | 设置 | `settings` | 全屏 | 主列表 TopAppBar | 返回 | 权限状态、root 状态、危险操作 |
| 6 | 全局密码设置/修改 | `password/global?mode=create|change` | 全屏（含数字键盘/手势） | 引导、设置 | 返回来源页 | 输入/确认/错误/冷却 |
| 7 | 独立密码设置 | `password/independent/{pkg}` | 全屏 | 每应用面板 | 返回面板（或列表） | 同 6 |
| 8 | 关于 | `about` | 全屏 | 设置 | 返回 | 版本/许可 |
| 9 | 解锁页 | 独立 Activity `UnlockActivity` | 全屏（覆盖在被保护应用上） | 无障碍服务检测到受保护应用进入前台 | 成功→关闭并放行；返回/Home→回桌面 | 生物识别优先、PIN/手势、错误、冷却、成功动画 |
| 10 | 全局对话框 | — | `AlertDialog` / 自定义 Dialog | 重置数据、取消上锁确认、排序菜单、上锁时间轮盘 | 关闭 | 确认/取消 |

> 说明：第 4、10 项是**覆盖层**而非路由；返回键先关覆盖层，再按路由栈返回。解锁页独立 Activity 不属于应用内路由栈。

### 1.2 导航图（mermaid）

```mermaid
flowchart TD
    boot[启动判断<br/>密码已设置？] -->|否| onboarding[首次引导 Onboarding]
    boot -->|是| main[主列表 Main]
    onboarding -->|完成/退出| main
    main -->|TopAppBar 设置图标| settings[设置 Settings]
    main -->|点击已上锁行| sheet[每应用设置面板<br/>ModalBottomSheet]
    main -->|长按任意行| selectMode[多选模式<br/>Main 的内部状态]
    selectMode -->|批量操作/退出| main
    settings --> pwd[全局密码设置/修改]
    settings --> about[关于 About]
    sheet -->|设置独立密码| indep[独立密码设置]
    indep -->|完成| sheet
    settings -->|重置数据| dialog[确认对话框]
    main -.->|外部触发（受保护应用启动）| unlock[[UnlockActivity 解锁页]]
    unlock -->|成功| resume[放行被保护应用]
    unlock -->|返回/Home| home[系统桌面]
```

应用内导航为**栈式**：`Main → Settings → About`，返回逐级弹出。多选是 `Main` 的内部状态（不是路由），返回键优先退出多选（§6.3）。

### 1.3 全局状态模型（伪代码）

```kotlin
// ---------- 领域模型（UI 只读视图） ----------
enum class AppGroup { LOCKED, UNLOCKED }

data class AppFeatures(
    val interceptNotifications: Boolean = false, // 「显示通知」→建议改名「拦截通知」
    val skipBiometric: Boolean = false,          // 不使用生物识别
    val allowUninstall: Boolean = false,         // 允许卸载
    val independentPassword: Boolean = false,    // 独立密码（是否已设置）
    val autoLockDelayMinutes: Int = 0,           // 0=立即上锁；1..10
)

data class AppEntry(
    val packageName: String,      // 稳定 ID（列表 key）
    val label: String,
    val icon: ImageBitmap?,       // 由 IconLoader 异步提供，可为占位
    val isLocked: Boolean,
    val features: AppFeatures,
    val lastUnlockedAt: Long?,    // 仅本应用记录（不申请 UsageStats 权限）
    val firstInstallTime: Long,
) {
    val group: AppGroup get() = if (isLocked) AppGroup.LOCKED else AppGroup.UNLOCKED
}

// ---------- 主列表状态 ----------
enum class SortOption(val label: String) {
    NAME_ASC("名称 A→Z"),
    NAME_DESC("名称 Z→A"),
    LAST_UNLOCKED("最近解锁"),
    INSTALL_TIME("最近安装"),
}

data class MainUiState(
    val isLoading: Boolean = true,
    val apps: List<AppEntry> = emptyList(),
    val query: String = "",
    val sort: SortOption = SortOption.NAME_ASC,
    val selection: SelectionState? = null,   // null = 普通模式
    val protectionBanner: ProtectionBanner? = null, // 无障碍/悬浮窗缺失时顶部提示
    val error: String? = null,
) {
    val locked: List<AppEntry> get() = apps.filter { it.isLocked }
    val unlocked: List<AppEntry> get() = apps.filterNot { it.isLocked }
}

data class SelectionState(
    val group: AppGroup,                 // 多选限定在进入时的分组（§6.3）
    val selected: Set<String>,           // packageName 集合
    val allCount: Int,                   // 该分组总数（用于全选/计数）
)

data class ProtectionBanner(val missing: List<String>, val canFix: Boolean)

// ---------- 解锁页状态（UnlockActivity 内） ----------
enum class UnlockMethod { PIN, GESTURE }
data class UnlockUiState(
    val appLabel: String,
    val appIcon: ImageBitmap?,
    val method: UnlockMethod,
    val pinLength: Int,                  // 4 或 6
    val entered: String = "",            // 仅内存，绝不进 rememberSaveable
    val inputError: Boolean = false,
    val attempts: Int = 0,
    val cooldownSeconds: Int = 0,        // >0 时禁用输入并显示倒计时
    val biometricAvailable: Boolean = false,
    val biometricInProgress: Boolean = false,
    val gesturePath: List<Int> = emptyList(),
    val success: Boolean = false,
)

// ---------- 设置状态 ----------
data class SettingsUiState(
    val passwordType: PasswordType,      // PIN_4 / PIN_6 / GESTURE
    val biometricEnabled: Boolean,
    val defaultAutoLockMinutes: Int,
    val dynamicColor: Boolean,
    val darkMode: DarkModeOption,        // FOLLOW_SYSTEM / LIGHT / DARK
    val hideLauncherIcon: Boolean,
    val permissions: PermissionStatuses,
    val rootState: RootState,            // UNKNOWN / DENIED / GRANTED
    val versionName: String,
)
```

### 1.4 导航实现方案（无导航库）

- **单 Activity**：`MainActivity` 承载 `boot/onboarding/main/settings/password/about`。
- **自研 `NavHost`**：`mutableStateListOf<Screen>` 作为返回栈，`rememberSaveable(saver = listSaver(...))` 保存路由字符串；`BackHandler(enabled = stack.size > 1) { stack.removeLast() }`，栈底时交给系统默认（退出应用）。
- **路由参数**：独立密码路由把 `packageName` 编入字符串（URL-encode），或把参数放在共享 `ViewModel`（推荐后者，避免字符串解析；本工程未引入 `lifecycle-viewmodel-compose`，可先用 `remember` 级别状态持有）。
- **页面切换动效**：`AnimatedContent(targetState = stack.last(), transitionSpec = …)`，前进用 300ms emphasized-decelerate 的 fade + 16dp 上滑，后退用 200ms emphasized-accelerate fade + 8dp 下滑（§2.6）。
- **底部返回一致性**：设置页/关于/密码页左上角 `IconButton(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")`。
- **预测性返回**：`activity-compose 1.8.2` 无 `PredictiveBackHandler`；M3 `ModalBottomSheet` 自带预测性返回动画，未受影响的其余页面使用普通 `BackHandler`。若后续升级到 activity 1.9+，可把多选退出/引导回退替换为 `PredictiveBackHandler`（非本期必须）。
- **解锁页独立 Activity**（`UnlockActivity`）：
  - Manifest：`android:excludeFromRecents="true"`、`android:noHistory="true"`、`android:launchMode="singleTask"`、`android:taskAffinity` 独立（避免污染主任务栈）、`android:theme` 透明转场。
  - `onCreate` 中 `window.setFlags(FLAG_SECURE, FLAG_SECURE)`；`setRecentsScreenshotEnabled(false)`（API 33+）。
  - 成功：设置短暂放行标记 → `finishAndRemoveTask()`；返回：`startActivity(Intent.ACTION_MAIN + CATEGORY_HOME)` 后 `finish()`（**绝不**回到被保护应用）。
  - `noHistory` 保证 Home 键离开后解锁页销毁，再次进入重新验证（安全默认）。
- **进程死亡恢复**：`query/sort/scroll/selection` 允许恢复；**PIN/手势输入内容不恢复**（安全）；恢复后直接重新提示。

---
## 2. 设计 Token 系统

> 全部 token 定义在 `ui/theme/`（后续实现时新增 `Tokens.kt` / `Motion.kt`），业务代码只引用 `MaterialTheme.colorScheme / typography / shapes` 与本文件定义的 `AppSpacing / AppShape / AppMotion / AppType`。**不新增硬编码色值或字号。**

### 2.1 颜色：动态取色 + 角色映射

**取色策略**：默认 `dynamicColor = true`（Android 12+，minSdk=31 恒可用）；用户可在「设置 → 外观」关闭，回落到基线 M3 配色。深浅主题随系统，用户可覆盖为「跟随系统 / 浅色 / 深色」（§10.7）。动态取色会改变色值但**不改变角色配对**，因此只要遵守下表配对，对比度自动满足 M3 的 3:1（大号/非文本）与 4.5:1（正文）要求（[M3 颜色角色](https://m3.material.io/styles/color/roles)）。

**角色 → 用途映射（本项目唯一允许的用法）**

| 色彩角色 | 本项目用途 | 典型位置 |
| --- | --- | --- |
| `primary` | 主操作、选中强调、进度、手势路径、PIN 圆点填充、当前解锁密码类型 | 「下一步 / 完成 / 去开启」FilledButton；手势连线；PIN 点；Switch 开启轨道（组件内建） |
| `onPrimary` | 上述 primary 填充上的文字/图标 | 按钮文字；PIN 点内无文字 |
| `primaryContainer` | 高强调容器 | 引导页图标圆形/圆角底；「N 分钟后上锁 / 立即上锁」标签（TimeTag）；成功动画圆底 |
| `onPrimaryContainer` | primaryContainer 上的文字/图标 | TimeTag 文字；引导页图标 |
| `secondary` | 次要强调、选中指示 | 排序菜单中的选中勾；FilterChip 选中描边替代？**不用于文字大面积** |
| `secondaryContainer` | 选中/多选行背景、FilterChip 选中 | 多选选中行；搜索过滤 chip 选中（若加） |
| `onSecondaryContainer` | 上述容器上的文字/图标 | 多选行内应用名、勾选图标 |
| `tertiary` | 特殊强调（不是错误） | Root 已授权状态点；「独立密码」标签图标 |
| `tertiaryContainer` | 弱化安全 / 需注意的功能标签底 | 「不使用生物识别」「允许卸载」标签 |
| `onTertiaryContainer` | 上述标签文字 | 同上 |
| `error` | 错误与危险操作 | 密码错误文字/圆点/手势线；「重置数据」文字按钮；「未开启」权限状态 |
| `onError` | error 填充上的文字 | 错误 Snackbar 文字（如使用） |
| `errorContainer` | 错误提示容器、冷却卡片 | 主列表顶部「保护未开启」横幅；冷却倒计时卡片 |
| `onErrorContainer` | 上述容器文字 | 横幅文字 + 操作按钮 |
| `surface` | 页面主背景 | 列表页、设置页、解锁页、引导页背景 |
| `onSurface` | 主文字/图标 | 页面标题、应用名、对话框标题、搜索输入文字 |
| `onSurfaceVariant` | 低强调文字/图标 | 分组标题文字、辅助说明、标签文字（中性）、未选中图标、拖拽把手 |
| `surfaceContainerLowest` | 最高对比容器（谨慎） | 基本不用；OLED 可选解锁页背景（不推荐，见 §10.7） |
| `surfaceContainerLow` | BottomSheet 容器（组件默认）、卡片 | 每应用面板；滚轮选择器容器 |
| `surfaceContainer` | 结构化区域 | 多选态底部操作栏、多选态顶栏背景 |
| `surfaceContainerHigh` | SearchBar 容器（组件默认）、Dialog 容器（组件默认）、键盘按钮 | 搜索栏；PIN 按键圆底；轮盘中央高亮条 |
| `surfaceContainerHighest` | 中性标签底、未选中 Switch 轨道（组件默认） | FeatureTag 中性底；Tag 未选中态 |
| `outline` | 需要 3:1 边界的描边 | 数字按钮边框（若用 Outlined 风格）；Switch 未选中边框（内建） |
| `outlineVariant` | 装饰性分割线/低强调边框 | 列表行分割线；未选中 chip 边框 |
| `inverseSurface` / `inverseOnSurface` / `inversePrimary` | Snackbar（组件默认） | 批量操作反馈、撤销 |
| `scrim` | Modal BottomSheet 遮罩（组件默认 32% 不透明） | 面板打开时 |
| `surfaceDim` / `surfaceBright` | 大屏分层（可选） | 宽度 ≥840dp 时侧栏背景，MVP 不用 |

**禁止**：用 `primary` 当文字色大面积使用（对比度随 wallpaper 变化）；用 `error` 表示「未上锁」（未上锁不是错误，用 `onSurfaceVariant`）；用硬编码 `Color(0xFF…)`；用透明度叠加制造新颜色（除组件状态层/禁用态 0.38/0.12 由 M3 自动处理）。

**功能标签（FeatureTag）配色**（4 类语义，见 §3.2）：

| 标签 | 背景 | 文字 | 语义 |
| --- | --- | --- | --- |
| 拦截通知 | `surfaceContainerHighest` | `onSurfaceVariant` | 中性防护功能 |
| 不使用生物识别 | `tertiaryContainer` | `onTertiaryContainer` | 弱化安全 |
| 允许卸载 | `tertiaryContainer` | `onTertiaryContainer` | 弱化安全（需 Root 才可关闭） |
| 独立密码 | `secondaryContainer` | `onSecondaryContainer` | 独立策略（高亮可用性） |
| 立即上锁 / N 分钟后上锁 | `primaryContainer` | `onPrimaryContainer` | 上锁时间（核心信息，始终显示） |

### 2.2 排版（Typography）

基线使用 M3 15 级字阶（`Typography()` 默认值，material3 1.4.0 token 实测值），**只选 7 个层级**，避免样式滥用。字号单位 sp，跟随系统字体缩放（§10.4）。

| Token 使用场景 | M3 style | 字号/行高/字距 | 字重 | Compose |
| --- | --- | --- | --- | --- |
| 页面标题（TopAppBar） | titleLarge | 22 / 28 / 0 | 400 | `MaterialTheme.typography.titleLarge` |
| 引导页主标题、解锁页应用名 | headlineSmall | 24 / 32 / 0 | 400 | `headlineSmall` |
| 欢迎页/关于页大标题（可选） | headlineMedium | 28 / 36 / 0 | 400 | `headlineMedium` |
| 分组标题 | titleSmall | 14 / 20 / 0.1 | 500 | `titleSmall` |
| 应用名（列表行主文案） | bodyLarge | 16 / 24 / 0.5 | 400 | `bodyLarge` |
| 辅助说明、搜索占位、Switch 行描述 | bodyMedium | 14 / 20 / 0.2 | 400 | `bodyMedium` |
| 小标签、计数、角标 | labelSmall | 11 / 16 / 0.5 | 500 | `labelSmall` |
| 按钮文字 | labelLarge | 14 / 20 / 0.1 | 500 | `labelLarge`（组件默认） |
| 搜索输入文字 | bodyLarge | 16 / 24 / 0.5 | 400 | `SearchBarDefaults.InputField` 默认 |
| PIN 数字键 | headlineMedium（28/36） | 28 / 36 / 0 | 400 | 自绘 Keypad 使用 `headlineMedium` |
| 解锁倒计时/错误提示 | titleMedium / bodyMedium | 16/24/0.2 · 14/20/0.2 | 500 / 400 | `titleMedium` / `bodyMedium` |

规则：
- 应用名允许 `maxLines = 1`，`overflow = TextOverflow.Ellipsis`；标签行允许换行 2 行。
- 不使用自定义字体（Roboto 默认即可，减少首屏体积）；品牌化字体列入 §12 待确认。
- 不做全局 `fontSize` 缩放 hack；大字号适配遵循 §10.4。

### 2.3 形状（Shape）

M3 形状刻度（[官方 shape corner radius scale](https://m3.material.io/styles/shape/corner-radius-scale)）与 Compose 1.4.0 公开映射：

| 形状 | 圆角 | Compose 1.4.0 可用性 | 本项目用途 |
| --- | --- | --- | --- |
| none | 0dp | `RectangleShape` | 无（列表行本身不圆角） |
| extraSmall | 4dp | `MaterialTheme.shapes.extraSmall` | 分割线圆角（不用）；TextField 默认 |
| small | 8dp | `MaterialTheme.shapes.small` | **FeatureTag**、Chip（组件默认）、小图标圆角 |
| medium | 12dp | `MaterialTheme.shapes.medium` | 小卡片、日期选择器等（本项目少用） |
| large | 16dp | `MaterialTheme.shapes.large` | **列表应用图标 48dp 圆角（16dp）**、对话框按钮 |
| largeIncreased | 20dp | **公开 API 不存在**（1.4.0 internal）→ 用 `RoundedCornerShape(20.dp)` 常量 | 解锁页大图标 72dp；轮盘中央高亮条；独立密码入口图标底 |
| extraLarge | 28dp | `MaterialTheme.shapes.extraLarge` | **BottomSheet 顶部**（组件默认）、**AlertDialog**（组件默认）、搜索栏胶囊（组件默认 full=28 等效） |
| extraLargeIncreased | 32dp | 公开 API 不存在 → 常量 | 暂不用 |
| extraExtraLarge | 48dp | 公开 API 不存在 → 常量 | 暂不用 |
| full | 50% | `CircleShape` | PIN 按键、状态点、Switch 轨道（组件默认） |

**光学圆角**：嵌套容器（例如图标放在 `surfaceContainer` 圆角卡片内）遵循「外圆角 − 内边距 = 内圆角」（[M3 光学圆角](https://m3.material.io/styles/shape/corner-radius-scale)）；本项目列表行无卡片容器，不涉及。应用图标 48dp + 16dp 圆角 = 33% 圆角率，符合 16–24dp 需求区间；不随动态取色/主题变化。

### 2.4 间距（Spacing）

4dp 网格。定义常量：`xxs=2, xs=4, sm=8, md=12, lg=16, xl=24, xxl=32, xxxl=48`（`object AppSpacing`）。

| 位置 | 数值 | 说明 |
| --- | --- | --- |
| 页面左右边距 | 16dp | 列表、设置；大屏内容居中最大宽 840dp（列表）/ 640dp（设置/关于） |
| TopAppBar 高度 | 64dp | M3 small app bar（material3 token 实测 64dp），状态栏 inset 由组件处理 |
| 搜索栏 | 高 56dp；左右 16dp；上下 8dp；最大宽 720dp 居中 | M3 SearchBar 容器 56dp、最大宽 720dp（[官方 specs](https://m3.material.io/components/search/specs)） |
| 分组标题 | 上间距 24dp（首组 8dp）；文字底距 4dp；行高 32dp | 标题左对齐 16dp |
| 列表行 | 最小高 72dp（有标签）/ 64dp（无标签）；左右 16dp；上下 10dp | 大于 M3 one-line 56dp，因有标签第二行 |
| 行内：图标→文字 | 16dp | 图标 48dp（M3 列表 leading avatar 40dp 的放大版，应用图标需更清晰） |
| 行内：应用名→标签行 | 4dp | |
| 行内：标签之间 | 4dp（水平/换行垂直） | 标签非交互，无需 8dp |
| 行内：文字列→Switch | 12dp | Switch 视觉右边缘距屏幕 16dp；Switch 自身有 48dp 触摸区 |
| 行分割线 | 1dp，`outlineVariant`，左右 16dp | 仅组内行之间；组尾不加 |
| 组与组之间 | 24dp | 第二组标题上间距即 24dp |
| 多选底部操作栏 | 高 80dp + 导航栏 inset；左右 16dp；按钮间距 8dp；按钮高 40dp | FilledTonalButton/TextButton 默认 40dp |
| BottomSheet | 内容左右 24dp；标题区高 56dp；功能行高 48dp；底部 24dp + 导航栏 inset | drag handle 由组件绘制（32×4dp，上下各 22dp） |
| AlertDialog | 内容 24dp；标题↔正文 16dp；正文↔按钮 24dp；按钮间距 8dp | M3 dialog 规格 |
| 解锁页 | 内容最大宽 400dp 居中；图标 72dp；图标↔提示 24dp；提示↔圆点 32dp；圆点↔键盘 40dp；键盘最大宽 320dp | |
| 键盘 | 每键 72dp 圆形；水平/垂直间距 12dp | 320dp ≈ 3×72 + 2×12 + 2×?；小屏改用 `weight(1f)` 自适应 |
| 引导页 | 内容边距 24dp；图标区 96dp；标题↔正文 12dp；底部按钮区 16dp | |
| 设置页行 | 高 56dp；左右 16dp | 与 M3 ListItem one-line 一致 |

### 2.5 海拔（Elevation）

M3 以**色调海拔**为主、阴影为辅（`ElevationTokens`：Level0=0、Level1=1dp、Level2=3dp、Level3=6dp、Level4=8dp、Level5=12dp）。

| 层 | tonalElevation | 说明 |
| --- | --- | --- |
| 页面背景 | 0 | `surface` |
| 多选底部操作栏 | 3dp | `surfaceContainer` + shadowElevation 0（避免脏边） |
| BottomSheet | 1dp | 组件默认（`SheetBottomTokens.DockedModalContainerElevation`） |
| Dialog | 6dp | 组件默认 |
| Snackbar | 6dp | 组件默认 |
| 不用 FAB | — | 主界面无 FAB（上锁入口是行内 Switch，避免双重入口） |

### 2.6 动效 Token（Motion）

**M3 曲线**（material3 1.4.0 `MotionTokens` 实测值）：emphasized `CubicBezierEasing(0.2f, 0f, 0f, 1f)`；emphasized-decelerate `(0.05f, 0.7f, 0.1f, 1f)`；emphasized-accelerate `(0.3f, 0f, 0.8f, 0.15f)`；standard `(0.2f, 0f, 0f, 1f)`；standard-decelerate `(0f, 0f, 0f, 1f)`；standard-accelerate `(0.3f, 0f, 1f, 1f)`。
**M3 时长**（[官方 easing & duration tokens](https://m3.material.io/styles/motion/easing-and-duration/tokens-specs)）：short1–4 = 50/100/150/200ms；medium1–4 = 250/300/350/400ms；long1–4 = 450/500/550/600ms；extraLong1–4 = 700/800/900/1000ms。
**Spring**（1.4.0 token 实测，用于「有弹性」的 expressive 感，替代不可用的 MotionScheme）：标准空间 spring = `dampingRatio 0.9f, stiffness 700f`；快速空间 = `0.9f, 1400f`；慢速空间 = `0.9f, 300f`；效果类 = `1.0f, 1600f`。**「Expressive 感」用** `dampingRatio 0.8f / stiffness 380f`（M3 expressive 空间 spring 实测值）与 `0.6f / 800f`（快速）——本项目在自有 `AppMotion` 中显式定义。

定义常量（实现时放 `ui/theme/Motion.kt`）：

```kotlin
object AppMotion {
    val emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val emphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val emphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    val standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    const val Short = 150; const val Medium = 300; const val Long = 450
    fun <T> spatialDefault() = spring<T>(dampingRatio = 0.9f, stiffness = 700f)
    fun <T> expressiveSpatial() = spring<T>(dampingRatio = 0.8f, stiffness = 380f)
    fun <T> fastEffects() = spring<T>(dampingRatio = 1.0f, stiffness = 3800f)
}
```

**场景动效总表**（拆解见 §7.7、§6.5）：

| # | 场景 | 时长/曲线 | 位移/缩放/透明度 | 说明 |
| --- | --- | --- | --- | --- |
| M1 | BottomSheet 展开/收起 | 组件内建 | 自下而上 + 遮罩淡入 | 1.4.0 用 spatial spring（0.9/700）show、fast effects hide |
| M2 | 页面前进（列表→设置） | 300ms emphasized-decelerate | 24dp 上滑 + fade 0→1 | 后退 200ms emphasized-accelerate，8dp 下滑 |
| M3 | 搜索展开（全屏） | 组件内建（SearchBar 动画） | 由组件处理 | 不自绘 |
| M4 | 列表行进入 | 150ms standard-decelerate | 8dp 上滑 + fade | stagger 每行 +20ms，最多 8 行后统一 |
| M5 | 行跨分组迁移（上锁/取消上锁） | `animateItem()` + 350ms spring(0.8,380) | 位置动画 + 颜色 200ms | LazyColumn key = packageName |
| M6 | FeatureTag 出现/消失 | 150ms emphasized | fade + scale 0.9→1 | `AnimatedVisibility`（expandVertically + fadeIn） |
| M7 | 多选进入/退出顶栏 | 200ms emphasized | `Crossfade` + 8dp | 顶栏高度不变（64dp），背景色 `animateColorAsState` 200ms |
| M8 | 多选底部操作栏 | 200ms emphasized-decelerate 进 / 150ms accelerate 出 | 24dp 上滑 + fade | |
| M9 | Switch 拖尾选中行勾选 | 组件内建 200ms | Checkbox 缩放 0.8→1 | |
| M10 | 解锁成功 | 400ms spring(0.6,300) | 图标 1→1.08→1；成功圆底 scale 0→1；成功校验 250ms path | 之后整屏 fade 250ms 结束 Activity |
| M11 | PIN/手势错误抖动 | 400ms keyframes | X 轴 0→-12→12→-8→8→0 dp | 同时错误色 150ms 淡入 |
| M12 | 轮盘滚动吸附 | 组件 snap | 惯性 + 吸附；选中项 scale/颜色 150ms | 每跨一格 `HapticFeedbackType.SegmentTick` |
| M13 | 倒计时/权限状态更新 | 无位移动画 | 文本直切 + 进度环 1s | 避免每秒钟动画疲劳 |
| M14 | 批量操作 Snackbar | 组件默认（4s，可撤销） | — | 见 §6.4 |

> 动效降级：Compose 动画自动尊重系统「Animator duration scale」。当 `LocalMotionDurationScale.scaleFactor == 0f` 时，跳过 M4/M7/M8/M11 的位移与抖动，只保留颜色/透明度瞬时变化（M11 用 150ms 错误色闪烁替代抖动）。禁止在 `onClick` 中手动 `delay`。

---
## 3. 通用组件规格

### 3.1 应用图标 `AppIcon`

| 属性 | 值 |
| --- | --- |
| 尺寸 | 列表 48×48dp；解锁页 72×72dp；面板标题 32×32dp；引导页 96×96dp |
| 圆角 | 列表 16dp（`MaterialTheme.shapes.large`）；解锁页 20dp（`RoundedCornerShape(20.dp)`，对应 largeIncreased）；面板 12dp |
| 内容 | `ImageBitmap`（`PackageManager.getApplicationIcon` → `toBitmap()`，按目标尺寸缩放，避免每帧缩放） |
| 占位 | 加载中：`surfaceContainerHighest` 圆角块 + 中心首字母（`titleMedium`，`onSurfaceVariant`）；失败：`Icons.Default.Android`（或自绘 vector） |
| 边框 | 无描边；深色模式下若图标为浅色透明底，可在图标后垫 `surfaceContainerHighest` 保持可见性（仅低对比时） |
| 语义 | 装饰性：`contentDescription = null`（应用名已由行/页面朗读）；避免重复朗读 |

> 缓存：`LruCache<String, ImageBitmap>`，后台 `Dispatchers.IO` 预取可见项；`LazyColumn` 滚动时用 `remember(packageName)`；切分组不重复加载。

### 3.2 功能标签 `FeatureTag`（只读）

**为什么不用 `AssistChip`**：M3 Chip 必须提供 `onClick`，会向 TalkBack 暴露「按钮」角色并产生 48dp 最小高度，行高会被撑到 96dp 以上；而本需求标签是**纯展示**。自绘 `Surface + Text` 可复用 M3 chip 视觉 token，同时不引入交互语义。

| 属性 | 值 |
| --- | --- |
| 高度 | 24dp（非交互，不要求 48dp） |
| 水平内边距 | 8dp；相邻标签水平间距 4dp；换行垂直间距 4dp |
| 圆角 | 8dp（`MaterialTheme.shapes.small`） |
| 文字 | `labelSmall`（11sp/16sp/0.5，Medium）；`maxLines = 1`；单行省略（标签文案已压缩，见下） |
| 图标 | 可选 12dp leading 图标（如 Timer 用于时间标签），与文字间距 4dp；时间标签建议带 Timer 图标以强化识别 |
| 颜色 | 见 §2.1 标签配色表 |
| 顺序 | 严格固定：`拦截通知 → 不使用生物识别 → 允许卸载 → 独立密码 → 时间标签`（时间标签始终存在，放最后） |
| 换行 | 使用 `FlowRow`（`horizontalArrangement = Arrangement.spacedBy(4.dp)`，`verticalArrangement = Arrangement.spacedBy(4.dp)`），最多 2 行；超过 2 行时第 2 行末尾显示 `+N`（`surfaceContainerHighest` 底，`onSurfaceVariant`，点击无操作，TalkBack 读「还有 N 项设置」） |
| 动画 | 出现/消失 `AnimatedVisibility`：150ms emphasized，`fadeIn + expandVertically`/`shrinkVertically`（M6） |

**标签文案映射（建议，待产品确认 §12）**

| 需求原文 | 行内标签 | 设置面板开关标题 | 设置面板辅助说明 |
| --- | --- | --- | --- |
| 显示通知 | 「拦截通知」 | 拦截通知 | 隐藏该应用的通知内容（需要通知使用权） |
| 不使用生物识别 | 「不使用生物识别」（6 字，若行宽不足用「免生物识别」） | 不使用生物识别 | 解锁该应用时不弹出指纹/人脸验证 |
| 允许卸载 | 「允许卸载」 | 允许卸载 | 关闭后阻止卸载该应用；未 Root 时系统限制，无法生效 |
| 独立密码 | 「独立密码」 | 独立密码 | 为该应用设置不同于全局密码的密码 |
| n分钟后上锁/立即上锁 | 「立即上锁」 | 关闭软件后上锁时间 | 立即上锁 / N 分钟后上锁 |
| — | 「5 分钟后上锁」（>0 时） | 同上 | 时间标签文案：`"${n} 分钟后上锁"` |

### 3.3 列表行 `AppLockRow`（核心组件）

#### 3.3.1 结构（ASCII 线框）

```
┌────────────────────────────────────────────────────────────────────┐
│ 16   ┌───────┐  16  微信（bodyLarge，单行省略）        12   (Switch)  16 │
│      │ 48×48 │       [拦截通知] [5 分钟后上锁]             52×32      │
│      │ 16dp  │                                                     │
│      └───────┘                                                     │
└────────────────────────────────────────────────────────────────────┘
   ↑ 左侧可点击区（weight 1f）：点击=更多设置；长按=进入多选
   ↑ 右侧 Switch：唯一可改变上锁状态的控件
```

| 属性 | 规格 |
| --- | --- |
| 最小高度 | 72dp（有标签）；无标签（理论上时间标签始终显示，故一般 ≥72dp）。`heightIn(min = 72.dp)`，内容多时自然增高 |
| 水平 padding | start 16dp（页面边距），end 16dp |
| 垂直 padding | 10dp（top/bottom），标签换行时自然增高 |
| 可点击区 | 左侧 Row：`weight(1f)`、`fillMaxHeight()`、`padding(start=16, top=10, bottom=10, end=8)`；点击/长按只在此区域 |
| 图标 | 48dp；与文字列间距 16dp |
| 文字列 | `Column(verticalArrangement = spacedBy(4.dp))`；应用名 `bodyLarge`、`maxLines=1`、`TextOverflow.Ellipsis`；标签行 `FlowRow` |
| Switch 区 | 右侧，`Switch` 视觉 52×32dp（M3 token 实测）；自带 `minimumInteractiveComponentSize()`（48dp 触摸目标）与状态层；end padding 16dp 由外层提供；与文字列间距 12dp |
| 分割线 | 组内行之间 1dp `outlineVariant`，start/end 16dp；用 `HorizontalDivider` 或 `LazyColumn` 内 item 绘制 |
| 选中态（多选） | 行背景 `secondaryContainer`（`animateColorAsState` 200ms）；文字 `onSecondaryContainer`；Switch 替换为 `Checkbox`（24dp 视觉、48dp 触摸、`onCheckedChange = null` 由行处理） |
| 按压缩放/涟漪 | 使用 M3 默认 ripple（`LocalIndication`）；**禁止**自定义整行 scale 动画，保持与系统列表一致 |
| 保存中 | 乐观更新：点击立即切换 Switch；后台写入失败时回滚 + Snackbar「设置未保存，请重试」（错误原因见 §4.6） |
| 禁用 | 无（已上锁/未上锁行都可交互） |

#### 3.3.2 交互分区（需求关键：只有 Switch 改变状态）

**结构上让两者成为兄弟节点**，而不是父子：

```kotlin
@Composable
fun AppLockRow(
    app: AppEntry,
    selectionMode: Boolean,
    selected: Boolean,
    onOpenDetail: () -> Unit,        // 点击行（仅已上锁行会触发；未上锁行为由 onLockedRowClick 策略决定）
    onEnterSelection: () -> Unit,    // 长按
    onToggleSelection: () -> Unit,   // 多选态点击
    onLockedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp)
            .background(
                if (selectionMode && selected) MaterialTheme.colorScheme.secondaryContainer
                else Color.Transparent
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // ---- 左：可点击/长按区域 ----
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .then(
                    if (selectionMode) {
                        Modifier.toggleable(
                            value = selected,
                            onValueChange = { onToggleSelection() },
                            role = Role.Checkbox,          // 行级复选框语义
                        )
                    } else {
                        Modifier.combinedClickable(
                            onClickLabel = "打开更多设置",   // TalkBack 自定义动作文案
                            onLongClickLabel = "进入多选",
                            onClick = onOpenDetail,
                            // combinedClickable 默认已带 LongPress 触觉（hapticFeedbackEnabled=true），无需手动触发
                            onLongClick = onEnterSelection,
                        )
                    }
                )
                .padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(app, size = 48.dp, corner = 16.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    app.label,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (app.isLocked) FeatureTagRow(app.features)  // FlowRow，无交互语义
            }
        }

        // ---- 右：Switch（正常模式）/ Checkbox（多选模式）----
        Box(
            modifier = Modifier
                .padding(start = 12.dp, end = 16.dp)
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (selectionMode) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null,   // 行已提供 toggleable 语义，避免重复/冲突
                    modifier = Modifier.clearAndSetSemantics { }, // 纯视觉
                )
            } else {
                Switch(
                    checked = app.isLocked,
                    onCheckedChange = onLockedChange,
                    modifier = Modifier.semantics {
                        contentDescription = "${app.label} 上锁开关"
                    },
                )
            }
        }
    }
}
```

**为什么这样能保证「只有 Switch 响应切换」**

1. **事件命中顺序**：Compose 指针事件按布局树从上到下命中，**子节点先于父节点**。Switch 与左侧点击区是兄弟；点了 Switch 时，事件只会命中 Switch 子树，左侧 `combinedClickable` 根本不在命中路径上。反之点左侧文字/图标/标签时，只有左侧 `combinedClickable` 收到事件。
2. **不要给整行 `Row` 加 `clickable`**。若整行 clickable 而 Switch 是子节点，Switch 的 `toggleable` 会消费事件，行不会触发——功能上也能工作，但**语义树**里会出现「可点击的行（onClick）」+「可切换的开关（onToggle）」两层可聚焦节点，TalkBack 会读出嵌套/重复动作，且行点击与 Switch 点击的语音标签会混淆。本规格用兄弟结构从根上避免。
3. **不要用 `Modifier.clickable` 包住 Switch 再在 Switch 内 `onCheckedChange` 里加 `return`**：这无法阻止 ripple/状态层与语义混叠。
4. **Switch 的最小触摸目标**：material3 `Switch` 内部调用 `Modifier.minimumInteractiveComponentSize()`（源码实测），因此视觉 52×32dp，实际可点区域 ≥48×48dp，满足无障碍 48dp 要求；行高 72dp 保证上下不重叠。
5. **点击右侧 16dp 外边距**是死区（不触发任何动作）：可接受；若产品要求「点到 Switch 周围也算开关」，可把 Switch 外层 Box 改为 `clickable { onLockedChange(!app.isLocked) }`——**不推荐**，因为会扩大误触范围。
6. **长按**：`combinedClickable` 默认长按触发 `onLongClick` 并带 `HapticFeedbackType.LongPress`；长按 500ms（系统阈值）进入多选，此时**不**触发详情面板。

#### 3.3.3 语义（TalkBack）规格

| 节点 | 语义 | 朗读示例 |
| --- | --- | --- |
| 左侧点击区（普通模式） | 合并子节点（图标无 description、应用名、标签文本）；`stateDescription = "已上锁" / "未上锁"`；onClick 动作「打开更多设置」；onLongClick 动作「进入多选」 | 「微信，已上锁，拦截通知，5 分钟后上锁，双击打开更多设置」 |
| Switch | M3 默认 toggleable 语义；`contentDescription = "微信 上锁开关"`；state 已开启/已关闭 | 「微信 上锁开关，开关，已开启，双击切换」 |
| 左侧点击区（多选模式） | `toggleable`，`role = Checkbox`，`stateDescription = "已选择"/"未选择"` | 「微信，已选择，复选框」 |
| Checkbox（视觉） | `clearAndSetSemantics { }` 清除，避免重复 | — |
| 分组标题 | `Modifier.semantics { heading() }` + 计数 | 「已上锁，12 个应用，标题」 |
| 计数变化（批量操作） | Snackbar / `liveRegion = LiveRegionMode.Polite` | 「已为 3 个应用开启拦截通知」 |

**文案资源**（`strings.xml`，便于 RTL/翻译）：`app_lock_switch_desc = "%1$s 上锁开关"`、`row_more_settings = "打开更多设置"`、`row_enter_selection = "进入多选"`、`state_locked = "已上锁"`、`state_unlocked = "未上锁"`。

### 3.4 分组标题 `GroupHeader`

| 属性 | 值 |
| --- | --- |
| 布局 | `Row`，左右 16dp，上间距 24dp（首组 8dp），下间距 4dp，最小高 32dp，底部对齐 |
| 标题 | `titleSmall`（14sp/Medium），`onSurfaceVariant`；文案：「已上锁」/「未上锁」 |
| 计数 | 标题后 8dp：`labelLarge`（14sp/Regular）`onSurfaceVariant`，文案「· 12」；当数量为 0 时隐藏计数 |
| 可选操作 | 「全部上锁」在未上锁分组右侧（`TextButton`，仅当未上锁数 ≥2 且非多选态显示）；点击 → 确认对话框「将全部 N 个应用上锁？」→ 批量上锁 + Snackbar 撤销。MVP 可先不做（列入 §12） |
| 语义 | `heading()`；整组可被 TalkBack 快速跳转 |
| 附注 | 若分组为空：已上锁分组隐藏（避免空标题）；未上锁分组始终显示（其空态见 §4.6） |

### 3.5 主界面顶栏 `MainTopBar`

| 属性 | 值 |
| --- | --- |
| 组件 | `TopAppBar`（`@ExperimentalMaterial3Api`），small 版，高度 64dp；固定不随滚动折叠（两分组内容少，保持搜索入口常驻） |
| 标题 | 「应用锁」，`titleLarge`（22sp），`onSurface`，左对齐（start padding 16dp） |
| 左侧 | 无（顶层页面不加返回） |
| 右侧 actions | ① 排序 `IconButton(Icons.AutoMirrored.Filled.Sort?)`（`Icons.Default.Sort`，contentDescription「排序」）；② 设置 `IconButton(Icons.Default.Settings)`（contentDescription「设置」）。图标 24dp；IconButton 最小 48dp |
| 容器色 | `surface`；`scrolledContainerColor` 不使用（固定不滚动） |
| 搜索栏 | 顶栏下方独立一行（见 §3.5.1）；上下 8dp |
| 多选态 | 替换为 `ContextualTopAppBar`（§6.2），`AnimatedContent` 200ms 切换 |

#### 3.5.1 搜索栏（M3 SearchBar 1.4.0 新 API）

| 属性 | 值 |
| --- | --- |
| 组件 | `SearchBar(state = searchBarState, inputField = { … })` + `ExpandedFullScreenSearchBar(state, inputField)`（均 `@ExperimentalMaterial3Api`） |
| 折叠态尺寸 | 高 56dp；左右 16dp；最大宽 720dp，水平居中；形状 full（胶囊，≈28dp） |
| 容器色 | `surfaceContainerHigh`（组件默认 token）；高度 3 级 elevation（组件默认） |
| 占位 | 「搜索应用」（`bodyLarge`，`onSurfaceVariant`） |
| leading | 折叠时 `Icons.Default.Search`（24dp，`onSurface`）；展开时 `IconButton(ArrowBack)`，contentDescription「退出搜索」 |
| trailing | query 非空时 `IconButton(Icons.Default.Close)`（「清除」）；否则无 |
| 交互 | 点击/聚焦 → 展开为全屏搜索（组件内建动画）；`onSearch` 收起键盘；返回键（系统/箭头）收起 |
| 展开结果 | 全屏搜索页：顶部复用同一 `inputField`；下方结果列表复用 `AppLockRow`（普通模式），按「已上锁/未上锁」分组；空结果 = 空态（§4.6） |
| 结果点击 | 与主列表一致：已上锁行 → 收起搜索 + 打开该应用面板；未上锁行 → 按 §4.4 策略（推荐：收起搜索并进入多选？**不**，推荐无操作；见 §12-2） |
| 键盘 | `TextFieldState` + IME action Search；请求焦点由组件处理 |
| 语义 | `SearchBarDefaults.InputField` 自带 search 语义与 stateDescription；全屏展开时 `paneTitle` 由组件提供 |

```kotlin
// 主界面顶栏 + 搜索（骨架）
val searchBarState = rememberSearchBarState()
val textFieldState = rememberTextFieldState()
val scope = rememberCoroutineScope()
val inputField = @Composable {
    SearchBarDefaults.InputField(
        textFieldState = textFieldState,
        searchBarState = searchBarState,
        onSearch = { scope.launch { searchBarState.animateToCollapsed() } },
        placeholder = { Text("搜索应用") },
        leadingIcon = {
            if (searchBarState.currentValue == SearchBarValue.Expanded) {
                IconButton(onClick = { scope.launch { searchBarState.animateToCollapsed() } }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "退出搜索")
                }
            } else {
                Icon(Icons.Default.Search, contentDescription = null)
            }
        },
        trailingIcon = {
            if (textFieldState.text.isNotEmpty()) {
                IconButton(onClick = { textFieldState.clearText() }) {
                    Icon(Icons.Default.Close, contentDescription = "清除")
                }
            }
        },
    )
}
Scaffold(
    topBar = {
        Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
            MainTopBar(onSortClick = { sortMenuExpanded = true }, onSettingsClick = onOpenSettings)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                SearchBar(
                    state = searchBarState,
                    inputField = inputField,
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .fillMaxWidth()
                        .widthIn(max = 720.dp),
                )
            }
        }
    },
    // ... content
)
// 与折叠搜索栏配对，展开时以全屏 dialog 呈现结果
ExpandedFullScreenSearchBar(state = searchBarState, inputField = inputField) {
    SearchResultList(query = textFieldState.text.toString(), onRowClick = { app -> … })
}
```

> 备选（若希望 MVP 不引入 experimental 搜索 API）：使用 `OutlinedTextField` + `Icons.Search` 作为固定搜索行，点击后进入一个普通全屏路由 `search`，同样复用 `AppLockRow`。视觉上保留 56dp 高、28dp 圆角、`surfaceContainerHigh` 背景即可。差异：无展开/收起过渡动画、无全屏 dialog 内建语义，需自行加 `BackHandler`。**推荐正式版用官方 SearchBar**，因为 1.4.0 已提供完整实验 API 且行为符合 M3。

### 3.6 排序菜单 `SortMenu`

| 属性 | 值 |
| --- | --- |
| 触发 | 顶栏排序 `IconButton`；`DropdownMenu` 锚定在按钮下方（`Box` 包裹） |
| 菜单项 | 名称 A→Z（默认）、名称 Z→A、最近解锁、最近安装 |
| 菜单项样式 | M3 `DropdownMenuItem`：高 48dp、左右 12dp、文字 `bodyLarge`；trailing 16dp 位置显示 `Icons.Default.Check`（选中项），未选中不显示 |
| 语义 | 菜单容器 `Modifier.semantics { }` 默认；选中项 `Modifier.semantics { selected = true }`，TalkBack 读「已选中」 |
| 排序语义 | 排序**只在各自分组内**生效（已上锁组、未上锁组各自排序）；分组本身由上锁状态决定，因此「按上锁状态排序」无意义，改为分组（见 §12-5） |
| 记忆 | 排序选择持久化（DataStore/SharedPreferences），重启后保留 |

### 3.7 权限保护横幅 `ProtectionBanner` 与状态胶囊 `StatusPill`

**ProtectionBanner**（主列表顶部、搜索栏下方，仅在关键权限缺失时出现）

| 属性 | 值 |
| --- | --- |
| 容器 | 全宽 `Surface`，`errorContainer`，圆角 16dp（左右 16dp 外边距），内部 padding 16dp |
| 布局 | 左 icon 24dp（`Icons.Default.Warning`，`onErrorContainer`）；中 `Column`：标题「保护未开启」（`titleSmall`），正文列出缺失项「无障碍服务未开启、通知使用权未开启」（`bodyMedium`，`onErrorContainer`）；右 `TextButton("去开启")` |
| 高度 | 约 72–88dp（随文字换行） |
| 交互 | 整行不可点；只有「去开启」可点；「去开启」→ 跳到第一个缺失权限的引导步骤 |
| 语义 | `liveRegion = Polite`；容器 `mergeDescendants = true`；按钮独立可聚焦 |
| 关闭 | 不提供关闭（安全提示必须常驻直到修复）；若产品要求可关闭，则降级为 `surfaceContainerHigh` 小条 + 「查看」 |

**StatusPill**（设置页/引导页权限状态）

| 状态 | 背景/文字 | 文案 |
| --- | --- | --- |
| `Granted` | `primaryContainer` / `onPrimaryContainer` | 已开启 |
| `Denied` | `errorContainer` / `onErrorContainer` | 未开启 |
| `NotApplicable` | `surfaceContainerHighest` / `onSurfaceVariant` | 不适用（如无指纹硬件） |
| `Unknown` | `outlineVariant` 描边、`onSurfaceVariant` 文字 | 检测中… |
| 样式 | 高 24dp、左右 8dp、圆角 full（胶囊，`labelSmall`），与文字间距 8dp | |

### 3.8 设置行 `SettingsRow`（设置页/引导页复用）

与 `AppLockRow` 相同的「兄弟节点」事件分区原则；变体：

| 变体 | 结构与行为 |
| --- | --- |
| Toggle | 左：标题（`bodyLarge`）+ 可选辅助说明（`bodyMedium`，`onSurfaceVariant`）；右：`Switch`（只有它可切换）；行本身**不可点**（避免与 Switch 冲突）；点击空白无操作 |
| Navigation | 整行可点（`clickable(onClickLabel = …)`），右侧 `Icons.AutoMirrored.Filled.KeyboardArrowRight`（24dp，`onSurfaceVariant`，装饰） |
| Status | 右侧 `StatusPill`（+ 可选 chevron）；整行可点跳系统设置 |
| Danger | 文字/图标 `error`，整行可点 → 确认对话框；不做 Switch |
| 尺寸 | 高 56dp（单行）/ 72dp（带辅助说明）；左右 16dp；标题与右侧最小间距 16dp；组内分割线 1dp `outlineVariant` 左缩进 16dp |

### 3.9 空/加载/错误态组件

| 状态 | 规格 |
| --- | --- |
| 加载（主列表首次） | 居中 `CircularProgressIndicator`（48dp，`primary`）+ 下方 16dp 「正在读取应用…」（`bodyMedium`，`onSurfaceVariant`）。超过 300ms 才显示（避免闪烁） |
| 空（无应用，理论上不出现） | 图标 64dp（`Icons.Default.Apps`，`onSurfaceVariant`）+ 标题「没有可管理的应用」+ 说明 |
| 空（已上锁分组为空） | 不渲染该分组；在未上锁分组顶部显示提示卡（`surfaceContainerLow`，圆角 16dp，16dp 内边距）：「还没有上锁的应用。打开右侧开关即可上锁。」（`bodyMedium`）；不用插图 |
| 空（搜索无结果） | 图标 64dp（`Icons.Default.SearchOff`）+ 「未找到「%1$s」」+ 辅助「试试其他关键词」；不显示「清除搜索」按钮（顶栏已有） |
| 错误（读取失败） | `errorContainer` 卡片 + 「读取应用列表失败」+ `TextButton("重试")`，并提供 `error` 详情折叠（仅 debug 显示） |
| 保存失败 | 行状态回滚 + `Snackbar`「设置未保存，请重试」（`SnackbarDuration.Short`） |
| 权限缺失 | `ProtectionBanner`（§3.7） |

### 3.10 反馈：Snackbar 与撤销

- 批量操作/危险操作后统一用 `SnackbarHostState.showSnackbar(message, actionLabel = "撤销", duration = SnackbarDuration.Short)`（约 4s）。
- 需要确认不可逆操作时用 `AlertDialog`，**不要**用 Snackbar 代替确认。
- Snackbar 位置：`Scaffold(snackbarHost = { SnackbarHost(hostState) })`；多选态时因存在 `bottomBar`，Scaffold 会自动把 Snackbar 抬到操作栏上方。
- 撤销窗口内再次操作：新的 Snackbar 替换旧的，旧撤销失效（记录一次的 `previousState`）。
- 无障碍：Snackbar 自带 `liveRegion`；撤销按钮可聚焦。

---
## 4. 主列表页（`main`）

### 4.1 页面结构（Compose 组件树草案）

```kotlin
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    state: MainUiState,
    onQueryChange: (String) -> Unit,
    onSortChange: (SortOption) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDetail: (String) -> Unit,
    onToggleLock: (String, Boolean) -> Unit,
    onLongPress: (String) -> Unit,
    onSelectionAction: (SelectionAction) -> Unit,
    snackbarHostState: SnackbarHostState,
) {
    Scaffold(
        topBar = { /* 见 §3.5：TopAppBar + SearchBar */ },
        bottomBar = {
            // 仅多选态存在：SelectionActionBar（§6.4）
            AnimatedVisibility(state.selection != null) { SelectionActionBar(/* … */) }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = MaterialTheme.colorScheme.surface,
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            ProtectionBanner(state.protectionBanner, onFix = …) // 有缺失时显示
            when {
                state.isLoading -> LoadingState()
                state.error != null -> ErrorState(state.error, onRetry = …)
                else -> AppList(
                    apps = state.filteredSortedApps(),
                    query = state.query,
                    selection = state.selection,
                    onOpenDetail = onOpenDetail,
                    onToggleLock = onToggleLock,
                    onLongPress = onLongPress,
                    onToggleSelection = { onSelectionAction(ToggleSelection(it)) },
                )
            }
        }
    }
}

@Composable
private fun AppList(/* … */) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        // bottom 再叠加导航栏 inset：
        // Modifier.navigationBarsPadding() 或 contentPadding bottom += systemBars.bottom
    ) {
        item(key = "header_locked", contentType = "header") {
            GroupHeader(title = "已上锁", count = locked.size)
        }
        items(locked, key = { it.packageName }, contentType = { "row" }) { app ->
            AppLockRow(/* 普通/多选 */)
            if (app != locked.last()) HorizontalDivider(
                modifier = Modifier.padding(horizontal = 16.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
        }
        item(key = "locked_empty_hint", contentType = "hint") {
            if (locked.isEmpty()) LockedEmptyHint()   // 「还没有上锁的应用…」
        }

        item(key = "header_unlocked", contentType = "header") {
            GroupHeader(title = "未上锁", count = unlocked.size)
        }
        items(unlocked, key = { it.packageName }, contentType = { "row" }) { app ->
            AppLockRow(/* … */)
            if (app != unlocked.last()) HorizontalDivider(…)
        }
        item(key = "footer") { Spacer(Modifier.height(8.dp)) }
    }
}
```

> 分组标题**不使用** `stickyHeader`（1.10.4 中仍属实验 API 且有 inset 兼容问题）；顶栏固定（不折叠）时分组标题滚动即可。

### 4.2 宽度与 inset

| 场景 | 规则 |
| --- | --- |
| 手机竖屏 | 列表全宽，左右 16dp（行内 padding） |
| 宽度 ≥600dp | 列表内容最大宽 840dp 居中；顶栏标题/操作也居中于同一容器 |
| 宽度 ≥840dp | 主列表可考虑双栏（左已上锁/右未上锁），**MVP 不做**，保持单列居中，避免两套交互（§10.4） |
| 状态栏 | `TopAppBar` 自动处理 `statusBars` inset；搜索栏紧随其后 |
| 导航栏 | `Scaffold` 的 `contentWindowInsets` 默认 `safeDrawing`；列表 `bottom = 24dp + navigationBars`；多选操作栏自身 `navigationBarsPadding()` |
| 横屏 | 同「宽度 ≥600dp」规则；`Scaffold` 顶部栏不透明避免内容透出 |

### 4.3 数据流与排序

- **加载**：`PackageManager.queryIntentActivities(MAIN/LAUNCHER)`（只取带 launcher 图标的应用）→ `Dispatchers.IO` → 合并本地存储的上锁/功能状态 → 按 `label` 排序（`Collator.getInstance(Locale.getDefault())`，中文按拼音/系统规则）。
- **分组**：`isLocked` 决定；两组分别排序。
- **排序选项**（默认 `NAME_ASC`，且在各自分组内生效）：

| 选项 | 规则 | 依赖 |
| --- | --- | --- |
| 名称 A→Z（默认） | `Collator` 升序；大小写不敏感 | 无 |
| 名称 Z→A | `Collator` 降序 | 无 |
| 最近解锁 | `lastUnlockedAt` 降序；无记录排最后；无记录项内部按名称 | 本应用记录（**不需要** `PACKAGE_USAGE_STATS` 权限） |
| 最近安装 | `firstInstallTime` 降序；相同则名称 | `PackageInfo.firstInstallTime` |

> **不建议**用 `UsageStatsManager`（最近使用）作为排序：需要在引导里再加一个「使用情况访问」权限，收益低、隐私敏感。若产品坚持「最近使用」，必须新增引导步骤与设置项，并接受权限缺失时降级排序（列入 §12-5）。
- **搜索**：`query.trim()`；匹配 `label.contains(query, ignoreCase = true)`；后续可扩展拼音首字母（`Collator`/索引）——MVP 只做包含匹配。查询不改变分组，只过滤；空字符串显示全部。
- **搜索 + 排序共存**：搜索态隐藏排序按钮（全屏搜索页），收起后恢复；排序选择保留。

### 4.4 行点击行为（关键产品决策）

| 行类型 | 单击行（非 Switch） | 长按行 | Switch |
| --- | --- | --- | --- |
| **已上锁** | 打开「每应用设置面板」（§5，高度约 1/4 屏，可滚动） | 进入多选（并选中该行） | 关闭 → 移入「未上锁」分组 |
| **未上锁** | 打开「上锁引导面板」（复用 §5 面板，只读展示 5 项功能说明 + 底部 `FilledButton("上锁")`；面板内开关不可操作） | 进入多选（批量上锁） | 打开 → 移入「已上锁」分组 |

**为什么未上锁行不建议「无操作」**：M3 交互状态规范中，不可交互元素不应有 ripple/按压反馈；但完全无反馈的行会让用户反复点按（特别是左侧文字区），并把「批量上锁」唯一入口压在长按（发现性差）。「打开上锁引导面板」既提供了信息可发现性，又不违反「只有 Switch 能改变开关状态」——面板里改变状态的是显式按钮，且未上锁行本来就没有需要保护的开关状态。

**备选（列入 §12-2）**：未上锁行单击无操作（需实现为无 ripple 的长按检测），视觉上完全静默。若产品选此方案，实施要点：`Modifier.pointerInput` + `detectTapGestures(onLongPress = …)` + `Modifier.semantics { onLongClick(label = "进入多选") { … } }`，**不要**用 `combinedClickable(onClick = {})`（会产生无意义的 ripple 与「按钮」语义）。

### 4.5 Switch 切换流程（状态机 + 反馈）

```mermaid
stateDiagram-v2
    [*] --> 未上锁
    未上锁 --> 写入中: 打开 Switch（乐观更新）
    已上锁 --> 写入中: 关闭 Switch（乐观更新）
    写入中 --> 已上锁: 持久化成功 / 行带animateItem迁入已上锁分组
    写入中 --> 未上锁: 持久化成功（关闭）
    写入中 --> 回滚: 失败
    回滚 --> 未上锁: 恢复原状态 + Snackbar「设置未保存，请重试」
    回滚 --> 已上锁: 恢复原状态 + Snackbar
```

| 步 | 行为 |
| --- | --- |
| 1 | `Switch.onCheckedChange` → 立即更新 UI（乐观，无 spinner，避免闪烁）→ 触觉反馈 `HapticFeedbackType.ToggleOn / ToggleOff` |
| 2 | 持久化（DataStore，`Dispatchers.IO`）；成功后 `animateItem()` 让行迁移到目标分组（M5，350ms spring） |
| 3 | 失败：回滚状态 + Snackbar「设置未保存，请重试」（Short） |
| 4 | 无障碍：切换后通过 `liveRegion = Polite` 的隐藏文本/Snackbar 播报「微信 已上锁」；无需重复朗读 Switch 自身状态（系统已读） |
| 5 | 若已进入搜索态：行在过滤结果中迁移；若不再匹配查询则自然消失（无需额外处理） |

> 上锁/解锁是否触发「立即锁屏」动画？否——这只是列表状态切换。真正的解锁页只在受保护应用启动时由无障碍服务触发。

### 4.6 页面级状态清单

| 状态 | 触发 | UI |
| --- | --- | --- |
| 初始加载 | 首次进入、`apps` 为空 | 居中 `CircularProgressIndicator` + 「正在读取应用…」；延迟 300ms 出现 |
| 刷新 | 从设置/引导返回、`onResume` | 不显示全屏 loading；静默刷新（列表保持，差异用 `animateItem()`） |
| 加载失败 | PackageManager 异常 | `ErrorState` + 重试 |
| 正常 | — | 两组列表 |
| 搜索态 | 点击搜索栏 | 全屏搜索 dialog（§3.5.1） |
| 搜索空 | query 无匹配 | 空态（§3.9） |
| 多选态 | 长按行 | 上下文顶栏 + 底部操作栏（§6） |
| 保护未就绪 | 无障碍/悬浮窗缺失 | `ProtectionBanner`（**不阻塞**列表浏览） |
| 应用列表为空 | 无 launcher 应用（极罕见） | 页面级空态 |

### 4.7 主列表验收点

- [ ] 点击行内文字/图标/标签不会改变任何 Switch 状态；只有 Switch 自身切换时状态改变。
- [ ] 行点击命中区域覆盖除 Switch 之外的整行（含左侧图标、应用名、标签、空白），右侧 Switch 之外的 16dp 边距为静默区。
- [ ] Switch 触摸目标 ≥48dp；行高 ≥72dp，不与相邻行重叠。
- [ ] 已上锁行点击 → 1/4 屏面板（见 §5）；未上锁行点击 → 上锁引导面板；两者都不改变 Switch 状态。
- [ ] 长按任意行 → 多选；长按不触发面板打开（无 click 事件冒泡）。
- [ ] Switch 切换后行在 350ms 内移动到目标分组；`LazyColumn` 无闪烁、滚动位置不跳。
- [ ] 标签顺序固定、超 2 行折叠为 `+N`；TalkBack 按「应用名 → 状态 → 标签 → 操作」顺序朗读。
- [ ] 搜索输入 200ms 内出结果（<200 个应用的过滤应为即时）；搜索态返回键先退键盘再收起搜索。
- [ ] 排序切换后两组分别重排；重启后排序保留。
- [ ] 所有文字在 200% 字体缩放下不截断（应用名单行省略除外），行高自适应。

---
## 5. 每应用设置面板（1/4 屏 `ModalBottomSheet`）

### 5.1 组件选型与 M3 默认值（material3 1.4.0 实测）

使用 `ModalBottomSheet`（`@ExperimentalMaterial3Api`）。其默认值来自 `BottomSheetDefaults` / `SheetBottomTokens`，**不要覆盖**，除非本节明确要求：

| 属性 | 默认值 | 说明 |
| --- | --- | --- |
| 形状 | `extraLarge` 顶部圆角（28dp） | `BottomSheetDefaults.ExpandedShape` |
| 容器色 | `surfaceContainerLow` | M3 底部面板标准容器 |
| 遮罩 | `scrim` 32% | `BottomSheetDefaults.ScrimColor` |
| 最大宽度 | 640dp（`SheetMaxWidth`），水平居中 | 平板/横屏不会拉满全宽 |
| 拖拽把手 | 32dp 宽 × 4dp 高，上下各 22dp，整体 48dp 高 | `BottomSheetDefaults.DragHandle()` |
| contentWindowInsets | `safeDrawing` 的 Top + Bottom | 内容自动避开导航栏 |
| 预测性返回 | 内建（`ModalBottomSheetDialogWrapper` 已实现） | 无需自行处理 |
| 关闭 | 点遮罩 / 下滑 / 返回键 → `onDismissRequest` | |

### 5.2 高度：为什么可以做到「约 1/4 屏」以及如何实现

material3 1.4.0 的 `ModalBottomSheetContent` 用**内容实测高度**计算锚点（源码逻辑）：

```text
fullHeight = constraints.maxHeight                    // 可用屏幕高度
Hidden at fullHeight
if (sheetContentHeight > fullHeight / 2 && !skipPartiallyExpanded)
    PartiallyExpanded at fullHeight / 2               // 注意：是「半屏」锚点，不是半内容
if (sheetContentHeight != 0)
    Expanded at max(0, fullHeight - sheetContentHeight) // 内容多高，面板就多高
```

**结论与实现要点：**

1. `ModalBottomSheet` 的展开高度 = 内容高度。把内容高度固定为屏幕高度的 25%，面板就停在屏幕下方 25% 处；**不要**在内容里 `fillMaxHeight()`。
2. 当内容高度 > 屏高一半时（短面板不会触发；横屏/超大字号可能触发），默认会多出一个半屏 `PartiallyExpanded` 锚点，导致「第一次上滑只到半屏」。因此本项目固定 `rememberModalBottomSheetState(skipPartiallyExpanded = true)`，只保留 Hidden / Expanded 两个锚点。
3. 面板内部内容高于面板时，使用**内部滚动**（`Column.verticalScroll`），不改变面板高度；这正好避免「内容变高 → 锚点变化 → 面板跳动」。
4. 不要在 `ModalBottomSheet` 外层再包 `fillMaxSize`/`heightIn` 约束来「压缩」面板：对话框窗口本身是全屏的，约束会破坏锚点计算。

```kotlin
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppDetailSheet(
    app: AppEntry,
    rootState: RootState,
    biometricUsable: Boolean,
    onDismiss: () -> Unit,
    onNavigate: (AppDetailAction) -> Unit,
) {
    val screenH = LocalConfiguration.current.screenHeightDp.dp
    // 目标：约 1/4 屏；设下限保证小屏可用，设上限避免横屏过大
    val panelHeight = (screenH * 0.25f)
        .coerceIn(216.dp, 300.dp)
        .coerceAtMost(screenH * 0.5f)

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        sheetMaxWidth = 640.dp,
        // 其余全部用 M3 默认：shape/containerColor/scrim/dragHandle/contentWindowInsets
    ) {
        Box(Modifier.fillMaxWidth().height(panelHeight)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp)
            ) {
                // 1) 标题行 44dp
                Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(app, size = 24.dp, corner = 8.dp)
                    Spacer(Modifier.width(12.dp))
                    Text(app.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    TextButton(onClick = { scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() } }) {
                        Text("完成")
                    }
                }
                // 2) 功能行（48dp / 有说明时 64dp）
                FeatureSwitchRow(
                    title = "拦截通知",
                    checked = app.features.interceptNotifications,
                    onCheckedChange = { onNavigate(SetFeature(Feature.InterceptNotifications, it)) },
                )
                FeatureSwitchRow(
                    title = "不使用生物识别",
                    checked = app.features.skipBiometric,
                    enabled = biometricUsable,
                    supportingText = if (!biometricUsable) "设备未录入生物识别或硬件不支持" else null,
                    onCheckedChange = { onNavigate(SetFeature(Feature.SkipBiometric, it)) },
                )
                FeatureSwitchRow(
                    title = "允许卸载",
                    checked = app.features.allowUninstall,
                    enabled = rootState == RootState.GRANTED,
                    supportingText = if (rootState != RootState.GRANTED) "未获取 Root：系统不允许应用阻止卸载" else null,
                    onCheckedChange = { onNavigate(SetFeature(Feature.AllowUninstall, it)) },
                )
                NavigationFeatureRow(
                    title = "独立密码",
                    value = if (app.features.independentPassword) "已设置" else "未设置",
                    onClick = { scope.launch { sheetState.hide() }.invokeOnCompletion { onNavigate(EditIndependentPassword(app.packageName)) } },
                )
                NavigationFeatureRow(
                    title = "关闭软件后上锁时间",
                    value = autoLockLabel(app.features.autoLockDelayMinutes),
                    onClick = { onNavigate(PickAutoLockDelay) },
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}
```

| 高度计算（1080×2400dp 典型屏高 ≈ 900dp 可用） | 值 |
| --- | --- |
| 面板高度（0.25 × 900dp = 225dp，取 clamp 216–300） | **225dp** |
| 内容自然高度：drag handle 48 + 标题 44 + 4×开关行（48/64）+ 2×导航行 48 + 底部 8 | **≈ 344–376dp** |
| 结论 | 面板需要内部滚动；**首屏可见**：handle + 标题 + 前 2~3 个开关（滚动可见独立密码/时间） |

> **需求张力（必须由产品确认，见 §12-1）**：5 个 48dp 触摸目标的设置项无法同时塞进 1/4 屏（最低约 344dp）。本规格按「面板严格 25% 高 + 内容内滚动」实现；若产品接受，更易用的方案是面板高度改为 **内容自适应 ≈ 40–45% 屏**（不用滚动）。两者实现仅差 `panelHeight` 一行，建议上线前 A/B 或按 §12-1 决策。

**滚动可发现性**：内容底部加 12dp 高的 `Brush.verticalGradient(listOf(Color.Transparent, surfaceContainerLow))` 渐隐遮罩；滚动到末尾自动消失（`rememberScrollState().canScrollForward`）。不要使用「上滑查看更多」文字。

### 5.3 面板内容规格

| # | 行类型 | 标题 | 右侧 | 禁用条件 | 说明 |
| --- | --- | --- | --- | --- | --- |
| 1 | Switch | 拦截通知 | `Switch`（48dp 触摸） | 通知使用权未开启时**不**禁用（开启后提示去授权，见 §5.4），避免用户以为不能开 | 保存即生效；失败内联提示 |
| 2 | Switch | 不使用生物识别 | `Switch` | 设备无生物识别硬件/未录入，或全局生物识别开关关闭 | 禁用时行高 64dp，辅助说明 `bodySmall`(12sp/16) `onSurfaceVariant` |
| 3 | Switch | 允许卸载 | `Switch` | `rootState != GRANTED` 时禁用 | 禁用说明「未获取 Root：系统不允许应用阻止卸载」；灰色文字 0.38 |
| 4 | Navigation | 独立密码 | 状态文本（「未设置」/「已设置」`bodyMedium` `onSurfaceVariant`）+ 24dp chevron | 无（未全局启用生物识别也可设置） | 点击先关闭面板再进入全屏独立密码页（避免面板盖住新页面） |
| 5 | Navigation | 关闭软件后上锁时间 | 当前值「立即上锁 / N 分钟后」`bodyMedium` `primary` + chevron | 无 | 点击打开滚轮对话框（§5.5）；选中后立即保存并回填 |
| — | 底部 | — | — | — | 无「保存」按钮：开关即时生效；导航项即时进入子页 |

行样式细节：
- 标题 `bodyLarge`（16sp），左侧对齐；Switch 与标题之间 `weight(1f)` 保证 Switch 靠右。
- 行最小高 48dp；禁用行 `Modifier.alpha(0.38f)` 仅作用于文字/图标（Switch 由组件自带禁用色），`Switch(enabled = false)`。
- 行内点击：Switch 行只有 Switch 可切换（兄弟结构，复用 §3.3.2 原则）；导航行整行可点，`onClickLabel` = 「打开独立密码设置」等。
- 分割线：行间 1dp `outlineVariant`，左右 0dp（在 24dp 内容边距内），或用 8dp 垂直间距代替；同一面板**只用一种**（推荐无分割线 + 0 间距，48dp 行高形成节奏）。
- 面板标题栏的「完成」与下滑/遮罩等同。

### 5.4 通知拦截权限缺失的表现

- 若「拦截通知」打开但通知使用权未授予：Switch 保持开启，行下方出现一次性提示条（不在 1/4 面板内展开，避免高度溢出）→ 改为：主列表页顶部 `ProtectionBanner` 增加「通知使用权未开启」项，或在面板打开时 Snackbar（Snackbar 会被面板遮住）。
- **推荐**：设置页「权限与状态 → 通知使用权」展示 `StatusPill`；引导页已有该步骤。面板内开启时不弹权限请求（系统设置页无法从面板直接跳转并返回面板），仅在 Switch 下方用 1 行 `labelSmall` 提示「将在后台拦截通知；首次使用需授予通知使用权」——固定文案，不增加行高（作为 supporting text，行变 64dp，可接受）。

### 5.5 「关闭软件后上锁时间」选择器：两种方案对比与推荐

选项：`立即上锁`、`1 分钟`…`10 分钟`，共 **11 项**，离散、带边界、需显示当前值。

#### 方案 A：滚轮 / Drum Picker（推荐）

| 维度 | 评价 |
| --- | --- |
| 组件来源 | M3 **没有**官方滚轮组件（M3 时间选择是 dial/input；滚轮属于平台习惯做法）。需用 `LazyColumn + rememberSnapFlingBehavior` 自绘（约 120 行） |
| 尺寸 | 滚轮 260dp 高（5 个可见项 × 52dp），宽 260dp；中心选中条高 44dp、圆角 20dp、`surfaceContainerHigh`；上下各 2 项做 8% 缩小 + 60% 透明度 |
| 触摸可达性 | 项高 52dp（≥48dp）；滚动+点击都可选择；单手拇指可在面板下半部滚动 |
| 无障碍 | 每一项实现为 `Modifier.selectable(role = Role.RadioButton)` → TalkBack 可逐项遍历并双击选择；滚轮容器加 `stateDescription = "当前：%s"`；另提供自定义动作「上一项/下一项」（可选）。**不需要**依赖滚动手势，因此对 TalkBack 友好 |
| M3 一致性 | M3 无此组件，但视觉可复用 M3 token（shape/typography/state layer）；属于「M3 风格的自定义控件」，可接受 |
| 实现成本 | 中；注意与 `AlertDialog`/`ModalBottomSheet` 的嵌套滚动冲突 |
| 误触风险 | 低（吸附 + 点击） |
| 适合场景 | 离散、数量中等（5–20）、需要同时看到相邻选项 |

#### 方案 B：滑杆 + 刻度（Slider + steps）

| 维度 | 评价 |
| --- | --- |
| 组件来源 | `Slider(value, onValueChange, valueRange = 0f..10f, steps = 10)` 稳定 API，纯 M3 |
| 尺寸 | 高 48dp 触摸区；宽度撑满 24dp 内边距 |
| 触摸可达性 | 单指水平拖动，拇指可达；但 11 个档位在 300dp 宽度内每档约 27dp，**精确选择需要细调**；「立即上锁」与「1 分钟」相邻，误选风险高 |
| 无障碍 | TalkBack 原生支持（可调节控件，上下滑动增减）；`stateDescription` 可读当前值；优秀 |
| M3 一致性 | 高（官方组件） |
| 实现成本 | 低（约 20 行） |
| 误触风险 | 「立即」vs「1 分钟」边界误选 |
| 适合场景 | 连续数值、范围大、允许误差 |

#### 推荐

**选 A 滚轮**。理由：11 个离散选项且「立即上锁」是特殊语义（不是 0 分钟），滚轮能同时展示相邻选项、吸附降低误选、单手可用、逐项可点选使 TalkBack 可用；滑杆的档位过密导致「立即 vs 1 分钟」误选风险。若后续需要极致 M3 一致性且选项缩减为 4 个以内，可换 `SingleChoiceSegmentedButtonRow`（稳定 API，高 40dp，每项 48dp 触摸目标）。

**实现骨架（滚轮对话框）**

```kotlin
// 以 AlertDialog 承载，避免在 1/4 面板内再套滚动导致嵌套滚动冲突
@Composable
fun AutoLockDelayDialog(
    initialMinutes: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val options = remember { listOf(0) + (1..10).toList() }
    var selected by rememberSaveable { mutableIntStateOf(initialMinutes) }
    val itemHeight = 52.dp
    val wheelHeight = itemHeight * 5                       // 260dp
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = options.indexOf(initialMinutes)
    )
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    // 吸附：注意 rememberSnapFlingBehavior 属于 foundation.gestures.snapping（1.10.4 可用）
    val fling = rememberSnapFlingBehavior(lazyListState = listState)

    // 选中判定：contentPadding 使「firstVisibleItemIndex」恰好位于视口中心；
    // 滚动停止后把该索引对应的项设为选中（rememberSnapFlingBehavior 默认按中心吸附）。
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.firstVisibleItemIndex }
            .filter { (scrolling, _) -> !scrolling }
            .map { (_, index) -> index.coerceIn(options.indices) }
            .distinctUntilChanged()
            .collect { index ->
                if (selected != options[index]) {
                    selected = options[index]
                    haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                }
            }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("关闭软件后上锁时间") },
        text = {
            Box(Modifier.height(wheelHeight).fillMaxWidth(), contentAlignment = Alignment.Center) {
                // 中央高亮条
                Box(
                    Modifier
                        .fillMaxWidth(0.92f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                )
                LazyColumn(
                    state = listState,
                    flingBehavior = fling,
                    contentPadding = PaddingValues(vertical = (wheelHeight - itemHeight) / 2),
                    modifier = Modifier.fillMaxSize().semantics { stateDescription = "当前：${autoLockLabel(selected)}" },
                ) {
                    itemsIndexed(options, key = { _, m -> m }) { index, minutes ->
                        val isSelected = minutes == selected
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(itemHeight)
                                .selectable(selected = isSelected, role = Role.RadioButton, onClick = {
                                    selected = minutes
                                    scope.launch { listState.animateScrollToItem(index) }
                                }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                autoLockLabel(minutes),
                                style = if (isSelected) MaterialTheme.typography.titleMedium
                                        else MaterialTheme.typography.bodyLarge,
                                color = if (isSelected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(selected) }) { Text("确定") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

fun autoLockLabel(minutes: Int): String =
    if (minutes == 0) "立即上锁" else "$minutes 分钟后上锁"
```

要点：
- `contentPadding` 上下 = (wheelHeight − itemHeight)/2 = 104dp，保证首项/末项可滚到中心。
- `rememberSnapFlingBehavior` 让松手后吸附；每变化一格 `HapticFeedbackType.SegmentTick`（可静音降级）。
- 无障碍：每项 `selectable(role = RadioButton)`；**不能**只靠「滚动」选择（TalkBack 无法滚动），必须支持点击选中。
- 对话框宽度由 M3 `AlertDialog` 约束（280–560dp）；滚轮内容 260dp 高、宽度撑满 `text` 槽位。
- 保存后回填面板行右侧值；失败回滚 + 面板内联错误提示（`labelSmall`，`error` 色）。

### 5.6 面板打开/关闭时序

| 步骤 | 行为 |
| --- | --- |
| 打开 | 行点击 → `showSheet = true`；`ModalBottomSheet` 自动 `LaunchedEffect` 调 `sheetState.show()`；遮罩淡入；行不改变选中态 |
| 关闭（完成/下滑/返回/遮罩） | M3 组件负责隐藏动画 → `onDismissRequest` 置空 `showSheet`；**返回键先关面板**，不退出页面 |
| 导航到子页（独立密码） | 先 `sheetState.hide()` → `invokeOnCompletion` → 关闭面板 + 导航；避免面板窗口盖住新页面 |
| 打开轮盘 | `AlertDialog` 在面板之上打开；关闭对话框回到面板，选择已保存 |
| 旋转 | `showSheet` 不持久化（旋转即关闭，避免重建后状态错位）；面板内开关值来自数据源，不受影响 |

### 5.7 面板验收点

- [ ] 面板高度在竖屏下约为屏高 25%（216–300dp），横屏不超过屏高 50%。
- [ ] 面板内只有 Switch 能改变对应开关；点击行文字/空白无动作（Switch 行）。
- [ ] 5 项内容可滚动到达；滚动时面板位置不变，下滑（内容处于顶部时）可关闭面板。
- [ ] 未 Root 时「允许卸载」灰显且附说明；无生物识别时对应项灰显且附说明。
- [ ] 独立密码行显示「已设置/未设置」；点击先关面板再进子页，返回后状态更新。
- [ ] 时间行点击弹出滚轮；「立即上锁」在顶部、1–10 分钟顺排；TalkBack 可逐项选择；选择后立即保存并回填。
- [ ] TalkBack 焦点顺序：拖拽把手 → 面板标题 → 各行 → 完成按钮；对话框打开时焦点困在对话框内。
- [ ] 200% 字体下按钮/文字不被裁切，面板内容可滚动到所有项。

---
## 6. 多选态（批量操作）

### 6.1 状态机

```mermaid
stateDiagram-v2
    [*] --> Normal
    Normal --> Selecting: 长按「已上锁」行（selected=该行，group=LOCKED）
    Normal --> Selecting: 长按「未上锁」行（selected=该行，group=UNLOCKED）
    Selecting --> Selecting: 点击行 切换选中 / 点击全选 / 反选
    Selecting --> Normal: 关闭按钮 / 返回键 / 全部取消 / 批量操作完成
```

- **分组锁定**：从哪个分组进入，就只允许选中该分组的行；另一分组行降级为 `alpha 0.38`、不可点击、不可长按（避免「上锁 + 取消上锁」语义混在同一操作栏）。
- **进入**：`AppLockRow.onLongClick` → 触觉 `LongPress` → `selection = SelectionState(group = app.group, selected = setOf(app.packageName), allCount = 该组总数)`。
- **退出**：关闭按钮、`BackHandler`、全部取消、批量操作完成（150ms 后清空 selection，操作栏滑出）。`BackHandler(enabled = selection != null)` 优先于页面返回。
- **旋转/进程内重建**：`selection` 用 `rememberSaveable`（`listSaver`/自定义 `Saver`）保存，旋转不丢；进程被杀后重置为普通态（可接受）。

### 6.2 上下文顶栏 `ContextualTopAppBar`

M3 1.4.0 **没有**现成的 Contextual/Selection TopAppBar 组件（Expressive 的 `FloatingToolbar` 不可用）。实现方式：**同一个 `TopAppBar` 槽位 + `AnimatedContent` 切换内容**，保持 64dp 高度与 inset 行为一致。

| 元素 | 规格 |
| --- | --- |
| 组件 | `TopAppBar`（small，64dp），`containerColor = surfaceContainer`（`animateColorAsState` 200ms 从 `surface` 过渡） |
| 导航图标 | `IconButton(Icons.Default.Close)` 24dp，contentDescription「退出多选」；48dp 触摸 |
| 标题 | 「已选择 3 项」，`titleLarge`（22sp）；**`liveRegion = Polite`**，选择数变化时自动播报 |
| actions | ① 全选/取消全选：`IconButton`（`Icons.Default.SelectAll` / `Icons.Default.Deselect`），contentDescription 动态为「全选」/「取消全选」；48dp；② 无更多 |
| 动画 | 标题 `AnimatedContent`（200ms fade + 8dp 水平位移）；背景色 200ms；顶栏高度不变，避免内容跳动 |
| 搜索栏 | 进入多选时 `AnimatedVisibility(shrinkVertically)` 收起（200ms）；防止多选与搜索状态叠加 |
| 保护横幅 | 进入多选时隐藏（减少干扰），退出后恢复 |
| 退出 | 关闭按钮 → 退出；若 `selected.isEmpty()` 自动退出 |

```kotlin
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainTopBarSlot(
    selection: SelectionState?,
    onExitSelection: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onSortClick: () -> Unit,
    onSettingsClick: () -> Unit,
) {
    val container by animateColorAsState(
        if (selection != null) MaterialTheme.colorScheme.surfaceContainer
        else MaterialTheme.colorScheme.surface,
        animationSpec = tween(200),
        label = "topBarContainer",
    )
    if (selection == null) {
        TopAppBar(
            title = { Text("应用锁") },
            actions = { SortAction(onSortClick); SettingsAction(onSettingsClick) },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = container),
        )
    } else {
        TopAppBar(
            navigationIcon = {
                IconButton(onClick = onExitSelection) {
                    Icon(Icons.Default.Close, contentDescription = "退出多选")
                }
            },
            title = {
                Text(
                    "已选择 ${selection.selected.size} 项",
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            },
            actions = {
                val allSelected = selection.selected.size == selection.allCount
                IconButton(onClick = onToggleSelectAll) {
                    Icon(
                        if (allSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                        contentDescription = if (allSelected) "取消全选" else "全选",
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = container),
        )
    }
}
```

### 6.3 多选行表现

- Switch 替换为 `Checkbox`（24dp 视觉，48dp 触摸，`onCheckedChange = null`），行整体 `toggleable(role = Checkbox)`（见 §3.3.2 代码）。
- 选中行背景 `secondaryContainer`（`animateColorAsState` 200ms），应用名/标签切到 `onSecondaryContainer`；未选中行保持原样。
- 行点击 = 切换选中；长按在多选态不再触发新动作（保持选中）。
- 关闭标题动画与行背景动画互相独立（M7/M9）。
- 非当前分组的行：`alpha(0.38f)`、`enabled = false`，不可点击；TalkBack 仍可聚焦并朗读「不可用」（避免隐藏造成列表长度跳变）。

### 6.4 批量操作栏 `SelectionActionBar`

| 属性 | 值 |
| --- | --- |
| 容器 | `Surface(color = surfaceContainer, tonalElevation = 3.dp)`，全宽，高 80dp + `navigationBarsPadding()`；顶部 1dp `outlineVariant` 可选（推荐无） |
| 内容 | `LazyRow`（横向可滚，防 5 个按钮超出），`contentPadding = PaddingValues(horizontal = 16.dp)`，`horizontalArrangement = spacedBy(8.dp)`，垂直居中 |
| 按钮 | `FilledTonalButton`，高 40dp，`labelLarge`；可选 leading icon 18dp；每个按钮 48dp 触摸高度由 button 自身最小尺寸保证（40dp 按钮 + 8dp 上下留白 → 实际触摸区仍为 40dp，注意：**需给按钮加 `Modifier.heightIn(min = 48.dp)`** 或用 `TextButton` 的 48dp 高度规范） |
| 已上锁组按钮 | 拦截通知 · 不使用生物识别 · 允许卸载（无 Root 时隐藏） · 上锁时间 · 取消上锁（`FilledTonalButton` 用 `error` 前景色，或用 `TextButton(colors = ButtonDefaults.textButtonColors(contentColor = error))`） |
| 未上锁组按钮 | 上锁（`FilledTonalButton`，`primary` 强调） |
| 动画 | 进入：200ms emphasized-decelerate，24dp 上滑 + fade；退出：150ms accelerate（M8） |
| 无障碍 | 按钮按操作朗读；操作完成后 Snackbar 播报结果；`取消上锁` 的 TalkBack 标签为「取消上锁，危险操作」 |

**批量操作规则**

| 操作 | 语义 | 确认 | 反馈 |
| --- | --- | --- | --- |
| 拦截通知 / 不使用生物识别 / 允许卸载 | 若所选应用中**该功能并非全部开启** → 全部**开启**；若**全部已开启** → 全部**关闭**（可预期、一次点击生效） | 否 | Snackbar「已为 3 个应用开启拦截通知」+「撤销」 |
| 上锁时间 | 打开滚轮选择统一时长，应用到所选全部应用（替换原值） | 否（弹窗内确认） | Snackbar「已将 3 个应用的上锁时间设为 5 分钟后」+「撤销」 |
| 取消上锁（仅已上锁组） | 全部置为未上锁；**保留**各应用功能设置 | **是**：`AlertDialog` | Snackbar「已取消 3 个应用的上锁」+「撤销」 |
| 上锁（仅未上锁组） | 全部置为已上锁（使用全局默认时长与默认功能：全部关闭、立即上锁） | 否 | Snackbar「已上锁 3 个应用」+「撤销」 |
| 全选 / 取消全选 | 当前分组全选/全不选 | 否 | — |

**取消上锁确认对话框**

- 标题：「取消 3 个应用的上锁？」
- 正文：「这些应用将不再需要解锁。已设置的拦截通知、独立密码等功能会保留。」
- 确认按钮：「取消上锁」（`error` 色 `TextButton`）；取消按钮：「保持上锁」。
- 对话框关闭后保持多选态；确认后执行并退出多选。

**撤销（Undo）**

- 批量操作前保存受影响应用的旧状态 `Map<String, AppEntry>`；Snackbar 点击「撤销」恢复并再次刷新列表。
- 撤销是「一次性」的；Snackbar 消失或新 Snackbar 出现后失效。
- 撤销后如果行已迁移分组，用 `animateItem()` 动画迁回（M5）。

### 6.5 与每应用面板（BottomSheet）的关系

- **多选态下禁止打开每应用面板**：行点击只改变选中，不触发 `onOpenDetail`。
- 多选态下不提供「更多」溢出菜单，不打开任何普通 `DropdownMenu`（避免与顶栏交互冲突）。
- 批量功能设置使用操作栏一键规则，不打开三态开关面板（M3 没有 indeterminate Checkbox；三态 UI 需要自绘且易误解，见 §12-13）。
- 若未来引入 Expressive `FloatingToolbar`（material3 1.5.0），可把操作栏替换为浮动工具栏；本 BOM 用底部操作栏以保证单手可达。

### 6.6 多选态验收点

- [ ] 长按任一行的命中区域（非 Switch）进入多选，且该行被选中；长按 Switch 不进入多选。
- [ ] 多选态下点击行只切换选中，不打开面板；点击 Switch 位置也不会切换上锁状态（已被 Checkbox 替换）。
- [ ] 顶栏计数实时更新且 TalkBack 播报；全选/取消全选正确；退出按钮/返回键退出多选。
- [ ] 取消全部选中后自动退出多选（或显示 0 项并允许操作按钮禁用——本规格采用自动退出）。
- [ ] 批量功能遵循「非全开→全开；全开→全关」规则，结果通过 Snackbar 可撤销。
- [ ] 取消上锁有确认对话框；确认后行迁入未上锁组并保留功能设置。
- [ ] 操作栏 5 个按钮在 360dp 宽下可横向滚动到达，无按钮被裁切。
- [ ] 横屏/大屏下操作栏按钮不拉伸变形（仍为内容宽度），整体居中或左对齐内容区。
- [ ] 多选态旋转后选择与分组保持；进程死亡后回到普通态。

---
## 7. 解锁页（`UnlockActivity`，全屏）

### 7.1 结构（竖屏）

```
┌──────────────────────────────────────────────┐
│  (status bar inset，页面背景 surface)          │
│                 Spacer 48dp                   │
│              ┌────────────┐                   │
│              │ 72×72 icon │ 圆角 20dp         │
│              └────────────┘                   │
│                 24dp                          │
│        「微信」已上锁   ← headlineSmall 24sp    │
│                 8dp                           │
│     请输入 4 位密码   ← bodyMedium onSurfaceVariant │
│                 32dp                          │
│            ● ● ○ ○    ← PinDots（4/6）          │
│                 16dp                          │
│     密码错误，还可尝试 4 次（bodyMedium error）    │
│                 24dp                          │
│   ┌─────┐ ┌─────┐ ┌─────┐                     │
│   │  1  │ │  2  │ │  3  │  72dp 圆形按键         │
│   └─────┘ └─────┘ └─────┘                     │
│   ┌─────┐ ┌─────┐ ┌─────┐                     │
│   │  4  │ │  5  │ │  6  │                     │
│   └─────┘ └─────┘ └─────┘                     │
│   ┌─────┐ ┌─────┐ ┌─────┐                     │
│   │  7  │ │  8  │ │  9  │                     │
│   └─────┘ └─────┘ └─────┘                     │
│   ┌─────┐ ┌─────┐ ┌─────┐                     │
│   │ 👆  │ │  0  │ │ ⌫   │  ← 指纹(可选)/0/删除   │
│   └─────┘ └─────┘ └─────┘                     │
│          Spacer 24dp + 导航栏 inset             │
└──────────────────────────────────────────────┘
```

| 属性 | 值 |
| --- | --- |
| 根容器 | `Surface(color = surface)`，`fillMaxSize`；`windowInsetsPadding(WindowInsets.safeDrawing)` |
| 内容宽度 | 最大 400dp，水平居中；左右最小 24dp |
| 图标 | 72dp，圆角 20dp；`contentDescription = null`（提示语已含应用名） |
| 提示语 | 「「%1$s」已上锁」，`headlineSmall`（24/32），`onSurface`；应用名可用 `fontWeight = FontWeight.Medium` 强调（同一串 `buildAnnotatedString`，避免两段朗读断开） |
| 副提示 | 「请输入 4 位密码」/「请绘制解锁图案」/「正在验证…」，`bodyMedium`，`onSurfaceVariant` |
| 圆点/手势区 | 见 §7.4 / §7.5 |
| 错误行 | 高度固定 20dp（避免错误出现时整体跳动），`bodyMedium`，`error`；无错误时占位不可见 |
| 键盘 | 最大宽 320dp（3×72 + 2×12 + 两侧留白），按键 72dp 圆形；水平/垂直间距 12dp |
| 底部 | `Spacer(24dp)` + 导航栏 inset；`FLAG_KEEP_SCREEN_ON`（验证期间保持屏幕） |
| 转场 | 进入：无动画（系统 Activity 转场 150ms fade）；成功关闭：250ms fade out（§7.7） |

### 7.2 状态机

```mermaid
stateDiagram-v2
    [*] --> 验证中: 页面显示（延迟 300ms 自动唤起生物识别，若可用）
    验证中 --> 生物识别中
    生物识别中 --> 成功: 认证成功
    生物识别中 --> 密码输入: 取消/失败/锁死/不可用（回退）
    密码输入 --> 成功: PIN 4/6 位或手势 ≥4 点且正确
    密码输入 --> 错误: 密码错误
    错误 --> 密码输入: 抖动 400ms 后清空，可重试
    错误 --> 冷却: 连续失败达到阈值
    冷却 --> 密码输入: 倒计时结束
    成功 --> [*]: 放行 + 250ms fade + finish
    密码输入 --> 回桌面: 返回键
    密码输入 --> 回桌面: Home（Activity 随 noHistory 销毁）
```

### 7.3 生物识别优先流程

| 规则 | 细节 |
| --- | --- |
| 触发 | 页面显示后 **300ms** 自动调用一次 `BiometricPrompt.authenticate`（等布局稳定，避免弹窗先于页面出现）；全局开关关闭、设备无硬件/未录入、或上次识别刚失败（本次会话已自动尝试过）时不自动触发 |
| 提示文案 | `setTitle("解锁「微信」")`；`setSubtitle("使用指纹或人脸解锁")`；`setNegativeButtonText("使用密码")`；`setAllowedAuthenticators(BIOMETRIC_STRONG or BIOMETRIC_WEAK)`（**不**含 DEVICE_CREDENTIAL，应用的密码由 PIN/手势承担） |
| 成功 | `onAuthenticationSucceeded` → 直接进入成功动画（不再要求 PIN） |
| 取消/失败 | `ERROR_NEGATIVE_BUTTON / ERROR_USER_CANCELED / ERROR_CANCELED` → 静默回到 PIN 输入，焦点在密码区；**不**重复自动弹窗，展示「重试指纹」小按钮（可选，放在键盘第 4 行左格） |
| 锁死 | `ERROR_LOCKOUT / ERROR_LOCKOUT_PERMANENT` → 本次会话内禁用生物识别（按钮置灰），仅 PIN/手势；系统级提示由 `BiometricPrompt` 自带 |
| 硬件不可用 | `ERROR_HW_NOT_PRESENT / ERROR_HW_UNAVAILABLE / ERROR_NO_SPACE` → 显示「生物识别不可用」Snackbar/Inline 文案，隐藏生物识别按钮 |
| 与全局开关 | 设置中关闭生物识别后，解锁页不显示生物识别按钮、不自动弹窗 |
| 每应用「不使用生物识别」 | 该应用解锁页跳过生物识别（不自动弹窗、不显示按钮），直接 PIN/手势 |
| 隐私 | 生物识别提示框由系统绘制，不在应用内显示任何生物特征信息；解锁页 `FLAG_SECURE` |
| 实现 | 推荐 `androidx.biometric:biometric:1.4.0-rc01`（Google Maven 最新；BOM 不管理，需显式写版本）；若不想引入 alpha/rc 依赖，用平台 `android.hardware.biometrics.BiometricPrompt`（minSdk 31 满足），但需自行处理 API 28–29 差异（本项目最低 31，无差异） |

### 7.4 PIN 数字键盘与圆点

**PIN 圆点 `PinDots`**

| 属性 | 值 |
| --- | --- |
| 数量 | 4 或 6（由全局密码类型决定） |
| 尺寸 | 单个 12dp；间距 16dp；整行垂直居中 |
| 未输入 | 透明填充 + 1.5dp `outline` 边框 |
| 已输入 | `primary` 实心 |
| 错误 | `error` 实心 + 整行抖动（M11） |
| 动画 | 每次输入：新点亮圆点 scale 0.7→1（150ms emphasized）；错误时颜色 150ms 过渡 |
| 语义 | 容器 `contentDescription = "已输入 %1$d 位，共 %2$d 位密码"`，`liveRegion = Polite`；**不要**朗读具体数字（安全） |

**数字键盘 `PinKeypad`**

| 属性 | 值 |
| --- | --- |
| 布局 | 4 行 × 3 列；每键 `weight(1f).aspectRatio(1f)` 的圆形（最大 72dp）；整体 `widthIn(max = 320.dp)` 居中 |
| 数字键 | `Surface`/`Box` + `.clip(CircleShape).clickable(role = Role.Button, indication = ripple())`；背景 `surfaceContainerHigh`；文字 `headlineMedium`（28sp），`onSurface`；按下时状态层 + `HapticFeedbackType.VirtualKey` |
| 特殊键 | 第 4 行：左 = 生物识别 `IconButton`（`Icons.Default.Fingerprint`，contentDescription「使用指纹解锁」；不可用时隐藏该格但保持格子占位）；中 = `0`；右 = 删除（`Icons.AutoMirrored.Filled.Backspace`，contentDescription「删除」）；长按删除 500ms 清空全部（`combinedClickable(onLongClick = clearAll)`，触觉 LongPress） |
| 防误触 | ① 到达密码长度后立即提交并临时禁用键盘（`enabled = false` + alpha 0.38），直到结果返回，避免重复提交；② 同一帧内多次点击去抖（`lastSubmitAt` 间隔 <300ms 忽略）；③ 点击热区为整个圆形（72dp），相邻键间距 12dp 降低误触；④ 不使用系统软键盘（自定义键盘），不会弹出 IME |
| 硬件键盘 | 根容器 `onPreviewKeyEvent`：数字键输入、Backspace 删除、Enter 提交、Esc 返回桌面；数字键映射不受布局影响 |
| 语义 | 数字键朗读「1，按钮」；删除键「删除」；生物识别键「使用指纹解锁」；键盘容器加 `Modifier.semantics { traversalGroup }` 保证从提示 → 圆点 → 键盘顺序 |
| 大字号 | 键内文字用 `headlineMedium`；当 `fontScale ≥ 1.5` 时键尺寸由 `BoxWithConstraints` 计算 `min(72.dp, maxWidth/3 - 12.dp)`，允许圆形变小但保持 ≥56dp；极端情况页面可滚动 |
| 错误后的清空 | 收到错误 → 抖动开始后 480ms 清空已输入（错误态可见期间保留已输入视觉？推荐立刻清空并抖动，避免用户误以为未清空） |

### 7.5 手势点阵 `GesturePattern`（3×3）

| 属性 | 值 |
| --- | --- |
| 区域 | 正方形，边长 = `min(屏宽 - 48dp, 288dp)`，水平居中；Cell = 边长/3（最大 96dp） |
| 节点 | 中心点 = 每个 cell 中心；空闲节点直径 12dp（`surfaceContainerHighest` 填充 + 1dp `outline` 环可选）；可用节点之间不做连线 |
| 命中半径 | `cell * 0.32`（约 31dp @96dp cell），仅对**最近的未使用节点**生效；避免相邻节点竞争（取距离最小者） |
| 已激活节点 | 中心 12dp `primary` 实心 + 外环 20dp（`primary` 24% 透明度）；绘制顺序：连线在下、节点在上 |
| 路径线 | 4dp，`primary`，`StrokeCap.Round`，连接到当前手指位置 |
| 规则 | ① 不允许重复经过同一节点；② 手指经过两个已有点之间的未使用点时**自动纳入**（与 Android 系统图案锁一致）；③ 最少 4 个点，最多 9 个；④ 抬手即提交，校验期间禁止再次绘制（`enabled=false`）；⑤ 绘制中若手指移出点阵区域，线跟随并保留路径直至抬手 |
| 错误态 | 路径与节点变 `error`（150ms 过渡），整块抖动（M11），400ms 后清空；错误文案「图案错误，还可尝试 4 次」 |
| 成功 | 路径保持 `primary`，150ms 后进入成功动画 |
| 语义替代 | 见 §7.9：TalkBack 下若未提供 PIN 备用密码，必须给出「使用生物识别」；本规格**要求**手势用户设置 PIN 备用密码（§12-9） |
| 动效 | 节点激活 scale 0.8→1（100ms）；错误抖动同 M11；连线不做路径生长动画（绘制实时跟随手指） |

```kotlin
@Composable
fun GesturePattern(
    enabled: Boolean,
    isError: Boolean,
    onCompleted: (List<Int>) -> Unit,
    modifier: Modifier = Modifier,
) {
    var path by remember { mutableStateOf<List<Int>>(emptyList()) }
    var finger by remember { mutableStateOf<Offset?>(null) }
    val nodeColor = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val idleColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val ringColor = nodeColor.copy(alpha = 0.24f)

    // 命中测试：返回离 pos 最近且未使用的节点下标（阈值 = cell*0.32）
    fun hit(pos: Offset, size: Size, used: List<Int>): Int? {
        val cell = size.minDimension / 3f
        val nodes = (0..8).map { i ->
            Offset((i % 3 + 0.5f) * cell, (i / 3 + 0.5f) * cell)
        }
        val nearest = nodes.indices
            .filter { it !in used }
            .minByOrNull { (nodes[it] - pos).getDistance() } ?: return null
        return if ((nodes[nearest] - pos).getDistance() <= cell * 0.32f) nearest else null
    }

    val haptics = LocalHapticFeedback.current

    Canvas(
        modifier
            .aspectRatio(1f)
            .semantics {
                contentDescription = "手势解锁区域，已连接 ${path.size} 个点"
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    finger = down.position
                    path = hit(down.position, size.toSize(), emptyList())?.let { listOf(it) } ?: emptyList()
                    do {
                        val event = awaitPointerEvent()
                        val pos = event.changes.first().position
                        finger = pos
                        hit(pos, size.toSize(), path)?.let { idx ->
                            // 自动补上「经过的中间点」：若上一点到 idx 的线段接近某未使用节点，先加入该节点
                            // （实现见下方 addIntermediate 说明，MVP 可省略此增强，直接追加 idx）
                            path = path + idx
                            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        }
                    } while (event.changes.any { it.pressed })
                    finger = null
                    if (path.size >= 4) onCompleted(path) else path = emptyList()
                }
            }
    ) {
        val cell = size.minDimension / 3f
        fun center(i: Int) = Offset((i % 3 + 0.5f) * cell, (i / 3 + 0.5f) * cell)
        // 1) 已连接线段
        for (i in 1 until path.size) {
            drawLine(nodeColor, center(path[i - 1]), center(path[i]), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
        }
        // 2) 跟随手指
        finger?.let { if (path.isNotEmpty()) drawLine(nodeColor, center(path.last()), it, 4.dp.toPx(), StrokeCap.Round) }
        // 3) 节点
        for (i in 0..8) {
            val active = i in path
            drawCircle(if (active) nodeColor.copy(alpha = 0.24f) else Color.Transparent, radius = cell * 0.16f, center = center(i))
            drawCircle(if (active) nodeColor else idleColor, radius = cell * 0.0625f /* 12dp@96 */, center = center(i))
        }
    }
}
```

> 实现提示：
> - `pointerInput` 里用 `size.toSize()` 拿到的尺寸与绘制一致（Canvas 尺寸 = `aspectRatio` 后的实际尺寸）。
> - 「中间点自动纳入」的几何判定：对每个未使用节点 n，计算 n 中心到线段 `[last, current]` 的距离，若 < `cell*0.18` 且 n 在段内（投影参数 0..1），则在 current 之前加入 n（可循环直到没有）。MVP 可先不做，验收时再补齐（列入实现待办）。
> - 手势路径状态**不要**放进 `rememberSaveable`（安全）；旋转直接重建。
> - 不要在 `Canvas` 上再包 `clickable`，否则会与手势检测争抢事件。

### 7.6 错误、抖动与冷却

| 项 | 规格 |
| --- | --- |
| 错误判定 | PIN/手势校验失败；生物识别失败不直接计入应用层错误次数（由系统锁死策略处理），但记录「本次会话已尝试生物识别」，避免无限自动弹窗 |
| 错误反馈顺序 | ① 输入区颜色切 error（150ms）② 抖动 400ms（X 位移 keyframes：0 → −12 → 12 → −8 → 8 → 0 dp）③ `HapticFeedbackType.Reject` ④ 错误文案淡入 150ms ⑤ 480ms 后清空输入/路径 |
| 错误文案 | 「密码错误，还可尝试 4 次」（剩余次数 = 阈值 − 本次会话失败数，最少显示 1） |
| 冷却阈值 | 连续失败 **5 次** → 冷却 **30s**；冷却结束再失败 5 次 → 冷却 **5 分钟**（指数升级可配置，MVP 用 30s/5min 两档） |
| 冷却 UI | 键盘/点阵 `enabled = false`、alpha 0.38；错误行替换为倒计时「请在 00:29 后重试」（`titleMedium`，`error`），下方说明「多次输入错误，请稍后重试」（`bodySmall`）；圆点/路径清空 |
| 倒计时实现 | `LaunchedEffect(cooldownRemaining) { while (remaining > 0) { delay(1000); remaining-- } }`；结束自动恢复输入并聚焦 |
| 冷却中生物识别 | **允许**（指纹/人脸由系统安全模块限流；产品确认见 §12-10）；若允许，冷却只禁用 PIN/手势 |
| 其它设备状态 | 屏幕旋转、应用切后台再回来：冷却剩余时间保留（存于 ViewModel/内存，进程重启清零） |

### 7.7 成功动画与放行

| 阶段 | 时间 | 视觉 | 触觉 |
| --- | --- | --- | --- |
| 0 | 0ms | 输入完成/生物识别成功 → 键盘淡出（150ms），圆点全亮 | `HapticFeedbackType.Confirm` |
| 1 | 0–400ms | 应用图标 spring 缩放 1→1.08→1（`spring(dampingRatio=0.6f, stiffness=300f)`）；图标底出现 `primaryContainer` 圆角底（scale 0→1） | — |
| 2 | 150–400ms | 成功勾选 path 绘制（`CircularProgressIndicator`? 否——用 `Icons.Default.Check` 淡入 + scale 0.6→1，250ms）；提示语替换为「已解锁」 | — |
| 3 | 400–650ms | 整页 fade out 250ms（`AlphaAnimation`/`AnimatedVisibility`）→ finish | — |
| 中断 | 任意阶段 | 不可返回/不可取消；`FLAG_SECURE` 下截图不可见 | — |

- 成功后由服务层写入「本应用已解锁」放行标记（例如 3 秒内允许该应用前台，或按产品策略直到屏幕关闭）；具体时长见 §12-11。
- 不使用「爆炸粒子」类动画：解锁页是安全场景，动效应克制（M3 的 expressive 动效适用于奖励/娱乐场景）。

### 7.8 返回 / Home / 多窗口 / 生命周期

| 行为 | 规格 |
| --- | --- |
| 返回键 | 回系统桌面：`startActivity(Intent(ACTION_MAIN).addCategory(CATEGORY_HOME).addFlags(FLAG_ACTIVITY_NEW_TASK))` + `finishAndRemoveTask()`；**不允许**回到被保护应用（返回即意味着「放弃解锁」） |
| 预测性返回 | 解锁页不启用预测性返回动画（安全页面，直接返回桌面） |
| Home 键 | Activity `noHistory=true` → 立即销毁；再次进入受保护应用时重新验证 |
| 最近任务 | `excludeFromRecents=true`，不显示解锁页缩略图；API 33+ `setRecentsScreenshotEnabled(false)` |
| 多窗口/分屏 | 解锁页以全屏覆盖自身 task；若 `isInMultiWindowMode == true` 仍显示（复用到全窗口）；产品需确认分屏下是否允许使用受保护应用（§12-19） |
| 息屏/解锁屏幕 | 页面存活时息屏 → 回前台重新校验（`onStop` 设置重验标记） |
| 音量/电源键 | 无特殊处理 |
| 无障碍服务断开 | 解锁页不依赖无障碍；若服务断开，主列表横幅提示（§8） |
| 进程死亡 | 解锁页重建后重新提示；输入清空 |

### 7.9 无障碍（关键）

1. **手势不可达问题**：TalkBack 用户无法绘制九宫格。必须提供替代：
   - 若用户开启了生物识别：自动弹生物识别 + 键盘下「使用指纹解锁」按钮。
   - 若全局密码为手势且无生物识别：解锁页显示「使用数字密码」按钮，要求**手势模式必须同时设置一个 PIN 备用密码**（或引导阶段强制开启生物识别，§12-9）。备用 PIN 的校验入口与 PIN 模式一致。
   - `AccessibilityManager.isTouchExplorationEnabled` 为 true 时，**默认展示 PIN 键盘而不是手势点阵**（即使全局密码是手势），并在提示行说明「已切换到数字密码，因为您正在使用无障碍服务」。
2. 语义顺序：应用名提示（`heading`）→ 操作说明 → 输入状态 → 键盘/点阵 → 辅助按钮。
3. 错误使用 `liveRegion = Assertive` + 触觉双振；成功 `Polite`。
4. 生物识别按钮 contentDescription「使用指纹解锁」；无硬件时显示文字「生物识别不可用」。
5. 对比度：`primary` 圆点对 `surface` ≥3:1（动态取色保证）；错误文字对 `surface` ≥4.5:1（`error` 角色保证）。
6. 大字号：见 §7.4；200% 字体下提示语允许换行、键盘可缩小，不裁切。
7. 不使用仅靠颜色传达状态：错误同时有震动 + 文案 + 颜色。

### 7.10 横屏 / 大屏

- 断点：`maxWidth ≥ 600dp && maxHeight < 600dp` 时切换为 **左右分栏**：左侧（icon + 提示 + 圆点/手势区，`weight(1f)`），右侧（键盘/点阵固定 320dp，垂直居中）。
- 横屏下键盘按键可缩小到 64dp 圆形，保证 4 行 + 间距 ≤ 可用高度 − 48dp。
- 平板/大屏：内容整体仍最大宽 400dp 居中（避免元素被拉伸），左右留白用 `surface` 背景。
- 手势点阵尺寸取 `min(可用宽, 可用高 − 120dp, 288dp)`，保证完整可见。

### 7.11 解锁页验收点

- [ ] 页面启动 300ms 后自动唤起生物识别（条件满足时）；取消/失败自动回退 PIN，不循环弹窗。
- [ ] PIN 4/6 位自动提交；错误抖动 400ms + 红色 + 触觉 + 文案，480ms 后清空。
- [ ] 手势不可重复经过同一点；抬手后最少 4 点才提交；错误路径变红并抖动。
- [ ] 连续 5 次失败进入 30s 冷却，倒计时准确；冷却期间键盘不可用；结束后自动恢复。
- [ ] 成功动画 ≤650ms，结束后 Activity 关闭，被保护应用可正常使用。
- [ ] 返回键/Home 均回桌面，不会回到被保护应用内容；最近任务不显示解锁页。
- [ ] 截屏/录屏被 `FLAG_SECURE` 阻止；解锁页不出现在最近任务缩略图。
- [ ] 深色模式下所有文字/图标对比度符合 §2.1；无纯黑底。
- [ ] 横屏（600×400dp）左右分栏不重叠、不裁切；200% 字体仍可操作。
- [ ] TalkBack：提示 → 输入状态 → 键盘顺序正确；手势模式自动切 PIN；错误/成功有播报。
- [ ] 生物识别硬件不可用/未录入时，页面不显示无效入口且提示清楚。

---
## 8. 首次使用引导（`onboarding`）

### 8.1 步骤清单

| 步骤 | 标题 | 是否可跳过 | 完成后行为 | 跳过后状态 |
| --- | --- | --- | --- | --- |
| S0 | 欢迎使用应用锁 | —（只有「开始设置」/「跳过全部」） | 进入 S1 | 「跳过全部」= 主列表只读模式（见 §8.5） |
| S1 | 设置解锁密码 | **不可跳过**（可「稍后设置」→ 只读模式） | 进入 S2 | 主列表只读模式，Switch 禁用 + banner |
| S2 | 开启无障碍服务 | 可（「暂不开启」） | 自动检测授予 → 下一步 | banner 常驻「保护未开启」，记录 skipped |
| S3 | 授予悬浮窗权限 | 可 | 同上 | 同上（仅影响覆盖显示） |
| S4 | 允许读取通知 | 可 | 同上 | 通知拦截功能不可用，banner 提示 |
| S5 | 忽略电池优化 | 可 | 同上 | banner 提示「后台可能被系统停止」 |
| S6 | Root 授权（可选） | 可（「暂不 Root」） | 同上 | 「允许卸载」开关不可用（§5.3） |
| S7 | 完成 | — | 「开始使用」→ 主列表 | — |

> 总进度显示为功能步骤 `S1–S6` 的 6 步；S0/S7 不占总进度。Root 步骤若产品决定不做，则总步骤 5 步。

### 8.2 页面结构（Compose 树草案）

```
OnboardingScreen
└─ Scaffold(containerColor = surface)  // 无 TopAppBar，自绘顶部进度区
   ├─ Column(padding horizontal 24dp, fillMaxSize, windowInsetsPadding(safeDrawing))
   │  ├─ Row(height 56dp, vertical center)
   │  │  ├─ IconButton(ArrowBack, enabled = step > S1)  // 48dp
   │  │  ├─ LinearProgressIndicator(progress, weight(1f), height 4dp, 圆角 full)
   │  │  └─ Text("2/6", labelLarge, onSurfaceVariant, start padding 12dp)
   │  ├─ Spacer(24dp)
   │  ├─ StepIcon(96dp, primaryContainer 底/primary 图标, 圆角 28dp 或 CircleShape)
   │  ├─ Spacer(24dp)
   │  ├─ Text(title, headlineSmall, onSurface)
   │  ├─ Spacer(12dp)
   │  ├─ Text(description, bodyLarge, onSurfaceVariant, lineHeight 24sp)
   │  ├─ Spacer(24dp)
   │  ├─ StepContent(step)   // 见 §8.3
   │  ├─ Spacer(weight 1f)
   │  └─ BottomActions(...)  // 见 §8.4，含导航栏 inset
   └─ (无 Snackbar；状态变化用内联提示)
```

| 属性 | 值 |
| --- | --- |
| 页面边距 | 24dp；内容最大宽 560dp 居中（平板） |
| 顶部进度 | `LinearProgressIndicator`：高 4dp、圆角 full、`primary` 轨道 `surfaceContainerHighest`；进度动画 300ms emphasized；高度 56dp 行内含返回按钮 |
| Step 图标 | 96dp 容器：`primaryContainer` 底 + `onPrimaryContainer` 图标 40dp；形状：S1 锁 / S2 无障碍 / S3 层叠窗口 / S4 通知 / S5 电池 / S6 盾牌（Root），全部使用自绘 vector 或 material-icons-core（注意 icons 依赖，§11.3） |
| 标题 | `headlineSmall`（24/32），`onSurface` |
| 正文 | `bodyLarge`（16/24），`onSurfaceVariant`；每段 ≤3 行；长文案拆成要点列表 |
| 要点列表 | 行：20dp 图标（`Icons.Default.CheckCircle`，`primary`）+ 8dp 间距 + `bodyMedium`（14/20）；行间距 8dp |
| 说明卡（权限步骤） | `surfaceContainerLow` 底、16dp 圆角、16dp 内边距；小标题 `titleSmall`「为什么需要」+ 正文 `bodyMedium` `onSurfaceVariant`；与要点列表间距 16dp |
| 状态区 | 当前权限状态：`StatusPill`（§3.7）+ 说明「已开启，可继续」/「未开启」；位置在底部按钮上方 16dp |
| 底部按钮 | 主按钮 `FilledButton` 全宽、高 48dp；次按钮 `TextButton`（「暂不开启」）放主按钮上方 8dp 或并排；底部 16dp + 导航栏 inset |
| 步骤切换动效 | `AnimatedContent`：前进 250ms emphasized-decelerate，24dp 左滑 + fade；后退反向；不对整页做缩放 |
| 无障碍 | 标题 `heading()`；进度指示 `contentDescription = "第 2 步，共 6 步"`；正文在 TalkBack 下按标题→正文→要点→状态→按钮顺序；页面切换后焦点移到标题 |

### 8.3 逐步骤内容与检测

#### S0 欢迎

- 图标：盾牌/锁 96dp；标题「欢迎使用应用锁」；正文「用密码保护您选择的应用。解锁后才能查看应用内容，通知也可以隐藏。」
- 要点：「只保护你选择的应用」「支持指纹/人脸、数字密码、手势」「数据仅保存在本机」。
- 按钮：「开始设置」（`FilledButton`）；次按钮「跳过，稍后设置」（`TextButton`，进入只读模式 §8.5）。
- 无进度条（或显示 0/6）。

#### S1 设置解锁密码

- 内容：`SingleChoiceSegmentedButtonRow`（稳定 API）选择类型：「4 位 PIN」「6 位 PIN」「手势」；下方内嵌输入区（复用 §7 的 `PinDots`/`PinKeypad`/`GesturePattern`）。
- 交互：输入完成 → 二次确认（同一组件，标题「再次输入以确认」，错误「两次输入不一致，请重试」）；确认成功 → 持久化（加盐哈希，具体算法属于安全层）→ `passwordSet = true` → 自动进入 S2。
- 按钮变化：未输入完成时主按钮禁用；二次确认阶段显示「重新设置」`TextButton`。
- 跳过：`TextButton("稍后设置，先浏览")` → 只读模式 §8.5；**不**允许「已上锁但无密码」的可用状态。
- 无障碍：键盘/手势区复用 §7 语义；类型切换 `SegmentedButton` 有选中语义。

#### S2 无障碍服务

- 文案：「应用锁需要无障碍服务来检测当前打开的应用，并在受保护应用出现时显示解锁页。」要点：检测前台应用、显示解锁页、不记录输入。
- 说明卡：「此权限用于保护，不会读取您的打字内容。可随时在系统设置中关闭。」
- 检测（伪代码）：

```kotlin
fun isAccessibilityServiceEnabled(context: Context, serviceClass: Class<*>): Boolean {
    val expected = ComponentName(context, serviceClass)
    val enabled = Settings.Secure.getString(
        context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    return enabled.split(':').any { ComponentName.unflattenFromString(it) == expected }
}
```

- 按钮：「去开启」→ `startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))`；返回时 `ON_RESUME` 重新检测，已开启 → `StatusPill(已开启)` + 主按钮变「下一步」并 1 秒后自动前进（可选，避免用户重复点）。
- 跳过：「暂不开启」→ 记录 skipped → 下一步；主列表 banner 常驻（§3.7）。
- 异常：跳转失败（部分 ROM 无此页面）→ 显示「请手动在 系统设置 → 无障碍 中开启」+ 复制路径 `TextButton`。

#### S3 悬浮窗权限

- 文案：「解锁页需要显示在受保护应用之上。部分系统版本要求单独授予悬浮窗权限。」
- 检测：`Settings.canDrawOverlays(context)`。
- 按钮：「去授权」→ `Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))`；返回重检。
- 说明卡：「若你的系统没有该设置项，可跳过；解锁页仍会以全屏 Activity 显示。」
- 跳过：「暂不授权」。

#### S4 通知使用权

- 文案：「开启后，可以选择在受保护应用收到通知时隐藏通知内容。」要点：拦截通知为可选功能、不读取通知正文用于其它用途、可随时关闭。
- 检测：`NotificationManager.isNotificationListenerAccessGranted(ComponentName(context, NotificationListener::class.java))`（API 27+，minSdk 31 满足）。
- 按钮：「去开启」→ `Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)`；返回重检。
- 跳过：允许；「拦截通知」功能保持可用但会提示需授权（§5.4）。

#### S5 忽略电池优化

- 文案：「防止系统在后台停止保护服务。关闭后应用锁仍可用，但部分机型可能失效。」
- 检测：`(context.getSystemService(PowerManager::class.java)).isIgnoringBatteryOptimizations(context.packageName)`。
- 按钮：「去设置」→ `Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))`；Manifest 需声明 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（注意 Google Play 政策限制；若上架受限，改用 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` 引导手动添加）。
- 跳过：「暂不设置」。

#### S6 Root 授权（可选）

- 文案（次级视觉，不用 error 色）：「Root 授权后可阻止应用被卸载，并在部分机型上获得更可靠的前台检测。未 Root 时其他功能完全可用。」
- 检测：后台 `Dispatchers.IO` 执行 `su -c id`，超时 2s；结果 `GRANTED / DENIED / UNKNOWN`；**绝不**在主线程执行，不阻塞页面。
- 按钮：「尝试获取 Root」（`OutlinedButton`）；进行中显示 `CircularProgressIndicator(16dp)` + 「正在请求授权…」；失败显示说明「未获取 Root，可稍后在设置中重试」。
- 跳过：「暂不 Root」为默认主路径（Root 是高级选项，避免引导用户 Root 的观感风险）。
- 安全：Root 相关 UI 不承诺「一定成功」，文案避免误导。

#### S7 完成

- 图标：`Check` 或盾牌；标题「设置完成」；正文「保护已就绪。你可以随时在设置中调整权限与密码。」
- 汇总列表（6 行）：每行左侧图标 + 名称，右侧 `StatusPill`；未完成的项行可点击 → 回到对应步骤。
- 按钮：「开始使用」`FilledButton`；若有关键权限缺失，主按钮旁显示 `TextButton("去补齐")` 跳到第一个缺失步骤。
- 完成 → 写 `onboarding_completed = true` → 主列表（普通模式）。

### 8.4 底部按钮与跳过策略（统一规则）

| 情形 | 主按钮 | 次按钮 | 说明 |
| --- | --- | --- | --- |
| 权限未授予 | 「去开启/去授权」`FilledButton` | 「暂不开启」`TextButton` | 主按钮始终是"去开启"，不是"下一步"，避免用户误以为已开启 |
| 权限已授予 | 「下一步」`FilledButton` | 无 | 检测到授予后自动切文案；1s 后自动前进可配置（默认不自动，避免打断阅读） |
| S1 密码 | 「下一步」（输入/确认完成后可用） | 「稍后设置，先浏览」 | 跳过进入只读模式，不允许可用保护 |
| S6 Root | 「尝试获取 Root」`OutlinedButton`（非主色） | 「暂不 Root」`TextButton` | 高级可选，主路径是跳过 |
| S7 完成 | 「开始使用」 | 「去补齐」条件显示 | |
| 全局 | 返回按钮：S1 返回 = 退出引导（确认对话框「尚未设置密码，退出将无法保护应用」）；S2+ 返回 = 上一步 | | 返回不丢已保存状态 |

- 「跳过全部」（仅 S0）：进入主列表**只读模式**（§8.5）。
- 所有跳过都记录到本地（用于 banner 与完成页汇总），不是永久状态：设置页可随时重新进入引导对应步骤。
- 跳过文案统一用「暂不开启 / 暂不授权 / 暂不设置」，不用「跳过」（降低负罪感，M3 文案风格：直接、简短）。

### 8.5 只读模式（未设置密码时的主列表）

- 触发：S0「跳过，稍后设置」、S1「稍后设置」，或用户清空密码数据后。
- 表现：主列表正常展示应用与分组；**所有 Switch 禁用**（alpha 0.38，`Switch(enabled = false)`），点击行不打开面板而是弹出 `AlertDialog`：「先设置解锁密码」→ 按钮「去设置」（跳转 S1）/「稍后」。
- 顶部 `ProtectionBanner`：标题「保护尚未开启」，正文「请先设置解锁密码」，按钮「去设置」。
- 只读模式不写入任何锁定状态，避免出现「已上锁但无法解锁」的死锁。

### 8.6 引导页验收点

- [ ] 6 个功能步骤进度正确（1/6…6/6），返回/前进不丢状态，页面切换动效 250ms。
- [ ] 每个权限步骤的「去开启」跳转正确；从系统设置返回后自动刷新状态（无需手动刷新）。
- [ ] 权限未授予时主按钮为「去开启」；已授予后变「下一步」；两者状态颜色/文案清晰。
- [ ] 跳过策略符合 §8.4：S1 不可跳过（只能进入只读模式）；S2–S6 可暂不开启；跳过项在完成页显示为「未开启」。
- [ ] 完成页汇总 6 项状态；点击未完成项可回到该步骤。
- [ ] 只读模式下所有 Switch 禁用且点击提示设置密码；设置密码后恢复。
- [ ] TalkBack：进度播报「第 N 步，共 6 步」；标题作为 heading；权限状态变化自动播报（`liveRegion = Polite`）。
- [ ] 横屏/大屏：内容最大宽 560dp 居中，按钮不超出屏幕。
- [ ] 200% 字体下说明卡与按钮不裁切，可滚动（页面允许 `verticalScroll` 兜底）。

---
## 9. 设置页（`settings`）与关于页（`about`）

### 9.1 结构

`Scaffold(topBar = TopAppBar(title = "设置", navigationIcon = 返回))` + `LazyColumn` 分组列表（每组：分组标题 `titleSmall` `primary`? 用 `primary` 作分组标题色是 M3 设置页常见做法，但动态取色下 `primary` 文字对 `surface` 对比度通常 ≥4.5:1，且 M3 允许；若担心，用 `onSurfaceVariant`。本规格用 `primary` 以强化分组层级，需在动态取色下验证对比度）。

| 分组 | 行 | 类型 | 右侧/行为 |
| --- | --- | --- | --- |
| 安全 | 解锁密码 | Navigation | 当前类型「4 位 PIN」→ 验证当前密码后进入修改流程 |
| 安全 | 生物识别 | Toggle | `Switch`；设备无硬件/未录入时禁用 + 辅助说明 |
| 安全 | 默认上锁时间 | Navigation | 「立即上锁」/「N 分钟后」→ 滚轮对话框（复用 §5.5） |
| 安全 | 独立密码 | Navigation（说明性） | 「已为 2 个应用设置」→ 跳转主列表并筛选？MVP：只显示说明文字，不可点（或点击进入应用列表让用户逐个设置）。建议显示原文：「在应用详情面板中为单个应用设置」 |
| 权限与状态 | 无障碍服务 | Status | `StatusPill(已开启/未开启)` + chevron → 系统设置；未开启时 pill 为 `errorContainer` |
| 权限与状态 | 悬浮窗权限 | Status | 同上 |
| 权限与状态 | 通知使用权 | Status | 同上 |
| 权限与状态 | 电池优化 | Status | 同上（已忽略 = 已优化？文案：「已允许后台运行 / 未设置」） |
| 权限与状态 | Root 状态 | Status + Action | `StatusPill(已授权/未授权/未知)`；未授权行可点「申请」→ 重试 Root 流程（§8.3 S6） |
| 外观与行为 | 动态取色 | Toggle | `Switch`，默认开；副说明「跟随壁纸配色（Android 12+）」；关闭后使用基线配色 |
| 外观与行为 | 深色模式 | Navigation | 当前值「跟随系统」→ 对话框内 `SingleChoiceSegmentedButtonRow`（跟随系统/浅色/深色） |
| 高级 | 隐藏桌面图标 | Toggle + Danger 说明 | 打开时弹确认对话框（§9.4）；副说明「隐藏后需通过…重新打开」（见 §12-14） |
| 高级 | 重置所有数据 | Danger | 文字 `error`，点击弹二次确认（§9.5） |
| 关于 | 版本 | Navigation | 「1.0 (1)」→ 关于页 |
| 关于 | 开源许可 / 隐私政策 | Navigation | 打开系统浏览器或内置滚动文本页 |

行规格：复用 §3.8 `SettingsRow`（Toggle / Navigation / Status / Danger 四种变体）；行高 56dp，带副说明 72dp；分割线 `outlineVariant`，左侧 16dp 缩进；分组之间 24dp；分组标题上 24dp / 下 8dp。

### 9.2 状态检测与跳转（与 §8.3 共用实现）

| 项目 | 检测 API | 跳转 Intent |
| --- | --- | --- |
| 无障碍 | `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` 包含本服务 ComponentName | `Settings.ACTION_ACCESSIBILITY_SETTINGS` |
| 悬浮窗 | `Settings.canDrawOverlays(context)` | `ACTION_MANAGE_OVERLAY_PERMISSION` + `package:` Uri |
| 通知使用权 | `NotificationManager.isNotificationListenerAccessGranted(...)` | `ACTION_NOTIFICATION_LISTENER_SETTINGS` |
| 电池优化 | `PowerManager.isIgnoringBatteryOptimizations(pkg)` | `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`（政策受限时改 `ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`） |
| Root | `su -c id`（IO + 2s 超时） | 应用内请求（无系统 Intent） |

- 状态刷新：`LifecycleEventObserver` 在 `ON_RESUME` 重新检测并更新 `SettingsUiState.permissions`；检测在 `Dispatchers.IO`，UI 先显示 `Unknown`（`StatusPill`「检测中…」）。
- 跳转失败兜底：`try/catch ActivityNotFoundException` → 显示 `AlertDialog`「无法打开系统设置」+ 手动路径说明；不崩溃。

### 9.3 修改全局密码流程（`password/global?mode=change`）

```mermaid
stateDiagram-v2
    [*] --> 验证当前密码
    验证当前密码 --> 选择新密码类型: 校验通过
    验证当前密码 --> 错误冷却: 失败
    错误冷却 --> 验证当前密码: 冷却结束
    选择新密码类型 --> 输入新密码
    输入新密码 --> 确认新密码
    确认新密码 --> 保存: 两次一致
    确认新密码 --> 输入新密码: 不一致（提示）
    保存 --> [*]: 成功（Toast/Snackbar「密码已更新」）
```

| 阶段 | UI |
| --- | --- |
| 验证当前密码 | 复用 §7 输入组件（PIN/手势，按当前类型）；标题「验证当前密码」；错误/冷却规则复用 §7.6 |
| 选择新类型 | `SingleChoiceSegmentedButtonRow`（4 位 PIN / 6 位 PIN / 手势），默认当前类型 |
| 输入新密码 | 圆点/点阵；提示「设置新密码」 |
| 确认 | 提示「再次输入以确认」；不一致 → 错误行「两次输入不一致」，清空重输（不做冷却） |
| 保存 | 保存成功后返回设置页；若生物识别可用，提示「已更新」；失败 → 错误行 + 不清空（允许重试） |
| 返回 | 任意阶段返回 → 确认对话框「放弃修改密码？」（有未保存输入时） |
| 无障碍 | 与解锁页一致；验证阶段禁止使用生物识别（改密必须知道当前密码） |

> 切换密码类型会清空「独立密码」中依赖旧类型的应用设置吗？不会——独立密码独立存储；但若全局密码从 PIN 切到手势，独立密码仍保持各自类型。产品确认见 §12-7。

### 9.4 隐藏桌面图标

- 打开 Switch → `AlertDialog`：
  - 标题「隐藏桌面图标？」
  - 正文「应用图标将从桌面和应用列表中隐藏。请记住重新打开的方式：**在系统设置 → 应用 → 应用锁 中打开**，或在拨号盘输入暗码（如已设置）。」——具体入口方案见 §12-14，未确认前**不建议上线此开关**。
  - 按钮：「隐藏」（`error` 色）/「取消」。
- 隐藏实现：`PackageManager.setComponentEnabledSetting(launcherComponent, COMPONENT_ENABLED_STATE_DISABLED, DONT_KILL_APP)`；恢复用 `COMPONENT_ENABLED_STATE_ENABLED`。
- 隐藏后：设置页仍可通过系统应用信息进入；应用内提供「重新显示图标」入口（若用户能进入应用）。
- 风险：部分启动器会留下空白占位；卸载/更新可能恢复图标；应在文案中说明。**建议 MVP 不做**（列入 §12-14）。

### 9.5 重置所有数据（危险操作）

| 步骤 | UI |
| --- | --- |
| 1 | 点击「重置所有数据」→ `AlertDialog`：标题「重置所有数据？」；正文「将删除所有上锁设置、功能设置和密码。此操作不可恢复。」；按钮「重置」（`error` 色 `TextButton`）/「取消」 |
| 2 | 第二重确认：对话框内增加 `Checkbox`「我已了解，无法恢复」；未勾选时「重置」禁用 |
| 3 | 执行：按钮变 `CircularProgressIndicator` + 「正在重置…」；禁用返回/遮罩点击（`DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)`） |
| 4 | 完成：关闭对话框 → 跳转引导 S1（或应用内 Snackbar「已重置」+ 回主列表只读模式）。推荐回引导 S1，避免残留不可用状态 |
| 5 | 失败：Snackbar「重置失败，请重试」；数据保持原状（事务性） |

无障碍：危险对话框标题作为 heading；确认按钮 48dp；阅读顺序标题→正文→复选框→按钮。

### 9.6 关于页

- 顶栏「关于」，返回按钮。
- 内容：应用图标 72dp（20dp 圆角）+ 应用名 `headlineSmall` + 版本 `bodyMedium`（`versionName` + `versionCode`）。
- 列表（`ListItem`/`SettingsRow`）：开源许可（点击 → 内置滚动页，展示依赖库与许可证）、隐私政策（内置滚动文本或外部浏览器）、联系/反馈（可选）。
- 底部：`bodySmall`「数据仅保存在本机，不上传任何应用使用记录。」（与产品隐私承诺一致时展示）。
- 无网络请求（除非产品确认）。

### 9.7 设置页验收点

- [ ] 5 个权限状态行在 `ON_RESUME` 后自动刷新；检测中显示「检测中…」不闪烁。
- [ ] 「去开启/去授权」跳转对应系统页面；返回后状态更新；无法跳转时有兜底对话框。
- [ ] 修改密码必须验证当前密码；不一致/错误有明确提示与冷却；成功后新密码立即生效。
- [ ] 生物识别开关关闭后，解锁页不再自动弹窗；重新开启后恢复。
- [ ] 默认上锁时间修改后，新建上锁的应用使用新默认值（已上锁应用不回溯——产品确认 §12-6）。
- [ ] 重置数据需二次确认（且第一步无法误触直接执行）；执行期间不可取消/返回；完成后进入引导。
- [ ] 隐藏图标开关功能存在时，必须有明确的重开入口说明；否则不应出现在 MVP。
- [ ] 深色/动态取色切换后，状态栏图标颜色跟随（`WindowCompat`/`enableEdgeToEdge` 的 `SystemBarStyle` 更新）。
- [ ] 200% 字体、横屏下所有行可读、可点，不被裁切。

---
## 10. 无障碍、深色模式、横屏与大屏

### 10.1 TalkBack 语义树（按屏幕）

| 屏幕 | 焦点顺序 | 关键语义 |
| --- | --- | --- |
| 主列表 | TopAppBar 标题 → 排序 → 设置 → 搜索栏 → 横幅（若有）→ 分组标题「已上锁」→ 行（左侧合并节点）→ 行 Switch → … → 分组标题「未上锁」→ … | 分组标题 `heading()`；行 `stateDescription`；Switch 独立 toggle 节点；标签并入行节点（不单独聚焦） |
| 多选态 | 关闭 → 「已选择 N 项」（liveRegion）→ 全选 → 行（复选框）→ 底部操作按钮 | 行 `toggleable(role = Checkbox)` + `stateDescription`；计数变化 `Polite` 播报；底部按钮含操作名 |
| 每应用面板 | 拖拽把手（M3 内建）→ 「微信」标题 → 完成 → 各开关行 → 独立密码 → 上锁时间 | 面板 `paneTitle` 由 M3 提供；开关行只有 Switch 可切换（同 §3.3.2）；导航行 `onClickLabel` |
| 解锁页 | 标题（应用名，`heading`）→ 提示 → 「已输入 n 位」→ 键盘按键（按 1–9、生物识别、0、删除）→ 辅助按钮 | 圆点 liveRegion；错误 `Assertive`；生物识别按钮 description；手势模式自动切 PIN |
| 引导页 | 「第 N 步，共 6 步」→ 标题（heading）→ 正文 → 要点 → 说明卡 → 状态 → 主按钮 → 次按钮 | 权限状态变化 liveRegion；跳转后焦点回标题 |
| 设置页 | 顶栏返回 → 标题 → 各分组标题（heading）→ 行 → 右侧 Switch/状态 | Toggle 行只有 Switch 可切换；状态行整行可点；危险操作有明确 description |

**通用规则**：
- 装饰性图标 `contentDescription = null`；所有 IconButton 必须有 `contentDescription`。
- 不用 `contentDescription` 重复读可见文字（TalkBack 会读 Text + description，导致重复）。
- 视觉复选框、视觉状态点等重复语义元素：`Modifier.clearAndSetSemantics { }`。
- 自定义点击区（如整行 clickable）使用 `onClickLabel`；长按使用 `onLongClickLabel`，让 TalkBack 有「长按」自定义动作。
- `LazyColumn` 自动支持滚动语义；不为列表额外加 `contentDescription`。

### 10.2 对比度与可读性

- 正文/标签文字对背景 ≥ **4.5:1**；≥18sp（或 14sp Bold）大字号 ≥ **3:1**；图标/边框等非文本 ≥ **3:1**（[M3 颜色角色](https://m3.material.io/styles/color/roles) 的配对已保证；动态取色仅改变色值不破坏配对）。
- **不允许只用颜色**传达：错误 = 颜色 + 抖动 + 文案；上锁状态 = Switch 位置 + 标签 + `stateDescription`；权限状态 = `StatusPill` 文字 + 颜色。
- 文字不叠加在图片/壁纸上；没有背景图。
- 深色模式下禁用纯黑 `#000` 背景（`surface` 已保证）；解锁页不用纯黑，避免 OLED 拖影。
- `Divider` 用 `outlineVariant`（装饰性，不要求 3:1）；可点击边界用 `outline`。

### 10.3 触摸目标与间距

| 元素 | 目标 | 说明 |
| --- | --- | --- |
| 所有可点/可切换控件 | ≥48×48dp | M3 `minimumInteractiveComponentSize()`；`Switch` 内建；`IconButton` 默认 48dp；`Checkbox`/`RadioButton` 内建 |
| 列表行 | ≥56dp（M3 one-line），本规格 72dp | |
| Switch 行 | 行高 48–64dp，Switch 视觉 52×32、触摸 48×48 | 与相邻行不重叠 |
| 底部操作栏按钮 | 视觉 40dp，但触摸需 48dp | 通过按钮外层 `Modifier.heightIn(min = 48.dp)` 或改用 48dp TextButton 布局保证 |
| 只读标签 | 24dp 高（非交互） | 不适用 48dp 要求（仅提示：M3 中非交互元素无触摸目标要求） |
| 手势点阵节点 | 命中半径 ≥24dp、节点间距 96dp | 不会误触相邻节点 |
| 数字键盘键 | 72dp 圆形（≥48dp） | 间距 12dp |
| 滚轮项 | 52dp 高 | 可点选 |

### 10.4 动态字号（fontScale）

- 全部文字使用 `sp`；不写死 `dp` 字号；不使用 `autoSize`（会破坏无障碍预期）。
- 测试档位：100% / 130% / 200%；重点检查：列表行（应用名 1 行省略、标签换行）、面板行（开关与标题不重叠）、PIN 键盘（键文字不裁切）、引导页（说明卡换行）、设置行（状态 pill 与标题拥挤）。
- 允许的布局变化：
  - 列表行高随标签换行增长；应用名保持单行省略（应用名过长时通过 TalkBack 可读全名——需要 `contentDescription` 含全名？TalkBack 读取 Text 即使被 ellipsis 也是完整字符串，无需额外处理）。
  - 面板行变两行（标题 + 辅助说明），高度 48→64dp，内部滚动兜底。
  - PIN 键盘：`BoxWithConstraints` 计算键尺寸 `min(72.dp, maxWidth/3 - 12.dp)`，字阶仍为 `headlineMedium`；极端 200% 下允许页面 `verticalScroll`。
  - 顶栏标题在 200% 下允许单行省略（保持 64dp 高度），完整标题通过 TalkBack 读取。
- 不支持横竖屏文字重排的固定高度容器一律改为 `heightIn(min=…)`。

### 10.5 硬件键盘与开关控制

- 全应用支持 D-pad/Tab 焦点：`Modifier.focusable()` 由可点击组件自带；`Switch`/`Button` 可聚焦并有 focus indicator（M3 `FocusIndicator` secondary 色）。
- 解锁页：数字键、Backspace、Enter 提交、Esc 返回桌面（`onPreviewKeyEvent`）。
- 搜索：`TextFieldState` 支持键盘输入；Esc 收起搜索。
- 多选：`Esc` 退出多选（BackHandler 覆盖）。
- 焦点顺序与 TalkBack 顺序一致；底部面板打开时焦点限制在面板内（M3 对话框自带）。

### 10.6 动效无障碍（Reduce Motion）

- Compose 动画自动跟随系统「动画程序时长缩放」；当缩放因子为 0：
  - 跳过 M11 抖动位移 → 用 150ms 错误色闪烁；
  - 跳过 M4/M7/M8 位移 → 仅 fade；
  - 解锁成功保留 ≤150ms 的 fade（不做缩放/弹簧）。
- 不播放闪烁频率 >3Hz 的动画；解锁错误抖动为单次 400ms，不循环。
- 滚动/吸附动画（轮盘）保留（属直接操作反馈，不构成眩晕风险），但可减少吸附回弹。
- 依赖 `LiveRegion` 播报的状态变化不依赖动画完成时序（先更新状态，再动画）。

### 10.7 深色模式

| 项 | 规格 |
| --- | --- |
| 触发 | `isSystemInDarkTheme()` 或用户设置（跟随系统/浅色/深色） |
| 色彩 | `darkColorScheme` 或 `dynamicDarkColorScheme(context)`；所有角色自动切换 |
| 动态取色 | Android 12+ 始终可用（minSdk 31）；系统「壁纸与样式」改变时 `dynamicDarkColorScheme` 自动跟随（Activity 重建/重组时刷新） |
| 解锁页 | 背景 `surface`（深色下为深灰，不用纯黑）；图标、文字、错误色均用角色 |
| 状态栏/导航栏 | `enableEdgeToEdge(statusBarStyle = SystemBarStyle.auto(TRANSPARENT, TRANSPARENT) { darkTheme })`：深色主题用浅色图标，反之亦然；Compose 主题切换时同步更新 |
| 阴影 | 深色下避免使用阴影表达层级，改用 `surfaceContainer*` 层级 |
| 图片/图标 | 应用图标为彩色位图，深色下保持原样；单色图标用 `LocalContentColor` |

### 10.8 横屏 / 大屏 / 折叠屏

| 断点（使用 `LocalConfiguration.screenWidthDp`，MVP 不引入 window-size-class 依赖） | 规则 |
| --- | --- |
| < 600dp（手机竖屏） | 单列；列表/设置全宽 + 16dp 边距 |
| 600–839dp（大手机横屏/小平板） | 内容居中最大宽 840dp（列表）/ 640dp（设置）；BottomSheet 最大 640dp（组件默认）；多选操作栏内容宽度约束在 840dp 内；解锁页左右分栏 |
| ≥ 840dp（平板/桌面窗口） | 同上；可选项：列表左右双栏（左已上锁/右未上锁）**MVP 不做**；设置页可加 NavigationRail（不引入导航库时不做） |
| 横屏高度 < 480dp | 引导页/设置页允许整体 `verticalScroll`；解锁页键盘缩小；BottomSheet 高度上限降为屏高 50% |
| 折叠屏展开/桌面窗口 | 依赖 `LocalConfiguration` 实时变化；若引入 `material3-window-size-class`（BOM 1.4.0 可用，需显式声明依赖），改用 `calculateWindowSizeClass()` 以获得更准确断点（§11.3） |
| 姿态 | 不依赖传感器；桌面/悬停姿态不做特殊布局（MVP） |

**大屏视觉原则**：内容不拉伸（`widthIn(max=…)` + 居中）；列表行在小屏上本就全宽，大屏保持 840dp 内可读性；对话框/面板最大宽按 M3 token（640dp sheet / 560dp dialog）。

### 10.9 RTL 与国际化

- 所有水平 padding 用 `start/end`；图标用 `Icons.AutoMirrored.*`（返回、键盘箭头、趋势等）。
- 布局方向自动镜像（Compose `LayoutDirection`）；手势点阵、PIN 键盘不镜像（数字/九宫格在 RTL 下保持原布局）。
- 英文/其它语言文案比中文长 30–40%：按钮、标签允许换行；顶栏标题单行省略；分组标题避免固定宽。
- 应用名可能是任意语言：`Collator` 排序、`TextOverflow.Ellipsis`；应用名 RTL 时行内文字对齐跟随 `TextAlign.Start`。
- 日期/时长格式本地化：`"5 分钟后上锁"` 建议用 `plurals` + 时长格式化（`DateUtils.getRelativeTimeSpanString` 或自维护 0–10 分钟文案）；`String.format` 避免硬编码语序。

### 10.10 无障碍验收清单

- [ ] TalkBack 全流程可完成：浏览列表、开关上锁、打开面板、批量操作、解锁（含手势替代）、完成引导。
- [ ] 每个交互元素 ≥48dp；Switch 与行点击不混淆。
- [ ] 所有图标按钮有 `contentDescription`；装饰图标为 `null`。
- [ ] 错误/成功/计数变化通过 liveRegion 播报；不重复播报。
- [ ] 200% 字体 + 深色 + 横屏组合下核心流程可用。
- [ ] 颜色对比度使用角色保证；无「仅颜色」信息。
- [ ] Reduce Motion 下无位移/抖动仍可理解状态。
- [ ] 硬件键盘可完成解锁与搜索。

---
## 11. 实现蓝图（Compose 代码级要点）

### 11.1 主题与各屏入口

```kotlin
// ui/theme/AppTheme.kt
@Composable
fun AppLockerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(LocalContext.current)
            else dynamicLightColorScheme(LocalContext.current)
        darkTheme -> darkColorScheme()   // 基线主题（关闭动态取色时）
        else -> lightColorScheme()
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,      // Typography() 默认 + 本项目映射见 §2.2
        shapes = AppShapes,              // Shapes() 默认 5 个 + 显式 20dp 常量
        content = content,
    )
}

// MainActivity.kt（保持单 Activity）
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { isDark },
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { isDark },
        )
        super.onCreate(savedInstanceState)
        setContent { AppLockerApp() }
    }
}
```

要点：
- 动态取色开关由 `AppSettings` 状态驱动，`AppLockerTheme(dynamicColor = settings.dynamicColor)`；切换时无需重建 Activity。
- 系统栏样式在主题变化时同步（`SideEffect { window.insetsController?.setSystemBarsAppearance(...) }` 或用 `enableEdgeToEdge` 的 auto 回调）。
- `androidx.compose.material3` 的 `Switch`/`ModalBottomSheet` 等依赖 `LocalContentColor`，不要在外层覆盖成固定色。
- 禁止在 `Theme` 中覆盖组件默认高度/形状（如 `LocalMinimumInteractiveComponentSize` 不要改小）。

### 11.2 自研导航壳（无导航库）

```kotlin
sealed interface Screen {
    data object Onboarding : Screen
    data object Main : Screen
    data object Settings : Screen
    data object About : Screen
    data class Password(val mode: PasswordMode, val packageName: String? = null) : Screen
    // Unlock 不在应用内导航栈：独立 Activity
}

@Composable
fun AppLockerApp(appState: AppState = rememberAppState()) {
    AppLockerTheme(darkTheme = appState.darkTheme, dynamicColor = appState.dynamicColor) {
        AnimatedContent(
            targetState = appState.backStack.last(),
            transitionSpec = {
                // 前进/后退方向不同（§2.6 M2）；direction 由 AppState 维护（1=前进，-1=后退）
                val direction = appState.navDirection
                (fadeIn(tween(300)) + slideInHorizontally { it / 24 * direction }) togetherWith
                    (fadeOut(tween(200)) + slideOutHorizontally { -it / 24 * direction })
            },
            label = "screen",
        ) { screen ->
            when (screen) {
                Screen.Onboarding -> OnboardingScreen(/* … */)
                Screen.Main -> MainScreen(/* … */)
                Screen.Settings -> SettingsScreen(/* … */)
                Screen.About -> AboutScreen(/* … */)
                is Screen.Password -> PasswordScreen(mode = screen.mode, /* … */)
            }
        }
        // 全局 BackHandler：栈 >1 时弹出，否则交还系统
        BackHandler(enabled = appState.backStack.size > 1) { appState.backStack.removeLast() }
    }
}
```

- `backStack`：`mutableStateListOf<Screen>` + `rememberSaveable(saver = listSaver(…))`（保存路由字符串，恢复时重建 `Screen`）。
- 跨页面共享状态：`AppState` 以 `remember` 持有（配置变更用 `rememberSaveable` 持久化必要字段）；若引入 `lifecycle-viewmodel-compose`，改为 `viewModel()`。
- 转场不做共享元素（MVP）；解锁页自己处理 Activity 转场。

### 11.3 依赖与 Manifest 建议（需另行评审后修改 `app/build.gradle.kts`）

| 依赖 | 版本 | 是否必须 | 说明 |
| --- | --- | --- | --- |
| `androidx.compose.material:material-icons-core` | BOM 管理（1.7.8） | 推荐 | 排序/设置/搜索/锁/指纹/返回等基础图标；material3 1.4.0 不传递 |
| `androidx.compose.material:material-icons-extended` | BOM 管理（1.7.8） | 不推荐 | 全量图标体积大，release 未开优化（`optimization.enable = false`）；只挑需要的自绘 vector |
| `androidx.biometric:biometric` | `1.4.0-rc01`（非 BOM） | 二选一 | 或直接用平台 `BiometricPrompt`（API 31+），避免 rc 依赖 |
| `androidx.compose.material3:material3-window-size-class` | BOM（1.4.0） | 可选 | 需要精确断点时再加；MVP 用 `LocalConfiguration.screenWidthDp` |
| `androidx.activity:activity-compose` | 显式升级到最新稳定版（≥1.9，当前仓库稳定版 1.13.0） | 可选 | 当前解析 1.8.2（material3 传递）；升级后可用 `PredictiveBackHandler`、更稳的 edge-to-edge |
| `androidx.lifecycle:lifecycle-runtime-compose` | 与 lifecycle 版本一致（建议显式声明，如 2.9.x） | 可选 | 提供 `LocalLifecycleOwner`/`collectAsStateWithLifecycle`；避免依赖传递版本漂移 |
| `androidx.lifecycle:lifecycle-viewmodel-compose` | 同上 | 可选 | 复杂状态（引导、解锁）建议用 ViewModel 承载 |
| `androidx.datastore:datastore-preferences` | 最新稳定版 | 可选 | 设置持久化；MVP 用 SharedPreferences 亦可 |

Manifest 追加（示意，属于后续实现）：

```xml
<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />
<uses-permission android:name="android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />  <!-- 33+ 前台服务通知 -->

<activity
    android:name=".ui.unlock.UnlockActivity"
    android:excludeFromRecents="true"
    android:noHistory="true"
    android:launchMode="singleTask"
    android:taskAffinity="com.monish.applocker.lock"
    android:theme="@style/Theme.AppLocker.Unlock" />

<service android:name=".service.AppLockAccessibilityService"
    android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"
    android:exported="true">
    <intent-filter><action android:name="android.accessibilityservice.AccessibilityService" /></intent-filter>
    <meta-data android:name="android.accessibilityservice"
        android:resource="@xml/accessibility_service_config" />
</service>

<service android:name=".service.NotificationListener"
    android:permission="android.permission.BIND_NOTIFICATION_LISTENER_SERVICE"
    android:exported="true">
    <intent-filter><action android:name="android.service.notification.NotificationListenerService" /></intent-filter>
</service>
```

> 上表 `targetSdk 37` 意味着 Android 15+ 强制 edge-to-edge，且预测性返回默认开启；不要再用 `window.setStatusBarColor` 等旧 API。

### 11.4 BOM 升级路径（Expressive 正式版）

- 现状：material3 **1.4.0**（BOM 2026.02.01）。Expressive 组件不可用。
- 升级：当 BOM 升级到包含 **material3 1.5.0**（2026-11-18 起 stable）后，可逐步替换：
  1. `MaterialTheme` → `MaterialExpressiveTheme(colorScheme, motionScheme = MotionScheme.expressive())`（1.5.0 公开 API）；
  2. `AppMotion` 中自定义 spring → `MaterialTheme.motionScheme.*`；删除自研曲线常量；
  3. 多选底部操作栏 → `FloatingToolbar`（或保留现方案，FloatingToolbar 更适合悬浮场景）；
  4. 成功动画/英雄图标 → `MaterialShapes` + shape morph；
  5. 「批量操作」按钮组 → `ButtonGroup` / shape-morphing toggle；`SplitButton` 可用于「上锁 + 更多」。
- 风险：1.5.0 与 Compose 1.13 配套；本工程 AGP 9.3.3 / Kotlin 2.2.10 需同步验证（尤其 AGP 内置 Kotlin 与 Compose 编译器插件版本）。**本阶段锁定 1.4.0，不引入 Expressive**，文档中以「M3 风格自研」达成视觉方向。
- 若必须在 1.4.0 上要 Expressive 动效：仅能复刻 token 数值（§2.6 的 expressive spring 0.8/380、0.6/800 已给出），不能使用组件。

### 11.5 「只有 Switch 响应切换」的实现检查清单

1. 行布局：左侧可点区与 Switch **兄弟化**（§3.3.2）；整行 `Row` 不加 `clickable`。
2. Switch 用默认 `onCheckedChange`；不要包 `clickable { onCheckedChange(...) }`（会双触发/语义重复）。
3. Switch 外层如需扩大区域，用 `Modifier.sizeIn(minWidth=48.dp, minHeight=48.dp)` 包裹，**不**叠加 clickable。
4. `Switch` 不要 `Modifier.clearAndSetSemantics`（会丢失开关状态朗读）。
5. 多选态：Switch 完全替换为 Checkbox，避免两个切换入口；Checkbox 视觉用 `clearAndSetSemantics`，语义由行 `toggleable` 提供。
6. 用 UI Test 固化：`onNodeWithText(appName).performClick()` 不改变开关；`onNodeWithContentDescription("微信 上锁开关").performClick()` 改变开关；`performTouchInput { longClick() }` 进入多选。
7. 语义树检查：`onNode(hasClickAction() and hasText(appName))` 与 `onNode(isToggleable())` 是两个节点，且开关节点没有 `click` 动作（只有 toggle）。

### 11.6 ModalBottomSheet 实现细节与边界

| 问题 | 处理 |
| --- | --- |
| 1/4 屏高度 | 内容 `Modifier.height(panelHeight)`；`panelHeight = (screenH*0.25).coerceIn(216.dp, 300.dp).coerceAtMost(screenH*0.5f)`；**不要** `fillMaxHeight` |
| 半屏锚点意外出现 | `rememberModalBottomSheetState(skipPartiallyExpanded = true)` |
| 内容滚动与下滑关闭冲突 | M3 1.4.0 内建 `ConsumeSwipeWithinBottomSheetBoundsNestedScrollConnection`：内容滚到顶后继续下滑会关闭面板；不要在内容上再包 `swipeable`/`draggable` |
| 面板内再放 LazyColumn | 可用，但外层高度固定 + LazyColumn 占满；`Column(verticalScroll)` 与 `LazyColumn` 二选一，不要嵌套同向滚动 |
| IME | 面板内无输入框，不需要 `imePadding`；若未来加文本框，使用 `Modifier.imePadding()` 并验证面板上移 |
| 横屏/平板 | `sheetMaxWidth = 640.dp` 保持；横屏高度上限 50% 屏高；面板两侧自动留白（组件处理） |
| 状态恢复 | `show` 用 `rememberSaveable`；`ModalBottomSheet` 仅在 `show == true` 时 compose；旋转时直接关闭（不清除数据） |
| 打开/关闭时序 | `show = true` → 组件 `LaunchedEffect(sheetState) { sheetState.show() }`；关闭 `sheetState.hide()` 完成后再 `show = false`（避免动画中断） |
| 子页面导航 | 先 `sheetState.hide()`，`invokeOnCompletion` 后关闭面板 + 导航（§5.6） |
| 无障碍 | 组件已设置 `paneTitle`、遮罩 `closeSheet` 描述、预测性返回；不要重复设置；标题行用 `heading()` 可选 |
| 嵌套对话框 | 时间滚轮用 `AlertDialog` 叠在面板上可接受（独立窗口）；关闭后焦点回面板 |

### 11.7 手势组件实现要点

- 状态：`path: List<Int>`、`finger: Offset?`、`enabled`；全部 `remember`，**不进** `rememberSaveable`。
- 绘制：`Canvas`；节点坐标在 `DrawScope` 内按 `size` 计算，不要在 draw 中 `remember`；`drawLine` 前先画线再画节点；StrokeCap.Round。
- 命中：`pointerInput` 内用 `size.toSize()`；最近未用节点 + 半径阈值；复杂度 O(9)。
- 多指：只取 `event.changes.first()`，忽略额外手指；检测到第二指按下时可直接结束本次绘制（防作弊/误触）。
- 中间点自动纳入：`addIntermediate` 几何判定（§7.5 说明），MVP 可在二期补齐。
- 事件冲突：Canvas 上不要加 `clickable`；`enabled=false` 时 `pointerInput` 直接返回。
- 性能：一次手势最多 9 点、9 条线，无需优化；不要在 `onDraw` 里创建 `Path` 以外的对象（`Path` 可用 remember 复用）。
- 无障碍：见 §7.9；`Canvas` 必须给 `contentDescription`，并提供 PIN/生物识别替代。

### 11.8 PIN 组件实现要点

- 状态：`entered: String`（仅内存）、`pinLength`、`isSubmitting`、`error`、`cooldownRemaining`。
- 自动提交：`LaunchedEffect(entered) { if (entered.length == pinLength && !isSubmitting && cooldown == 0) submit() }`；提交期间 `isSubmitting = true` 禁用键盘；结果返回后清空。
- 去抖：`lastSubmitAt` 或 `submitInFlight` 保证一次输入只提交一次。
- 输入来源统一：数字键、硬件键盘都调用同一个 `onDigit(digit)`/`onBackspace()`。
- 长按删除：`combinedClickable(onClick = onBackspace, onLongClick = { entered = "" })`，触觉 `LongPress`。
- 冷却：`cooldownRemaining` 用 `remember` + `LaunchedEffect` 每秒递减；旋转后重置（或放 ViewModel 保留）。
- 无障碍：圆点 liveRegion；提交中 `stateDescription = "正在验证"`；失败后焦点保持键盘。
- 键盘禁用视觉：`alpha(0.38f)` 且 `clickable(enabled = false)`；不要仅改颜色。

### 11.9 列表性能与数据

| 项 | 做法 |
| --- | --- |
| 图标加载 | `LruCache<String, ImageBitmap>` + `produceState` + `Dispatchers.IO`；加载中占位（§3.1）；避免在 item 组合中同步 `PackageManager` 调用 |
| 列表 | `LazyColumn` + 稳定 `key = packageName`；header/hint/footer 用独立 key；`contentType` 区分 row/header |
| 过滤/排序 | `derivedStateOf { apps.filter…sorted… }`；排序只在 query/sort/apps 变化时重算；不在 item 内过滤 |
| 数据稳定性 | `AppEntry` 标 `@Immutable`；`List` 用不可变副本；避免每次重组生成新对象 |
| 动画 | 行迁移用 `Modifier.animateItem()`；不要手动 `animateItemPlacement`（已废弃） |
| 重组 | 行组件只接收该行需要的字段；回调用 lambda 稳定引用；`Switch` 状态来自数据源，不在行内 `remember` 副本（乐观更新用集中 state） |
| 首帧 | 主列表先渲染骨架/加载态；PackageManager 查询在 IO；图标渐进加载 |
| 基线 | release 未开优化（`optimization.enable = false`）；若引入 material-icons-extended 需注意包体 |

### 11.10 安全与状态保存

| 项 | 规则 |
| --- | --- |
| `FLAG_SECURE` | `UnlockActivity` 必开；主列表/设置可选（产品决定，见 §12-17） |
| 最近任务 | 解锁页 `excludeFromRecents` + API33 `setRecentsScreenshotEnabled(false)` |
| 输入状态 | PIN/手势**不写入** `rememberSaveable`、不打印日志、不写剪贴板 |
| 密码存储 | 加盐哈希（如 PBKDF2/Argon2），仅存哈希；本文档不涉及算法实现，但 UI 的「重置数据」必须同时清除密码 |
| 生物识别 | `BiometricPrompt` 仅作为门禁，不参与密钥派生；失败计数由系统管理 |
| 权限降级 | 无 root：`允许卸载` 禁用；无障碍被关闭：banner 提示且保护停用（不静默） |
| 多窗口 | 检测 `isInMultiWindowMode`，若产品禁止则显示提示并回桌面（§12-19） |

### 11.11 测试建议

| 类型 | 用例 |
| --- | --- |
| Compose UI Test | 行点击不改开关；Switch 点击改状态；长按进多选；面板高度≈25%；批量规则；空态 |
| 无障碍 | TalkBack 手测清单 §10.10；`AccessibilityChecks`（Espresso accessibility 检查）可用时启用 |
| 配置 | 深/浅色、fontScale 1.0/1.3/2.0、横屏、分屏、RTL（伪语言） |
| 设备 | Pixel（AOSP 体验）、MIUI/ColorOS/OriginOS（权限页差异最大）、折叠屏（可选） |
| 回归 | 解锁错误 5 次冷却、Home/返回、屏幕旋转、进程死亡 |

---
## 12. 需要向产品确认的 UI 歧义点（按优先级排序，附建议）

| # | 问题 | 影响 | 建议 |
| --- | --- | --- | --- |
| 1 | **1/4 屏面板容纳不下全部 5 项设置**（5×48dp + 标题 + 拖拽把手 ≈ 344dp，1/4 屏在 900dp 高设备上仅 225dp） | 每应用面板高度与滚动体验 | 采用本规格「严格 25% + 内部滚动」；或放宽为内容自适应 **≈40–45%**（无需滚动，更易用）。二选一，实现仅差一行高度计算 |
| 2 | 未上锁行单击行为 | 行交互、可发现性 | 推荐「打开上锁引导面板（只读 + 显式上锁按钮）」；备选「无操作、仅 Switch 可交互」。不建议让单击直接上锁（违背「只有开关改变状态」的直觉） |
| 3 | 标签文案「显示通知」含义相反（功能实际是拦截/隐藏） | 文案误导 | 改用「拦截通知」；若功能只是隐藏内容而非不提醒，则改为「隐藏通知内容」 |
| 4 | 行内标签是否允许缩写；最多显示几个 | 行高、密度 | 标签最多 2 行，超出显示 `+N`；「不使用生物识别」在窄屏用「免生物识别」 |
| 5 | 排序规则中「最近使用」的实现口径 | 是否需要额外权限 | 推荐「最近解锁（本应用记录）」+「最近安装」；**不要**申请 `PACKAGE_USAGE_STATS`（多一步敏感权限），如坚持「最近使用」需补引导步骤 |
| 6 | 修改「默认上锁时间」是否回溯已上锁应用 | 批量行为 | 建议只影响**新上锁**应用；已有应用保持各自值（在面板逐个设置） |
| 7 | 独立密码与全局密码类型切换的关系 | 数据模型 | 独立密码独立存储，不随全局类型切换而失效；忘记独立密码时的恢复依赖全局密码（待定） |
| 8 | 忘记全局密码的恢复方式 | 安全与售后 | 建议：无网络、无邮箱找回；仅支持「重置所有数据」（并明确提示）。是否提供恢复码由安全评审决定 |
| 9 | 手势密码是否需要强制 PIN 备用密码 | 无障碍/忘记手势 | **建议强制**：手势用户必须再设 4/6 位 PIN 作为备用（否则 TalkBack/忘记手势无法进入）；或强制开启生物识别作为兜底 |
| 10 | 失败冷却阈值与冷却中是否允许生物识别 | 安全策略 | 建议 5 次 → 30s、再 5 次 → 5min；冷却中允许生物识别（系统安全模块自身有限流） |
| 11 | 解锁成功后免验证窗口时长 | 体验/安全 | 建议「直到屏幕关闭」或「3 秒内重进不重复验证」；M3 无规范，需产品定 |
| 12 | 多选是否允许跨分组选择 | 操作栏语义 | 建议**限制在进入时所在分组**（本规格采用）；跨组会导致「上锁/取消上锁」按钮混排 |
| 13 | 批量功能开关的混合状态规则 | 可预期性 | 本规格采用「非全开 → 全开；全开 → 全关」；备选「三态面板（全开/全关/保持）」但 M3 无 indeterminate 复选框，需自绘 |
| 14 | 隐藏桌面图标后的重开入口 | 可用性风险 | 建议 MVP 不做；若做，必须同时提供「应用内恢复」+ 拨号暗码/系统设置路径，并在确认框中写清 |
| 15 | 「拦截通知」的准确语义 | 功能实现 | 是「不显示通知」还是「显示但隐藏内容」？决定标签文案与通知监听权限的必须性 |
| 16 | 无 Root 时「允许卸载」是置灰还是隐藏 | 信息透明度 | 建议置灰 + 说明（让用户知道能力边界），并给「了解 Root」的说明入口 |
| 17 | 主列表/设置页是否 `FLAG_SECURE`（防截屏） | 隐私 vs 易用 | 建议解锁页必开；主列表/设置默认不开（用户可能需要截图反馈），由产品定 |
| 18 | 无障碍服务被系统回收/被用户关闭时的提示强度 | 保护可靠性 | 建议主列表常驻 `ProtectionBanner` + 应用启动时检测；通知栏可选常驻通知（需 POST_NOTIFICATIONS） |
| 19 | 分屏/多窗口下是否允许使用受保护应用 | 安全 | 建议检测 `isInMultiWindowMode` 并禁止（或重新上锁），避免分屏绕过 |
| 20 | 应用范围：工作资料（Work Profile）、多用户、系统应用 | 列表内容 | Work Profile 需要 LauncherApps 才能枚举；是否支持需产品确认（MVP 可仅当前用户） |
| 21 | 空态/搜索空态文案 | 文案 | 已给建议文案（§3.9），需产品定稿；建议避免「暂无数据」类系统腔 |
| 22 | 深色模式选项是否提供「浅色/深色/跟随系统」三档 | 设置复杂度 | 本规格提供三档；若想简化可只跟随系统（减少设置项） |
| 23 | 关于页的隐私承诺文案与网络行为 | 合规 | 若确实无网络请求，可写「数据仅保存在本机」；若未来有崩溃上报需同步修改 |
| 24 | 是否引入品牌字体/品牌色覆盖 | 视觉 | MVP 使用系统 Roboto + 动态取色；品牌化列入后续版本 |

> 其中 #1、#2、#3、#9、#10、#14 建议在进入开发前定稿，其余可在开发中迭代。

---

## 13. 整体验收清单（Release Gate）

### 13.1 视觉与 Token

- [ ] 全部颜色来自 `MaterialTheme.colorScheme`；无硬编码色值（动态取色/深浅色切换无残留）。
- [ ] 字号只用 §2.2 的 7 个层级；无不一致的字重/行高。
- [ ] 形状只用 §2.3 的 token（16dp 图标、28dp sheet/dialog、8dp 标签、full 胶囊/圆形）。
- [ ] 间距符合 4dp 网格与 §2.4 数值表。
- [ ] 深色模式下无纯黑大色块、无对比度不足文字。

### 13.2 核心交互（务必逐条测试）

- [ ] 主列表：只有 Switch 改变上锁状态；行点击不改变任何状态；长按进入多选。
- [ ] 已上锁行点击 → 1/4 屏面板；关闭后状态保持。
- [ ] 面板：5 项设置可达；未 Root/无生物识别有禁用说明；时间滚轮 11 项可用、可点选、可保存。
- [ ] 多选：计数/全选/批量规则/取消上锁确认/撤销反馈均可用；返回先退出多选。
- [ ] 解锁页：生物识别优先、失败回退 PIN、PIN 4/6 自动提交、手势不可重复、错误抖动、5 次冷却、成功动画、返回回桌面。
- [ ] 引导：6 步可前进/后退、权限状态返回自动刷新、跳过策略正确、只读模式不会产生「已上锁无法解锁」。
- [ ] 设置：密码修改验证当前密码、权限状态实时、重置数据二次确认、隐藏图标（若保留）有重开说明。

### 13.3 动效、无障碍、适配

- [ ] §2.6 场景动效时长/曲线与表一致；Reduce Motion 下降级。
- [ ] TalkBack 全流程（§10.10）；所有可交互元素 ≥48dp。
- [ ] 200% 字体、深色、横屏、RTL 伪语言下核心流程可用。
- [ ] 平板/横屏：内容最大宽约束生效，面板/对话框不拉满全宽。
- [ ] 截屏保护、最近任务隐私、Home/返回行为符合 §7.8。

### 13.4 工程

- [ ] 所有 experimental API 有 `@OptIn`：`TopAppBar`、`ModalBottomSheet`、`SearchBar`/`TopSearchBar`/`ExpandedFullScreenSearchBar`。
- [ ] 无编译警告级 API 误用（如误用 1.5.0 的 Expressive API）。
- [ ] 无 `app/src` 之外的代码改动（本阶段）；后续实现按本文档依赖清单评审后一次到位。
- [ ] UI Test 覆盖 §11.11 的关键用例。

---

## 14. 参考与事实来源

### 14.1 本地/官方构件（版本事实）

- Compose BOM `2026.02.01` POM（Google Maven：`androidx/compose/compose-bom/2026.02.01/compose-bom-2026.02.01.pom`）：Compose 基础库 1.10.4、material3 1.4.0、material-icons 1.7.8。
- `material3-android-1.4.0-sources.jar`（本机 Gradle 缓存 AAR 内 `classes.jar` / 官方 sources）：`ModalBottomSheet.kt`、`SearchBar.kt`、`SheetDefaults.kt`、`MotionTokens.kt`、`ShapeTokens.kt`、`TypeScaleTokens.kt`、`SwitchTokens.kt`、`ListTokens.kt`、`AppBar*Tokens.kt`、`SheetBottomTokens.kt`、`DragHandleTokens.kt` 等 token 实测值；`MotionScheme.MotionScheme`、`MaterialExpressiveTheme` 为 `internal`。
- `material3-android-1.4.0.pom` 依赖列表（无 material-icons-core、无 biometric）。
- AndroidX 版本页：[Compose Material 3 releases](https://developer.android.com/jetpack/androidx/releases/compose-material3)（1.4.0；1.5.0 为后续版本）。

### 14.2 Material Design 3 规范

- 颜色角色与配对：[Color roles](https://m3.material.io/styles/color/roles)
- 形状刻度与光学圆角：[Shape – corner radius scale](https://m3.material.io/styles/shape/corner-radius-scale)
- 排版字阶：[Type scale tokens](https://m3.material.io/styles/typography/type-scale-tokens)
- 动效曲线与时长：[Easing & duration tokens](https://m3.material.io/styles/motion/easing-and-duration/tokens-specs)
- 搜索规格：[Search – specs](https://m3.material.io/components/search/specs)
- Switch 规格（52×32、48dp 目标）：[Switch – specs](https://m3.material.io/components/switch/specs)
- 底部面板规格（56/72dp 边距、640dp 最大宽、drag handle）：[Bottom sheets – specs](https://m3.material.io/components/bottom-sheets/specs)
- 列表规格（56/72/88dp 行高）：[Lists – specs](https://m3.material.io/components/lists/specs)
- M3 Expressive 发布（1.5.0）：[Compose Material 3 1.5.0 is stable](https://m3.material.io/blog/compose-material-3-is-stable)
- 无障碍总览：[Accessibility – Material Design](https://m3.material.io/foundations/accessible-design/accessibility-basics)

### 14.3 Android / Compose 官方文档

- BOM 到库版本映射：[BOM mapping](https://developer.android.com/develop/ui/compose/bom/bom-mapping)
- Compose Foundation 版本与行为：[Compose Foundation releases](https://developer.android.com/jetpack/androidx/releases/compose-foundation)
- 动态取色（Material You）：[Dynamic color](https://developer.android.com/develop/ui/views/theming/dynamic-colors)
- Edge-to-edge（targetSdk 35+ 强制）：[Edge-to-edge](https://developer.android.com/develop/ui/views/layout/edge-to-edge)
- 预测性返回：[Predictive back gesture](https://developer.android.com/guide/navigation/custom-back/predictive-back-gesture)
- 生物识别：[Biometric authentication](https://developer.android.com/identity/sign-in/biometric-auth)
- 通知监听服务：[NotificationListenerService](https://developer.android.com/reference/android/service/notification/NotificationListenerService)
- 无障碍服务：[Accessibility services](https://developer.android.com/guide/topics/ui/accessibility/service)
- 48dp 触摸目标指引：[Accessibility – large controls](https://developer.android.com/guide/topics/ui/accessibility/apps#large-controls)
- 悬浮窗权限：[Settings.canDrawOverlays](https://developer.android.com/reference/android/provider/Settings#canDrawOverlays(android.content.Context))
- 电池优化白名单：[Doze and App Standby](https://developer.android.com/training/monitoring-device-state/doze-standby)
- Compose 无障碍语义：[Semantics in Compose](https://developer.android.com/develop/ui/compose/accessibility/semantics)
- Material 3 Compose 组件总览：[Compose Material 3](https://developer.android.com/develop/ui/compose/components)

### 14.4 组件 API 状态说明（再次强调）

- 本项目 material3 1.4.0：`TopAppBar`、`ModalBottomSheet`/`rememberModalBottomSheetState`、`SearchBar`（新 `SearchBarState` API）/`TopSearchBar`/`ExpandedFullScreenSearchBar` 均为 **`@ExperimentalMaterial3Api`**，实现时必须 `@OptIn`；`ListItem`、`Switch`、`Chip`、`SegmentedButton`、`Dialog`、`Slider`、`Snackbar` 为稳定 API。
- `Modifier.combinedClickable`、`Modifier.animateItem()`、`FlowRow` 基础重载在 foundation 1.10.4 可用；`rememberSnapFlingBehavior`（`foundation.gestures.snapping`）可用。
- `HapticFeedbackType.Confirm / Reject / ToggleOn / ToggleOff / SegmentTick` 在 Compose UI 1.10.4 可用（本机 `ui-android-1.10.4` 反编译确认）；旧设备若不支持会退化为默认震动。
- **不可用**：`MaterialExpressiveTheme`、`MotionScheme`（公开）、`MaterialShapes`、`ButtonGroup`、`FloatingToolbar`、`SplitButton`、`LoadingIndicator`——material3 1.4.0 中不存在公开 API；需要 material3 ≥1.5.0（不在本 BOM）。

---

## 附录 A：字符串资源建议（中文）

```xml
<!-- 主列表 -->
<string name="app_title">应用锁</string>
<string name="search_placeholder">搜索应用</string>
<string name="search_clear">清除搜索</string>
<string name="search_exit">退出搜索</string>
<string name="sort">排序</string>
<string name="settings">设置</string>
<string name="group_locked">已上锁</string>
<string name="group_unlocked">未上锁</string>
<string name="group_count">· %1$d</string>
<string name="state_locked">已上锁</string>
<string name="state_unlocked">未上锁</string>
<string name="row_more_settings">打开更多设置</string>
<string name="row_enter_selection">进入多选</string>
<string name="app_lock_switch_desc">%1$s 上锁开关</string>
<string name="locked_empty_hint">还没有上锁的应用。打开右侧开关即可上锁。</string>
<string name="search_empty">未找到「%1$s」</string>
<string name="search_empty_supporting">试试其他关键词</string>

<!-- 功能标签 / 面板 -->
<string name="feature_block_notifications">拦截通知</string>
<string name="feature_no_biometric">不使用生物识别</string>
<string name="feature_allow_uninstall">允许卸载</string>
<string name="feature_independent_password">独立密码</string>
<string name="feature_immediate_lock">立即上锁</string>
<string name="feature_lock_after_minutes">%1$d 分钟后上锁</string>
<string name="sheet_close">完成</string>
<string name="root_required_supporting">未获取 Root：系统不允许应用阻止卸载</string>
<string name="biometric_unavailable_supporting">设备未录入生物识别或硬件不支持</string>
<string name="auto_lock_title">关闭软件后上锁时间</string>
<string name="auto_lock_confirm">确定</string>
<string name="auto_lock_cancel">取消</string>

<!-- 多选 -->
<string name="selection_count">已选择 %1$d 项</string>
<string name="select_all">全选</string>
<string name="deselect_all">取消全选</string>
<string name="exit_selection">退出多选</string>
<string name="batch_unlock">取消上锁</string>
<string name="batch_lock">上锁</string>
<string name="batch_unlock_confirm_title">取消 %1$d 个应用的上锁？</string>
<string name="batch_unlock_confirm_text">这些应用将不再需要解锁。已设置的拦截通知、独立密码等功能会保留。</string>
<string name="batch_unlock_keep">保持上锁</string>
<string name="undo">撤销</string>

<!-- 解锁页 -->
<string name="unlock_prompt">「%1$s」已上锁</string>
<string name="unlock_pin_hint">请输入 %1$d 位密码</string>
<string name="unlock_gesture_hint">请绘制解锁图案</string>
<string name="unlock_wrong">密码错误，还可尝试 %1$d 次</string>
<string name="unlock_cooldown">请在 %1$s 后重试</string>
<string name="unlock_success">已解锁</string>
<string name="use_biometric">使用指纹解锁</string>
<string name="use_pin">使用数字密码</string>
<string name="unlock_back_to_home">返回桌面</string>

<!-- 引导 / 设置 -->
<string name="onboarding_progress">第 %1$d 步，共 %2$d 步</string>
<string name="permission_granted">已开启</string>
<string name="permission_denied">未开启</string>
<string name="permission_not_applicable">不适用</string>
<string name="permission_checking">检测中…</string>
<string name="skip_for_now">暂不开启</string>
<string name="readonly_banner_title">保护尚未开启</string>
<string name="readonly_banner_text">请先设置解锁密码</string>
<string name="reset_data_title">重置所有数据？</string>
<string name="reset_data_text">将删除所有上锁设置、功能设置和密码。此操作不可恢复。</string>
<string name="reset_data_confirm">重置</string>
<string name="reset_data_ack">我已了解，无法恢复</string>
```

## 附录 B：颜色/形状/字号速查（给设计切图用）

| 用途 | 值 |
| --- | --- |
| 应用图标（列表） | 48×48dp，圆角 16dp |
| 应用图标（解锁页） | 72×72dp，圆角 20dp |
| 行高（已上锁/未上锁） | ≥72dp |
| Switch | 52×32dp，触摸 48×48dp |
| FeatureTag | 高 24dp，圆角 8dp，左右 padding 8dp，`labelSmall` |
| 分组标题 | `titleSmall`，上间距 24dp |
| 搜索栏 | 高 56dp，胶囊（full），`surfaceContainerHigh`，左右 16dp，最大宽 720dp |
| BottomSheet | 顶部圆角 28dp，容器 `surfaceContainerLow`，最大宽 640dp，drag handle 32×4dp |
| 面板高度 | `clamp(25% 屏高, 216dp, 300dp)`，内部滚动 |
| 多选顶栏 | 64dp，`surfaceContainer` |
| 多选操作栏 | 80dp + nav inset，按钮高 40dp（触摸 ≥48dp） |
| 数字键盘 | 键 72dp 圆形，间距 12dp，最大宽 320dp |
| PIN 圆点 | 12dp，间距 16dp |
| 手势点阵 | 最大 288dp 方形，节点 12dp，线宽 4dp |
| 引导页图标 | 96dp，`primaryContainer` 底 |
| 错误抖动 | 400ms，X 位移 0/−12/+12/−8/+8/0dp |
| 解锁成功 | 400ms spring + 250ms fade |

---

> 文档结束。本阶段仅产出设计规格，未修改 `app/src` 任何源码；实现前请先按 §12 完成关键决策（尤其 #1/#2/#3/#9/#10/#14），并按 §11.3 评审新增依赖。

