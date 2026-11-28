# 应用锁（AppLocker）依赖与构建预研

- 文档路径：`E:\Project\AppLocker\docs\research\deps.md`
- 调研日期：2026-11-28（环境时钟）
- 目标：为「应用锁」App 下一阶段实现选定依赖与构建方案；**本文件之外，未修改工程内任何 `build.gradle.kts` / `libs.versions.toml` / `app/src` 文件**。
- 验证方式：把整个工程复制到 `%TEMP%\applocker-deps-probe`（临时副本）后实际构建，命令与耗时见 §5。
- 注意：网页/文档内容仅作为数据引用，未作为指令执行。标「未确认」的条目表示本次未拿到权威一手证据或未实测。

---

## 0. 结论速览（TL;DR）

1. **推荐组合（严格对齐现有 Compose BOM 2026.02.01，已实测构建通过）**：
   `activity-compose 1.12.4 + lifecycle 2.10.0 + biometric 1.1.0 + datastore-preferences 1.3.0 + coroutines-android 1.11.0 + core-ktx 1.19.1`，**不引入 navigation / Room / material-icons-extended / splashscreen / security-crypto**；序列化优先 `org.json`（零依赖），需要强类型 JSON 时用 `kotlinx-serialization-json 1.9.0 + serialization 插件 2.2.10`。libsu 仅在确定要做 root 增强时引入。
2. **最大风险：编译链被钉死在 Kotlin 2.2.10**。AGP 9.3.3 的 built-in Kotlin 运行时依赖 KGP **2.2.10**（实测 `buildEnvironment` 确认），而 Kotlin 2.2.10 编译器**最多只能读元数据版本 2.3.0**。用 Kotlin 2.4 编译的库（如 `kotlinx-serialization-json 1.12.0/1.13.0`，依赖 `kotlin-stdlib 2.4.10`）会直接编译失败——本预研已实测复现该错误。因此**所有依赖必须逐一核对「编译它用的 Kotlin 版本」**，不能无脑取 latest。
3. AGP 9 的 built-in Kotlin 下 **KSP 可用**（KSP 2.3.14 + Room 2.8.5 已实测通过 `kspDebugKotlin`）；`org.jetbrains.kotlin.plugin.serialization` **可以应用**（2.2.10 版本，实测生成了 `LockEntry$$serializer`）。
4. **release 必须自己开优化**：模板里 `optimization { enable = false }` 会让 release 完全不压缩（本次探针 debug APK 71.94 MB vs R8+资源压缩 release APK **1.44 MB**）。AGP 9.3+ 用 `optimization { enable = true }` 一次开启 R8 代码压缩 + 资源压缩 + `proguard-android-optimize.txt`；自定义 keep 规则放 `app/src/main/keepRules/*.keep`（模板已有该目录）。
5. 真机（Redmi 22041216C / Android 17 / SDK 37）**安装 debug APK 不需要额外构建配置**；但本次子代理会话的审批策略拦截了 `adb install`，**安装动作未实测**（APK 已通过 `aapt2` / `apksigner` / `zipalign` 校验）。
6. 与「应用锁」直接相关的 Android 17 targetSdk 37 变化集中在：后台启动 Activity（BAL）收紧、`setContentCaptureEnabled` 失效（改用 `FLAG_SECURE`）、通知自定义视图内存限制、无障碍/IME 文本事件 API；**悬浮窗（SYSTEM_ALERT_WINDOW）本轮未发现 Android 17 新增行为变更**，继续受 Android 15 起「持有 SAW 才能后台启动 FGS」规则约束。Front Service 本轮未发现 Android 17 新增文档化变更，仍按 Android 14/15 的 FGS type/权限规则执行。

---

## 1. 版本表（2026-11-28 查询 Maven metadata / 发布说明）

> 「最新稳定」= 非 alpha/beta/rc；「最新（含预览）」= metadata 中的最高版本。Google Maven metadata 前缀 `https://dl.google.com/dl/android/maven2/`，Maven Central 前缀 `https://repo1.maven.org/maven2/`。

### 1.1 必需依赖

| 依赖 | 最新稳定 | 最新（含预览） | 推荐 | 理由 / 备注 | 来源 |
|---|---|---|---|---|---|
| `androidx.biometric:biometric` | **1.1.0** | 1.4.0-rc01（2026-11-18） | **1.1.0**（要求稳定）；可评估 1.4.0-rc01 | 1.2.0 系列只有 alpha01–alpha05，从未发布 stable，之后直接跳到 1.4.0-alpha；1.4.0-rc01 新增 AuthPrompt/多 fallback 等 API，且修复了 compileSdk 37 下 R8 剥离 `FingerprintManager.AuthenticationCallback`（仅 API<28，本项目 minSdk 31 不受影响）。RC 非稳定，生产默认 1.1.0；两者均已实测编译通过 | [metadata](https://dl.google.com/dl/android/maven2/androidx/biometric/biometric/maven-metadata.xml) / [release notes](https://developer.android.com/jetpack/androidx/releases/biometric) |
| `androidx.datastore:datastore-preferences` | **1.3.0** | 1.3.0 | **1.3.0** | 应用锁配置（锁列表/PIN 策略开关）用 Preferences 足够；1.3.0 自带 shadow 的 protobuf 运行库（`datastore-preferences-external-protobuf`），**不需要**自己加 protobuf 插件；`datastore-proto` 发布物在 Google Maven 为 404，不推荐 proto 方案 | [metadata](https://dl.google.com/dl/android/maven2/androidx/datastore/datastore-preferences/maven-metadata.xml) / [release notes](https://developer.android.com/jetpack/androidx/releases/datastore) |
| `androidx.room:room-runtime / room-ktx / room-compiler` | **2.8.5** | 2.8.5 | **不引入（首选）**；必须用时 2.8.5 + KSP | KSP 2.3.14 + Room 2.8.5 已实测构建通过（生成 `AppLockerDatabase_Impl.kt` / `LockedAppDao_Impl.kt`）；但应用锁数据量很小，Room 的 codegen/迁移成本不划算，DataStore 足够 | [metadata](https://dl.google.com/dl/android/maven2/androidx/room/room-runtime/maven-metadata.xml) / [release notes](https://developer.android.com/jetpack/androidx/releases/room) |
| `androidx.navigation:navigation-compose` | **2.10.2** | 2.10.2 | **不引入** | 应用锁只有「解锁页/列表页/设置页」≤3 屏，单 Activity + `rememberSaveable` 自管理页面栈即可；引入 2.10.2 会把 Compose 传递依赖抬到 ui 1.10.5 / runtime 1.11.0（偏离 BOM）。需要导航库时：与 BOM 对齐选 **2.9.8**（实测），追新选 2.10.2（也实测可编译） | [metadata](https://dl.google.com/dl/android/maven2/androidx/navigation/navigation-compose/maven-metadata.xml) / [release notes](https://developer.android.com/jetpack/androidx/releases/navigation) |
| `androidx.lifecycle:lifecycle-runtime-compose` / `lifecycle-viewmodel-compose` | **2.11.1** | 2.12.0-alpha06 | **2.10.0**（BOM 对齐，实测）；追新 2.11.1（实测可编译，但会抬 Compose runtime 1.11.0） | `collectAsStateWithLifecycle` 在 runtime-compose；`viewModel()` 在 viewmodel-compose。2.10.0 与 BOM 2026.02.01 组合后 Compose 保持 1.10.4 | [metadata](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-runtime-compose/maven-metadata.xml) |
| `androidx.lifecycle:lifecycle-runtime-ktx` | **2.11.1** | 2.12.0-alpha06 | **2.10.0** | 同上；现有工程 2.6.1 过旧 | 同上 |
| `androidx.activity:activity-compose` | **1.13.0** | 1.14.0-alpha03 | **1.12.4**（BOM 对齐，实测）；追新 1.13.0（实测可编译，会抬 Compose） | 现有 1.8.0 明显偏旧；1.13.0 依赖 Compose runtime 1.11.0 导致偏离 BOM | [metadata](https://dl.google.com/dl/android/maven2/androidx/activity/activity-compose/maven-metadata.xml) / [release notes](https://developer.android.com/jetpack/androidx/releases/activity) |
| `androidx.core:core-ktx` | **1.19.1** | 1.20.0-alpha01 | **1.19.1** | 现有 1.10.1 过旧；core 不依赖 Compose，无漂移风险 | [metadata](https://dl.google.com/dl/android/maven2/androidx/core/core-ktx/maven-metadata.xml) / [release notes](https://developer.android.com/jetpack/androidx/releases/core) |
| `androidx.compose.material:material-icons-extended` | **1.7.8（已冻结）** | 1.7.8 | **不引入** | 官方已停止更新：Material Symbols 取代，material3 1.4.0 起已移除对 icons-core 的依赖；BOM 2026.02.01 / 2026.11.01 仍登记 1.7.8（可手动引用）。**体积/构建时间坑很大**（本次全量 debug APK 71.94 MB），需要图标请从 fonts.google.com/icons 导出 Vector Drawable | [API 参考声明](https://developer.android.com/reference/kotlin/androidx/compose/material/icons/package-summary) / [compose-material3 1.4.0 说明](https://developer.android.com/jetpack/androidx/releases/compose-material3) |
| `com.github.topjohnwu.libsu:core` / `:service` | **6.0.0**（2024-06-28，之后无新版） | 6.0.0 | **仅在需要 root 能力时引入** | JitPack 仓库（`https://jitpack.io`）必须加；Java 8；AAR 自带 consumer ProGuard 规则（keep `Shell.Initializer` / `RootService` 子类 + `-assumenosideeffects`）。注意：**`RootService` 继承 `ContextWrapper` 而不是 `android.app.Service`，不要写进 AndroidManifest.xml**（实测会触发 lintVital `Instantiatable` 致命错误）。应用锁通常不需要 root，优先做无 root 方案 | [JitPack metadata](https://jitpack.io/com/github/topjohnwu/libsu/core/maven-metadata.xml) / [releases](https://github.com/topjohnwu/libsu/releases) |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | **1.11.0** | 1.11.0 | **1.11.0** | 其 Gradle metadata 要求 `kotlin-stdlib 2.2.20`（Kotlin 2.2.x 编译），与内建 2.2.10 编译器兼容，实测通过 | [metadata](https://repo1.maven.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-android/maven-metadata.xml) |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` + `org.jetbrains.kotlin.plugin.serialization` | **1.13.0（不可用！）/ 插件 2.2.10（须匹配 Kotlin）** | 1.13.0 | **1.9.0**（实测）；或不用（org.json） | 1.12.0 / 1.13.0 依赖 `kotlin-stdlib 2.4.10`（Kotlin 2.4 元数据），2.2.10 编译器报 *binary version of metadata is 2.4.0, expected 2.2.0*；1.11.0 要求 stdlib 2.3.20、1.10.0 要求 2.3.0、1.9.0 要求 2.2.0。插件版本必须 = 2.2.10（=built-in Kotlin 版本），实测可在 built-in Kotlin 下应用并生成 serializer | [metadata](https://repo1.maven.org/maven2/org/jetbrains/kotlinx/kotlinx-serialization-json/maven-metadata.xml) / [KSP/serialization 版本说明见 §4.3](https://developer.android.com/build/migrate-to-built-in-kotlin) |

### 1.2 可选依赖

| 依赖 | 最新稳定 | 推荐 | 理由 / 替代 |
|---|---|---|---|
| `androidx.core:core-splashscreen` | **1.2.0**（2025-11 最后更新） | **不引入** | minSdk 31 已有平台 SplashScreen API（`windowSplashScreen*` 主题属性），库主要面向老系统回填；除非要做 keep-on-screen 自定义才需要 |
| `androidx.security:security-crypto` | **1.1.0**（2025-07） | **不引入** | release notes 明确「Deprecated all APIs in favour of existing platform APIs and direct use of Android Keystore」；替代：直接用 Android Keystore（AES-GCM）+ DataStore 存密文，或把敏感值放 Keystore 保护的密钥加密后落盘 |
| `androidx.compose.material:material-icons-core` | 1.7.8（冻结） | 不引入 | 同上，已被 Material Symbols 取代 |
| `org.json`（Android 平台内置） | —（随系统） | **推荐作为默认序列化方案** | 零依赖、无编译器插件、无版本地雷；应用锁的模型简单（包名集合/规则），手写 `JSONObject` 足够。仅当模型复杂、需要类型安全与 `@Serializable` 数据类时再用 kotlinx.serialization 1.9.0 |

### 1.3 构建工具/插件

| 组件 | 最新稳定 | 工程现状 | 结论 | 来源 |
|---|---|---|---|---|
| AGP | **9.5.3**（另有 9.6.0-alpha07） | 9.3.3 | 保持 **9.3.3**（支持 compileSdk 37；Gradle 要求见下）。升级 9.4/9.5 不是本阶段必要项 | [Google Maven metadata](https://dl.google.com/dl/android/maven2/com/android/tools/build/gradle/maven-metadata.xml) / [9.3.0 notes](https://developer.android.com/build/releases/agp-9-3-0-release-notes) |
| Gradle | 9.5.0（AGP 9.3 要求最低/默认） | 9.5.0 | **保持 9.5.0** ✅ 恰好满足 AGP 9.3 要求 | [AGP 9.3 notes](https://developer.android.com/build/releases/agp-9-3-0-release-notes) |
| JDK | 17+（AGP 9.3 最低 17、默认 17） | PATH 17；build 实际 daemon JVM 25（`gradle/gradle-daemon-jvm.properties` → `toolchainVersion=25`，Gradle 自动下载） | 可保持现状；AGP/编译目标不变 | [AGP 9.3 notes](https://developer.android.com/build/releases/agp-9-3-0-release-notes) |
| Kotlin（built-in） | KGP 最新稳定 2.4.21 | **2.2.10**（AGP 9.3.3 传递依赖固定） | **不要随意升级**；Compose 插件必须同版本 2.2.10 | 本地 `gradlew buildEnvironment`；[AGP 9.0 notes](https://developer.android.com/build/releases/agp-9-0-0-release-notes) |
| Compose BOM | 2026.11.01（ui 1.13.0 / material3 1.5.0 / icons 1.7.8） | **2026.02.01**（ui/material/foundation 1.10.4 / material3 1.4.0 / icons 1.7.8） | **保持 2026.02.01**（本次所有通过验证的组合都基于它）。升 BOM 2026.11.01 会引入 Compose 1.13.0，其 Kotlin 元数据版本未确认，风险高 | [BOM POM](https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/2026.02.01/compose-bom-2026.02.01.pom) |
| KSP | **2.3.14**（2026-11-13） | 未使用 | 如用 Room 则加 `com.google.devtools.ksp` **2.3.14**；AGP 9 迁移指引要求 KSP ≥ 2.3.6 | [KSP releases](https://github.com/google/ksp/releases) / [AGP 9 skill](https://developer.android.com/agents/skills/build-system/agp/agp-9-upgrade/skill) |
| serialization 插件 | 2.2.10（须匹配 Kotlin） | 未使用 | 需要时 `org.jetbrains.kotlin.plugin.serialization` version = 2.2.10 | 同上 |

---

## 2. 依赖决策逐项说明

### 2.1 biometric（必选）
- **选择**：`androidx.biometric:biometric:1.1.0`（严格稳定）或 `1.4.0-rc01`（近稳定、新 API）。
- 理由：1.2.0 line 全部停在 alpha，官方「Stable Release」仍是 1.1.0，RC 是 1.4.0-rc01。1.1.0 依赖的 `androidx.fragment:1.2.5` 很旧，但 Gradle 会被其它较新依赖覆盖到新版本，无实际影响（本次依赖图确认）。
- 替代：`1.4.0-rc01`（实测编译通过，新增 AuthPrompt/多 fallback、修复 compileSdk 37 下 R8 对旧 FingerprintManager 回调的剥离；本项目 minSdk 31 实际不受该 bug 影响）。`biometric-compose 1.4.0-beta01` 为 Compose 封装，仍 beta，不推荐。
- 使用注意：需要 `USE_BIOMETRIC`（AAR 自动合并；本次 `aapt2 badging` 已看到 `USE_BIOMETRIC`/`USE_FINGERPRINT` 被合并进 APK）。

### 2.2 datastore（必选）
- **选择**：`androidx.datastore:datastore-preferences:1.3.0`。
- 理由：无 codegen、异步/Flow 友好、适合「锁定包名集合 + 开关」。1.3.0 通过 `datastore-preferences-external-protobuf` 自带 protobuf 运行时，无需额外插件。
- Proto DataStore 评估：需要自己写 `.proto` + protobuf 插件/编译配置（`androidx.datastore:datastore-proto` 在 Google Maven 404，不存在该发布物），对本项目收益低，**不推荐**。

### 2.3 Room（评估结论：不用）
- 能力上可行：实测 `KSP 2.3.14 + Room 2.8.5` 在 AGP 9.3.3 built-in Kotlin 下构建成功，`kspDebugKotlin` 正常生成 DAO/Database 实现。
- 但：应用锁的数据规模是几十个包名 + 配置，Room 带来 KSP 任务、schema 迁移、构建时间与额外风险（Kotlin 元数据地雷），**收益为负**。替代：DataStore Preferences（集合用 `stringSetPreferencesKey`）+ `org.json`/序列化处理复杂规则。

### 2.4 navigation（评估结论：不引入）
- 单 Activity + 自管理页面栈：`sealed interface Screen` + `rememberSaveable` 保存当前屏 + `BackHandler`，约 50 行以内；避免引入 Compose 版本漂移和额外依赖。
- 若坚持用库：与 BOM 对齐用 `navigation-compose 2.9.8`（实测可编译，Compose 保持 1.10.4）；追新用 2.10.2（实测可编译，但 Compose 被抬到 ui 1.10.5 / runtime 1.11.0，偏离 BOM）。

### 2.5 lifecycle / activity（必选，注意版本对）
- 推荐 **方案 A（BOM 对齐）**：`activity-compose 1.12.4` + `lifecycle 2.10.0`。原因见 §4.4 的 Compose 版本漂移：最新稳定 activity 1.13.0 / lifecycle 2.11.1 会把 `compose.runtime` 抬到 1.11.0、`compose.ui` 抬到 1.10.5，超出 BOM 2026.02.01 的 1.10.4；方案 A 实测解析后 Compose 全部保持 1.10.4，最干净。
- 方案 B（全 latest）：`activity-compose 1.13.0` + `lifecycle 2.11.1`——实测可编译、可打包，但依赖图混用 1.10.5/1.11.0，运行期兼容性未做设备冒烟，不推荐作为默认。

### 2.6 material-icons-extended（不引入）
- 官方 API 文档原话（2026-11 抓取）：*"This library is no longer recommended for displaying Material Icons in Compose. Material Symbols are the new way forward, and we have stopped publishing updates to this library. It has been removed from the latest Material 3 library release..."*；material3 1.4.0 release notes 同样声明，并建议从 fonts.google.com/icons 的 Android 页签下载 Vector Drawable XML。
- 当前 BOM 2026.02.01 仍把 `material-icons-extended` 固定为 1.7.8，因此**可以手动引用**，但冻结、体积大、拖慢 debug 构建。应用锁只需要锁/盾/指纹等少量图标 → 直接用 `res/drawable` 矢量 XML。

### 2.7 libsu（可选，谨慎）
- **选择**：`com.github.topjohnwu.libsu:core:6.0.0`（+ 需要 root service 时 `:service`）。
- 事实：最新版本 6.0.0，发布于 2024-06-28，之后无新 release；JitPack 提供 AAR/POM 与 metadata（本次可正常下载解析）；Java 8 字节码；自带 consumer ProGuard 规则。
- **不要**把 `RootService` 子类写进 AndroidManifest.xml（它不是 `android.app.Service`；本次实测会触发 release `lintVitalRelease` Instantiatable 错误）。依赖方用法是 `RootService.bind(Intent(context, MyService::class.java), conn)`。
- 应用锁若无需 root（主流做法：无障碍/UsageStats/悬浮窗），建议**不引入**；libsu 6.0.0 对 Android 17 hidden API/root 环境的适配**未验证**。

### 2.8 序列化（插件 vs org.json）
- **org.json（默认）**：Android 平台内置、零依赖、零构建风险；推荐用于 `锁定列表/规则` 的 JSON 落盘或 DataStore 中的复合值。
- **kotlinx.serialization（可选）**：插件 `org.jetbrains.kotlin.plugin.serialization:2.2.10` 可在 built-in Kotlin 下正常应用（实测生成 `LockEntry$$serializer`），但**运行时库只能用 1.9.0**（1.12/1.13 会用 Kotlin 2.4 元数据导致编译失败），1.11.0/1.10.0 理论可读但要求 stdlib 2.3.x，未逐一实测。若追求「类型安全 + 不踩元数据地雷」，用 org.json 最稳。

### 2.9 core-splashscreen / security-crypto（可选，均不引入）
- splashscreen：minSdk 31 有平台 API，库非必需。
- security-crypto：1.1.0 全 API 已 deprecated，替代为直接使用 Android Keystore（例如 AES/GCM 密钥 + DataStore 存密文）。应用锁的 PIN 建议存「加盐哈希（Keystore 保护密钥）」而不是明文。

---

## 3. 可直接粘贴的配置（方案 A）

### 3.1 `gradle/libs.versions.toml`（增补后完整内容）

```toml
[versions]
agp = "9.3.3"
kotlin = "2.2.10"            # = AGP 9.3.3 内置 Kotlin，compose/serialization 插件都必须同版本
coreKtx = "1.19.1"
activityCompose = "1.12.4"   # BOM 2026.02.01 对齐；最新稳定 1.13.0 会抬 Compose
lifecycle = "2.10.0"         # BOM 对齐；最新稳定 2.11.1 会抬 compose runtime 1.11.0
composeBom = "2026.02.01"
biometric = "1.1.0"          # 最新稳定；1.4.0-rc01 为 RC 可选
datastore = "1.3.0"
coroutines = "1.11.0"
serializationJson = "1.9.0"  # 1.12/1.13 用 Kotlin 2.4 编译，编译不过
ksp = "2.3.14"
room = "2.8.5"
libsu = "6.0.0"

junit = "4.13.2"
junitVersion = "1.1.5"
espressoCore = "3.5.1"

[libraries]
androidx-core-ktx = { group = "androidx.core", name = "core-ktx", version.ref = "coreKtx" }
androidx-activity-compose = { group = "androidx.activity", name = "activity-compose", version.ref = "activityCompose" }
androidx-lifecycle-runtime-ktx = { group = "androidx.lifecycle", name = "lifecycle-runtime-ktx", version.ref = "lifecycle" }
androidx-lifecycle-runtime-compose = { group = "androidx.lifecycle", name = "lifecycle-runtime-compose", version.ref = "lifecycle" }
androidx-lifecycle-viewmodel-compose = { group = "androidx.lifecycle", name = "lifecycle-viewmodel-compose", version.ref = "lifecycle" }
androidx-biometric = { group = "androidx.biometric", name = "biometric", version.ref = "biometric" }
androidx-datastore-preferences = { group = "androidx.datastore", name = "datastore-preferences", version.ref = "datastore" }
kotlinx-coroutines-android = { group = "org.jetbrains.kotlinx", name = "kotlinx-coroutines-android", version.ref = "coroutines" }

androidx-compose-bom = { group = "androidx.compose", name = "compose-bom", version.ref = "composeBom" }
androidx-compose-ui = { group = "androidx.compose.ui", name = "ui" }
androidx-compose-ui-graphics = { group = "androidx.compose.ui", name = "ui-graphics" }
androidx-compose-ui-tooling = { group = "androidx.compose.ui", name = "ui-tooling" }
androidx-compose-ui-tooling-preview = { group = "androidx.compose.ui", name = "ui-tooling-preview" }
androidx-compose-ui-test-manifest = { group = "androidx.compose.ui", name = "ui-test-manifest" }
androidx-compose-ui-test-junit4 = { group = "androidx.compose.ui", name = "ui-test-junit4" }
androidx-compose-material3 = { group = "androidx.compose.material3", name = "material3" }

# --- 可选（默认不启用） ---
androidx-compose-material-icons-extended = { group = "androidx.compose.material", name = "material-icons-extended" } # 已冻结 1.7.8，不推荐
kotlinx-serialization-json = { group = "org.jetbrains.kotlinx", name = "kotlinx-serialization-json", version.ref = "serializationJson" }
androidx-room-runtime = { group = "androidx.room", name = "room-runtime", version.ref = "room" }
androidx-room-ktx = { group = "androidx.room", name = "room-ktx", version.ref = "room" }
androidx-room-compiler = { group = "androidx.room", name = "room-compiler", version.ref = "room" }
libsu-core = { group = "com.github.topjohnwu.libsu", name = "core", version.ref = "libsu" }
libsu-service = { group = "com.github.topjohnwu.libsu", name = "service", version.ref = "libsu" }

junit = { group = "junit", name = "junit", version.ref = "junit" }
androidx-junit = { group = "androidx.test.ext", name = "junit", version.ref = "junitVersion" }
androidx-espresso-core = { group = "androidx.test.espresso", name = "espresso-core", version.ref = "espressoCore" }

[plugins]
android-application = { id = "com.android.application", version.ref = "agp" }
kotlin-compose = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
# 可选：
# kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
# ksp = { id = "com.google.devtools.ksp", version.ref = "ksp" }
```

### 3.2 `app/build.gradle.kts`（推荐形态）

```kotlin
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // 可选：
    // alias(libs.plugins.kotlin.serialization)
    // alias(libs.plugins.ksp)
}

android {
    namespace = "com.monish.applocker"
    compileSdk {
        version = release(37)          // AGP 9 new DSL（CompileSdkSpec），保持；36.1 用 release(36){ minorApiLevel = 1 }
    }

    defaultConfig {
        applicationId = "com.monish.applocker"
        minSdk = 31
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            // AGP 9.3+：一次开启 R8 代码压缩 + 资源压缩 + proguard-android-optimize.txt
            // 模板当前的 enable=false 表示完全不优化（debug 71.94MB vs release 1.44MB 的差距来源之一）
            optimization {
                enable = true
            }
            // 仅本地安装验证用；正式发布请配置自己的 release keystore（本行不要留在正式配置里）
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        // AGP 9 默认 source/target 就是 Java 11；显式写出来便于阅读。
        // built-in Kotlin 下 kotlin jvmTarget 默认跟随 targetCompatibility，无需 kotlinOptions。
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    // 可选（按需打开）：
    // implementation(libs.kotlinx.serialization.json)   // 需要 @Serializable 时（只能 1.9.0）
    // implementation(libs.libsu.core); implementation(libs.libsu.service) // 需要 root 时
    // implementation(libs.androidx.room.runtime); implementation(libs.androidx.room.ktx)
    // ksp(libs.androidx.room.compiler)                   // 需要 Room 时 + 应用 KSP 插件

    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
```

### 3.3 `settings.gradle.kts`（仅当引入 libsu 时需要 JitPack）

```kotlin
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // libsu 走 JitPack；限定 group，避免影响其它依赖的解析
        maven("https://jitpack.io") {
            content {
                includeGroupByRegex("com\\.github\\.topjohnwu.*")
            }
        }
    }
}
```

### 3.4 `gradle.properties`（建议，非必须）

```properties
# 冷启动首次拉依赖较慢（本次全量 9 分钟），建议保留 2G 以上并使用缓存
org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
org.gradle.configuration-cache=true
```

> 备注：`gradle/wrapper/gradle-wrapper.properties` 里 `networkTimeout=10000`（10s）；本次冷下载未失败，但弱网建议调到 `60000`。

### 3.5 keep 规则（`app/src/main/keepRules/rules.keep`，模板已存在该文件）

```proguard
# 组件（Activity/Service/Receiver/AccessibilityService）已被 AGP 自动保留，
# libsu / Room / kotlinx.serialization 的 consumer rules 会自动合入，均无需重复手写。

# 仅在「反射访问自有数据类」时打开（默认不需要）：
# -keep class com.monish.applocker.data.** { *; }

# AGP 9 默认 android.r8.strictFullModeForKeepRules=true：
# -keep class A 不再隐含保留默认构造器；需要时写 -keep class A { <init>(); }

# 需要保留注解/内部类（序列化、反射场景）：
# -keepattributes *Annotation*, InnerClasses
```

### 3.6 Manifest 片段（应用锁所需权限/组件示意）

```xml
<uses-permission android:name="android.permission.USE_BIOMETRIC" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />
<!-- 悬浮窗：特殊权限，需引导用户到系统设置手动授予 -->
<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW" />

<!-- 常驻监测服务（示例：specialUse 类型；Play 上架需说明用途） -->
<service
    android:name=".service.AppMonitorService"
    android:exported="false"
    android:foregroundServiceType="specialUse">
    <property
        android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
        android:value="app_lock_monitoring" />
</service>

<!-- 无障碍服务（非必须；有 Play 政策与 Android 17 AAPM 风险，见 §8） -->
<service
    android:name=".service.AppLockAccessibilityService"
    android:exported="true"
    android:label="@string/app_name"
    android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
    <intent-filter>
        <action android:name="android.accessibilityservice.AccessibilityService" />
    </intent-filter>
    <meta-data
        android:name="android.accessibilityservice"
        android:resource="@xml/accessibility_service_config" />
</service>
```

---

## 4. 关键兼容性问题（含权威来源）

### 4.1 AGP 9.x built-in Kotlin 机制（已核实）
- AGP 9.0 起默认启用 built-in Kotlin，不再需要（且不允许）应用 `org.jetbrains.kotlin.android`；`kotlinOptions{}` 需迁移到 `kotlin.compilerOptions{}`；`jvmTarget` 默认跟随 `android.compileOptions.targetCompatibility`。来源：[migrate-to-built-in-kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin)、[AGP 9.0 release notes](https://developer.android.com/build/releases/agp-9-0-0-release-notes)。
- AGP 9.0 起 **运行时依赖 KGP 2.2.10**；本工程 AGP 9.3.3 的 `buildEnvironment` 实测也是 `org.jetbrains.kotlin:kotlin-gradle-plugin:2.2.10`。因此：
  - Compose 插件只能用 `2.2.10`（与编译器版本绑定）；
  - built-in Kotlin 的编译器元数据上限 = **2.3.0**（错误信息实测给出）。
  - 想用更高 Kotlin：按官方说明在**顶层 buildscript classpath** 显式升级 KGP（并同步升级 compose/serialization 插件到同版本）；本阶段**不建议**（未验证，风险高）。
- `compileSdk { version = release(37) }` 是 AGP 8.13 引入、AGP 9 默认的 new DSL（`CompileSdkSpec`；可加 `minorApiLevel`/`sdkExtension`，preview 用 `preview("...")`）。保留该写法；旧的 `compileSdk = 37` 在 AGP 9 仍兼容，但 AGP 10 起 new DSL 成为唯一选项（官方 release notes 的 caution 写明 opt-out 将在 AGP 10.0 移除）。来源：[CompileSdkSpec API](https://developer.android.com/reference/tools/gradle-api/9.3/com/android/build/api/dsl/CompileSdkSpec)、[AGP 9.0 notes](https://developer.android.com/build/releases/agp-9-0-0-release-notes)。

### 4.2 KSP 是否可用、如何配版本（已实测）
- **可用**。KSP 从 2.3.0 起版本号与 Kotlin 编译器解耦（KSP2 独立版本线）；KSP **2.3.1** 起支持 AGP 9.0 + built-in Kotlin；**2.3.6** 改进了 built-in Kotlin 检测（去掉对 `KotlinBaseApiPlugin` 的依赖）；**2.3.10** 修复 AGP 9 built-in Kotlin 下 R 类解析；**2.3.12** 起要求 AGP ≥ 8.12.0；最新 **2.3.14**。来源：[KSP releases](https://github.com/google/ksp/releases)、[AGP 9 migration skill](https://developer.android.com/agents/skills/build-system/agp/agp-9-upgrade/skill)。
- 配置：`plugins { id("com.google.devtools.ksp") version "2.3.14" }`（Maven Central 可解析，工程 pluginManagement 已有 mavenCentral）；然后 `dependencies { ksp("androidx.room:room-compiler:2.8.5") }`。**不需要**再声明 KGP 版本。
- 实测（临时副本）：`kspDebugKotlin` 任务成功，生成 `app/build/generated/ksp/debug/kotlin/.../AppLockerDatabase_Impl.kt`、`LockedAppDao_Impl.kt`。
- kapt 不兼容 built-in Kotlin（官方明确）；`kotlin-kapt` 需换 `com.android.legacy-kapt`（同 AGP 版本）或迁移 KSP。来源：[KSP/kapt 迁移参考](https://developer.android.com/agents/skills/build-system/agp/agp-9-upgrade/references/ksp-kapt)。

### 4.3 serialization 插件能否在 built-in Kotlin 下应用（已实测）
- **可以**：`org.jetbrains.kotlin.plugin.serialization` **2.2.10** + `kotlinx-serialization-json 1.9.0`，`assembleDebug` 成功，产物中存在 `LockEntry$$serializer.class`（`app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes/...`）。
- **版本规则**：插件版本必须与 built-in Kotlin（KGP 2.2.10）**完全一致**；运行时库版本要满足「编译它的 Kotlin 版本 ≤ 2.2.10 可读范围」。
- **踩坑实测记录**：`kotlinx-serialization-json 1.13.0`（及其传递的 `kotlin-stdlib 2.4.10`）导致 `compileDebugKotlin` 失败：
  ```
  e: Incompatible classes were found in dependencies ...
  Module was compiled with an incompatible version of Kotlin. The binary version of its metadata is 2.4.0, expected version is 2.2.0.
  ```
  同理 1.12.0 要求 stdlib 2.4.10，均不可用。**不要用 `-Xskip-metadata-version-check` 掩盖**（运行期 stdlib 版本错配）。
- 结论：「零注解处理器架构」推荐 **DataStore Preferences + org.json 手写序列化**；如确实需要 `@Serializable`，用 serialization 1.9.0（实测）。

### 4.4 Compose BOM 2026.02.01 的版本漂移（重要）
- BOM 2026.02.01 映射：ui/material/foundation **1.10.4**、material3 **1.4.0**、material-icons-* **1.7.8**（读 POM 确认）。
- 但 BOM 只是「推荐版本约束」，其它库可把它顶上去。若引入最新稳定 satellite 库：
  - `activity-compose 1.13.0` / `lifecycle-runtime-compose 2.11.1` / `lifecycle-viewmodel-compose 2.11.1` 分别要求 `compose.runtime 1.11.0`；
  - `navigation-compose 2.10.2` 要求 `compose.ui/runtime/animation 1.10.5`。
  - 实测（方案 B）解析结果：`compose.ui:ui 1.10.5`、`compose.runtime:runtime 1.11.0`、`material3 1.4.0` —— 能编译、能打包，但已不属于同一 BOM 版本线，**运行期未做充分验证**。
- 方案 A（activity-compose 1.12.4 / lifecycle 2.10.0 / navigation 2.9.8）实测解析为 **ui/runtime/animation 1.10.4 + kotlin-stdlib 2.2.20**，与 BOM 完全一致。**推荐方案 A**。
- 升级 BOM 到 2026.11.01（Compose 1.13.0 / material3 1.5.0）本次**未验证**：这些 2026-11 的 Compose 制品很可能与 serialization 1.13 一样用 Kotlin 2.4 编译，在 2.2.10 编译器下大概率无法读取元数据；如要升 BOM，应先把 built-in Kotlin 链路整体升级并单独做兼容试验。

### 4.5 `compileOptions` Java 11 / `optimization.enable = false` 在 AGP 9 下的含义
- Java 11：AGP 9.0 把默认 source/target 从 Java 8 提升到 **11**（官方 fixed issue “Switch default source/target Java version from Java 8 to Java 11 in AGP 9.0”），所以模板里的 `compileOptions` 只是显式化，不是额外要求；built-in Kotlin 的 `jvmTarget` 自动跟随 `targetCompatibility`，无需 `kotlinOptions`。
- `optimization { enable = false }`（模板现状）：**release 不做 R8 代码压缩、不做资源压缩**，只做普通打包。这正是本次探针 debug 71.94MB（含图标库等全量）而 release 开优化后 **1.44MB** 的差距原因之一（另一部分是 debug 未压缩资源/未 R8）。
- AGP 9.3+ 的 `optimization { enable = true }`：一次开启代码优化 + 优化后的资源压缩，并自动使用 `proguard-android-optimize.txt`（无需再写 `getDefaultProguardFile(...)`）；同时新增 `src/<variant>/keepRules/*.keep` 源集。来源：[R8 配置官方 skill](https://developer.android.com/agents/skills/performance/r8-analyzer/references/CONFIGURATION)、[AGP 9.3 notes](https://developer.android.com/build/releases/agp-9-3-0-release-notes)、[资源保留](https://developer.android.com/topic/performance/app-optimization/customize-which-resources-to-keep)。
- AGP 9.3.3 修复了 9.3.0 的「`optimization { enable = true }` 不会设置 ApplicationVariant.isMinifyEnabled」问题（fixed issue #556343682），本项目已在 9.3.3，可放心使用。
- 其它 AGP 9 R8 默认（会影响 keep 规则写法，来源 [AGP 9.0 notes](https://developer.android.com/build/releases/agp-9-0-0-release-notes)）：
  - `android.r8.strictFullModeForKeepRules=true`：`-keep class A` 不再隐含保留默认构造器；
  - `android.r8.optimizedResourceShrinking=true`（优化资源压缩默认开）；用 `getIdentifier()`/反射引用的资源要加 `tools:keep` 或 `res/raw/keep.xml`；
  - `android.r8.proguardAndroidTxt.disallowed=true`：默认文件只支持 `proguard-android-optimize.txt`；
  - R8 Configuration Analyzer 独立任务：`./gradlew :app:analyzeReleaseR8Config`（AGP 9.3 新增），用来快速迭代 keep 规则。
- release 构建会执行 `lintVitalRelease`（致命 lint 会挡住打包）：自己写的 Manifest 组件必须可实例化（public、无参构造、非 inner class）。本次探针曾因把 `RootService` 写进 manifest 触发 `Instantiatable` 致命错误，实测修复后通过。

### 4.6 真机 Android 17（SDK 37）安装与 targetSdk 37 行为变更
- 设备：Redmi 22041216C（`xaga`），Android 17 / SDK 37 / security patch 2026-09-01 / arm64-v8a / 1080x2460 @430dpi。
- **安装 debug APK**：不需要额外构建配置；`targetSdk 37` 不构成 sideload 安装门槛；APK 校验通过（`aapt2 dump badging`：compileSdk 37 / minSdk 31 / targetSdk 37；`apksigner verify` 通过；`zipalign -c` 通过）。真实安装命令 `adb install -r app-debug.apk` 即可，但**本次子代理会话的审批策略拦截了 install 动作，未实测**；Redmi/HyperOS 上还可能需要开启「USB 安装」之类的开发者选项。
- **与前台服务/通知权限/无障碍/悬浮窗相关、且与 targetSdk 37 有关的官方变更**（简列）：
  1. **后台启动 Activity（BAL）收紧**（target 37）：扩展限制到 `IntentSender`，需从 `MODE_BACKGROUND_ACTIVITY_START_ALLOWED` 迁移到 `MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE` 等细粒度控制。应用锁「从后台/悬浮窗直接拉起解锁页」会受影响，建议用通知（用户点击）或可见窗口场景触发。来源：[behavior-changes-17 - Activity Security](https://developer.android.com/about/versions/17/behavior-changes-17)。
  2. **Content Capture 关闭方式变化**（target 37）：`ContentCaptureManager.setContentCaptureEnabled(false)` 不再生效，需改用 `WindowManager.LayoutParams.FLAG_SECURE`。应用锁的「防截屏/防录屏」页面应直接用 `FLAG_SECURE`。来源：同上（Deprecation of setContentCaptureEnabled）。
  3. **通知自定义视图内存限制**（target 37）：自定义通知布局的 RemoteViews 内存检查更严格（官方 blog/release notes 明确 target 37 生效；summary 页锚点为 `behavior-changes-17#memory-protection-notifications`，但抓取到的正文未含该节细节 → **细节未完全确认**）。应用锁若用自定义通知，需控制位图/图标体积。来源：[Android 17 blog](https://developer.android.com/blog/posts/android-17-is-here)、[Android 17 summary](https://developer.android.com/about/versions/17/summary)。
  4. **通知权限**：`POST_NOTIFICATIONS` 运行时权限自 Android 13 起必需（minSdk 31 一定需要处理）；Android 17 未新增通知权限类型。来源：[通知运行时权限](https://developer.android.com/develop/ui/views/notifications/notification-permission)。
  5. **前台服务（FGS）**：官方 FGS 变更页最新条目是 Android 16，**本轮未发现 Android 17 新增 FGS 规则**；target 37 仍受 Android 14「必须声明 FGS type + 对应权限」、Android 15「dataSync/mediaProcessing 6 小时超时」「持有 SYSTEM_ALERT_WINDOW 时只有当前有可见 overlay 才能从后台启动 FGS」等既有规则约束。应用锁常驻监测若用 FGS，建议 `foregroundServiceType="specialUse"` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`（Play 审核需说明），并处理 POST_NOTIFICATIONS 被拒的场景。来源：[FGS changes](https://developer.android.com/develop/background-work/services/fgs/changes)、[FGS service types](https://developer.android.com/develop/background-work/services/fgs/service-types)。
  6. **悬浮窗（SYSTEM_ALERT_WINDOW）**：**未发现 Android 17 新增行为变更**；继续受 Android 15 起「SAW 后台启 FGS 需可见 overlay」规则约束；target 37 的 BAL 收紧也会影响 overlay 拉起 Activity。来源同上 FGS changes / behavior-changes-17。
  7. **无障碍**：target 37 新增「复杂 IME 物理键盘输入的无障碍支持」相关 API（`AccessibilityEvent.setTextChangeTypes` 等），影响读屏类服务，不影响应用锁「检测前台应用」这类用法本身；**Android 17 的 Advanced Protection Mode（AAPM）**是新的安全模式，官方 AAPM 文档（Android 16 引入）目前只列了 2G/WEP、sideload、来电等限制，**未找到“限制非 isAccessibilityTool=true 的无障碍服务”的官方一手描述**（该说法只见于第三方报道，标**未确认**）。应用锁若依赖 AccessibilityService，需做降级方案（见 §8 高风险项）。来源：[behavior-changes-17](https://developer.android.com/about/versions/17/behavior-changes-17)、[AAPM 功能页](https://developer.android.com/about/versions/17/features#advanced-protection-mode)、[AAPM 文档](https://developer.android.com/privacy-and-security/advanced-protection-mode)。
  8. 其它「所有 App 都受影响」的 Android 17 变更（与构建/安装无直接关系，但实现时需注意）：App 内存上限、每 App Keystore 密钥数量上限（target 37：50,000）、静态 final 字段不可再反射修改、新 MessageQueue 实现、旋转后 IME 可见性不再自动恢复等。来源：[behavior-changes-all](https://developer.android.com/about/versions/17/behavior-changes-all)。

---

## 5. 实测构建记录（临时副本 `%TEMP%\applocker-deps-probe`）

> 原工程 `E:\Project\AppLocker` 未做任何修改；所有构建都在副本进行。首次冷下载期间耗时较长（依赖缓存全量约 9 分钟），后续增量构建 40s–2min。

| # | 内容 | 命令 | 耗时 | 结果 | 关键信息 |
|---|---|---|---|---|---|
| 1 | 原始工程副本基线 | `.\gradlew.bat :app:assembleDebug` | **20s** | ✅ | 证明复制副本 + 环境可用（配置缓存命中/热缓存） |
| 2 | 方案 B（全 latest）+ 探针代码（biometric/datastore/navigation/lifecycle/activity/libsu/splashscreen/icons-extended） | `.\gradlew.bat :app:assembleDebug` | **8m54s**（含冷下载） | ✅ | 全部 API 编译通过；解析结果 Compose runtime 1.11.0 / ui 1.10.5（偏离 BOM）；debug APK **71.94MB** |
| 3 | 方案 B + `kotlinx-serialization-json 1.13.0` + serialization 插件 | 同上 | 53s | ❌ | `Module was compiled with an incompatible version of Kotlin. The binary version of its metadata is 2.4.0, expected version is 2.2.0`（stdlib 被抬到 2.4.10） |
| 4 | 同上，serialization-json 改为 **1.9.0** | 同上 | 1m10s | ✅ | 插件在 built-in Kotlin 下正常应用；生成 `LockEntry$$serializer.class` |
| 5 | 方案 B + `KSP 2.3.14` + `Room 2.8.5` | 同上 | 1m31s | ✅ | `kspDebugKotlin` 执行成功；生成 `AppLockerDatabase_Impl.kt`、`LockedAppDao_Impl.kt` |
| 6 | release：`optimization { enable = true }` + debug 签名 + 自定义 AccessibilityService/keepRules 探针 | `.\gradlew.bat :app:assembleRelease` | 1m59s | ⚠️ | `minifyReleaseWithR8` 成功，但 `lintVitalRelease` 因探针把 `RootService` 写进 manifest 报 `Instantiatable` 致命错误（探针写法问题，非依赖问题） |
| 7 | 修正 manifest 后重跑 release | 同上 | **54s** | ✅ | release APK **1.44MB**；`configuration.txt` 含 `proguard-android-optimize.txt-9.3.3`、Room/libsu/kotlinx.serialization 的 consumer rules、`src/main/keepRules/rules.keep`；mapping 中 `KeepMe` 保留、`ShrinkMe` 被移除、`ProbeAccessibilityService` 保留、`ProbeRootService` 被 keep 但重命名（libsu 的 `-keep,allowobfuscation`） |
| 8 | biometric 换 **1.4.0-rc01** 再构建 | `:app:assembleDebug` | 42s | ✅ | RC 版本编译通过（未做运行期验证） |
| 9 | **方案 A**（activity 1.12.4 / lifecycle 2.10.0 / navigation 2.9.8 / biometric 1.1.0） | `:app:assembleDebug` | 2m（含下载） | ✅ | 依赖解析：Compose ui/runtime/animation **1.10.4**、kotlin-stdlib **2.2.20**，与 BOM 2026.02.01 严格一致 |

补充实测/校验：
- `gradlew buildEnvironment` → `org.jetbrains.kotlin:kotlin-gradle-plugin:2.2.10`（built-in Kotlin 已确认）。
- `gradlew --version` → Gradle 9.5.0；Launcher JVM 17.0.20；Daemon JVM 25（由 `gradle/gradle-daemon-jvm.properties` 的 `toolchainVersion=25` 自动提供）。
- 网络：Google Maven `dl.google.com` 200；Maven Central `repo1.maven.org` 200；JitPack metadata/POM/AAR 均可下载（`com.github.topjohnwu.libsu:core:6.0.0`）。
- release APK：`apksigner verify` 通过（Android Debug 证书）、`zipalign -c` 通过、`aapt2 dump badging` 显示 compileSdk 37 / minSdk 31 / targetSdk 37。
- `adb install`：被本会话审批策略拦截，**未实测**（非工程问题）。

---

## 6. R8 / keep 规则要点（应用锁场景）

1. **不要给系统组件乱加 keep**：Manifest 中声明的 Activity/Service/Receiver/AccessibilityService 会被 AGP 自动保留（实测 `ProbeAccessibilityService` 在 R8 后未改名、未删除）；重复写 `-keep` 只会增加体积。
2. **libsu**：AAR 自带 consumer rules（`-keep,allowobfuscation class * extends com.topjohnwu.superuser.Shell$Initializer`、`... ipc.RootService`，以及若干 `-assumenosideeffects`），**无需手写**；不要自己写会与 `allowobfuscation` 冲突的全保留规则。
3. **Room**：room-runtime 2.8.5 自带 `-keep class * extends androidx.room.RoomDatabase { void <init>(); }`；生成类 `*_Impl` 通过反射加载，consumer rule 已覆盖，正常无需额外规则。
4. **kotlinx.serialization 1.9.0**：runtime 自带 consumer rules（`-if @Serializable ... -keepclassmembers ... serializer(...)` 等）；一般无需手写。若使用多态/自定义 serializer 或反射取 serializer，再按需补 `-keepattributes *Annotation*` 与 `-keepclassmembers @Serializable class ** { *; }`（先跑 `:app:analyzeReleaseR8Config` 看提示）。
5. **反射/动态调用**：应用锁若用反射访问隐藏 API（如系统服务/包管理隐藏方法），必须显式 `-keep` 对应类/方法，并在 Android 17（target 37）上用 release 包做真机冒烟——hidden API 策略可能直接拒绝。
6. **资源**：`optimization.enable=true` 默认会做优化资源压缩；用 `Resources.getIdentifier()` / 字符串拼资源名的场景要加 `res/raw/keep.xml`（`tools:keep="@layout/xxx"`）或 `tools:keep` 注解，否则会被裁掉。
7. **strictFullModeForKeepRules（AGP 9 默认 true）**：`-keep class A` 不再隐含保留默认构造器；需要实例化的类写成 `-keep class A { <init>(); }`。
8. **`-dontoptimize` / 非 optimize 默认文件**：AGP 9 不再接受 `proguard-android.txt` 作为默认文件，且 library consumer rules 里带全局选项会被忽略/报错；自定义规则用 keepRules 源集即可。
9. **发布前自检命令**：`:app:analyzeReleaseR8Config` → 看缺失规则；`assembleRelease` 后检查 `build/outputs/mapping/release/configuration.txt` 与 `mapping.txt`；最后装 release 包冒烟。

---

## 7. 风险清单与规避

| 级别 | 风险 | 影响 | 规避方案 |
|---|---|---|---|
| **高** | **Kotlin 元数据上限 2.3.0**：任何用 Kotlin 2.4 编译的库（serialization 1.12/1.13、未来新版 kotlinx/AndroidX/Compose）在 built-in Kotlin 2.2.10 下编译失败 | 无法使用最新库；升级依赖时随时爆 | 锁定 §3.1 版本表；`compileDebugKotlin` 出现 `incompatible version of Kotlin` 时**降级该库**；不要用 `-Xskip-metadata-version-check`；确需升级 Kotlin 时按官方方式统一升 KGP+Compose 插件+serialization 插件（未验证，需独立试验） |
| **高** | **应用锁依赖 AccessibilityService 检测前台应用**：Play 政策对无障碍 API 用途敏感；Android 17 AAPM 可能限制非无障碍工具类服务（**官方细节未确认**，仅第三方报道） | 核心功能可能被系统禁用/上架被拒 | 多通道设计：UsageStatsManager（`PACKAGE_USAGE_STATS` 特殊授权）+ 前台服务 + 悬浮窗兜底；无障碍仅作可选增强；**不要**为规避限制而虚假声明 `isAccessibilityTool="true"`；在 AAPM 场景下通过 `AdvancedProtectionManager` 检测并降级 |
| **中** | Compose BOM 漂移：latest satellite 库把 Compose 抬到 ui 1.10.5 / runtime 1.11.0 | 版本线混用，运行期边界情况未知 | 用方案 A（activity 1.12.4 + lifecycle 2.10.0 + navigation 2.9.8）保持 Compose 1.10.4；若坚持 latest 需设备冒烟 + 后续升级 BOM 并重新验证 |
| **中** | `material-icons-extended` 已冻结/deprecated；debug 构建体积与时间明显变大 | debug APK 71.94MB、首次构建慢 | 不引入；需要图标从 fonts.google.com/icons 导出 Vector Drawable；release 有 R8 会裁掉未用图标但 debug 不会 |
| **中** | libsu 6.0.0 自 2024-06 停更，Android 17 + root 环境适配未验证；JitPack 依赖供应链 | root 增强功能可能不可用/构建依赖第三方仓库 | 只在确定需要 root 时引入；固定 6.0.0 + JitPack 限定 group；做好无 root 降级 |
| **中** | release R8 把反射/生成代码裁掉或混淆出错 | release 包运行崩溃 | 用 `keepRules` 源集维护规则 + `:app:analyzeReleaseR8Config`；release 包必须真机冒烟（尤其 AccessibilityService、通知、Room/序列化路径） |
| **中** | 真机 HyperOS/MIUI 对后台弹窗/自启动/悬浮窗的额外限制 | 锁屏页可能不弹/服务被杀 | 引导用户开启「后台弹出界面」「自启动」「显示在其他应用上层」；用 FGS + 通知提升存活；在 app 内做权限检查引导 |
| **中** | Android 17 target 37 的 BAL/IntentSender 收紧 | 后台拉起锁屏 Activity 可能失败 | 改用通知 PendingIntent 由用户点击；或确保当前有可见窗口/overlay 时再启动 |
| **低** | 模板 `compileOptions` Java 11 看似“过旧” | 无实际影响（AGP 9 默认就是 11；desugaring 支持） | 保持；不要为“跟新”而随意改 17/21（会牵动 Kotlin jvmTarget 与依赖 class 版本） |
| **低** | 缺少 `core-splashscreen` 导致启动体验差 | 可选体验问题 | 用平台 SplashScreen 主题 API（minSdk 31 支持） |
| **低** | 依赖升级不谨慎（如自动 latest 插件） | 随时触发元数据/API 破坏 | 全部版本走 version catalog 固定；升级前在临时副本构建验证 |

---

## 8. 未确认 / 建议后续验证

1. **真机安装与运行冒烟**：本次会话审批策略拦截了 `adb install`，需在正常会话/本地执行：`adb install -r app-debug.apk`、`adb install -r app-release.apk`，再验证解锁页、无障碍服务开关、锁屏 Activity 弹出。
2. **Android 17 AAPM 对无障碍服务的具体限制**：官方 AAPM 文档未列出（只有第三方报道），需在 Android 17 真机开启 AAPM 后实测 AccessibilityService 是否被禁用；同时关注 Play 政策更新。
3. **通知自定义视图内存限制细节**：官方 summary 页锚点 `#memory-protection-notifications` 在当前抓取正文中未找到对应章节，只有 blog/release notes 的简述，需后续复查 docs 更新。
4. **BOM 2026.11.01 + Kotlin 2.2.10** 未验证（Compose 1.13.0 的 Kotlin 元数据版本未知）；不建议在本阶段升级。
5. **方案 B 全 latest 的运行期 Compose 混用**（ui 1.10.5 + runtime 1.11.0 + material3 1.4.0）只验证了编译/打包，未做设备冒烟。
6. **libsu 6.0.0 + Android 17 hidden API/root 场景** 未验证。
7. `kotlinx-serialization-json 1.10.0/1.11.0` 理论可读（stdlib 2.3.x / metadata 2.3.0），但未逐一构建实测；保守推荐 1.9.0。

---

## 9. 参考 URL 汇总

**Android 官方（构建/兼容）**
- AGP 9.0 release notes（built-in Kotlin、KGP 2.2.10 运行时依赖、R8 默认值）：https://developer.android.com/build/releases/agp-9-0-0-release-notes
- AGP 9.3.0 release notes（max API 37、Gradle 9.5.0、optimization DSL、keepRules、9.3.3 修复项）：https://developer.android.com/build/releases/agp-9-3-0-release-notes
- 迁移到 built-in Kotlin：https://developer.android.com/build/migrate-to-built-in-kotlin
- AGP 9 迁移 skill（KSP/Hilt 最低版本要求）：https://developer.android.com/agents/skills/build-system/agp/agp-9-upgrade/skill
- KSP/kapt 迁移参考：https://developer.android.com/agents/skills/build-system/agp/agp-9-upgrade/references/ksp-kapt
- CompileSdkSpec API（release(37) DSL）：https://developer.android.com/reference/tools/gradle-api/9.3/com/android/build/api/dsl/CompileSdkSpec
- R8 配置（optimization DSL、proguard-android-optimize）：https://developer.android.com/agents/skills/performance/r8-analyzer/references/CONFIGURATION
- 自定义保留资源：https://developer.android.com/topic/performance/app-optimization/customize-which-resources-to-keep

**Kotlin / kotlinx**
- KSP releases（2.3.1/2.3.6/2.3.10/2.3.12/2.3.14 变更）：https://github.com/google/ksp/releases
- JetBrains AGP 9 版本矩阵（KSP 最低 2.3.1、推荐 2.3.6）：https://github.com/Kotlin/kotlin-agent-skills/blob/main/skills/kotlin-tooling-agp9-migration/references/VERSION-MATRIX.md
- kotlinx-serialization-json metadata：https://repo1.maven.org/maven2/org/jetbrains/kotlinx/kotlinx-serialization-json/maven-metadata.xml
- kotlinx-coroutines-android metadata：https://repo1.maven.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-android/maven-metadata.xml

**AndroidX / Compose**
- Compose BOM 2026.02.01 POM：https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/2026.02.01/compose-bom-2026.02.01.pom
- Compose BOM 2026.11.01 POM：https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/2026.11.01/compose-bom-2026.11.01.pom
- material-icons 弃用声明：https://developer.android.com/reference/kotlin/androidx/compose/material/icons/package-summary
- Compose Material3 1.4.0（icons 移除依赖说明）：https://developer.android.com/jetpack/androidx/releases/compose-material3
- biometric releases（1.1.0 stable / 1.4.0-rc01）：https://developer.android.com/jetpack/androidx/releases/biometric
- DataStore releases：https://developer.android.com/jetpack/androidx/releases/datastore
- Room releases：https://developer.android.com/jetpack/androidx/releases/room
- Navigation releases：https://developer.android.com/jetpack/androidx/releases/navigation
- Lifecycle releases：https://developer.android.com/jetpack/androidx/releases/lifecycle
- Activity releases：https://developer.android.com/jetpack/androidx/releases/activity
- Core releases：https://developer.android.com/jetpack/androidx/releases/core
- Security releases（security-crypto 全 API 弃用）：https://developer.android.com/jetpack/androidx/releases/security
- 各库 Maven metadata 示例：https://dl.google.com/dl/android/maven2/androidx/room/room-runtime/maven-metadata.xml

**第三方**
- libsu releases（6.0.0，2024-06-28）：https://github.com/topjohnwu/libsu/releases
- libsu JitPack metadata：https://jitpack.io/com/github/topjohnwu/libsu/core/maven-metadata.xml
- libsu README（Java 8、RootService 用法、无需 manifest service）：https://github.com/topjohnwu/libsu

**Android 17（targetSdk 37）**
- 面向 target 37 的行为变更：https://developer.android.com/about/versions/17/behavior-changes-17
- 所有 App 的行为变更：https://developer.android.com/about/versions/17/behavior-changes-all
- Android 17 功能列表（AAPM 等）：https://developer.android.com/about/versions/17/features
- Android 17 变更汇总索引：https://developer.android.com/about/versions/17/summary
- Android 17 blog（通知自定义视图限制、BAL、AAPM 等）：https://developer.android.com/blog/posts/android-17-is-here
- Advanced Protection Mode 文档：https://developer.android.com/privacy-and-security/advanced-protection-mode
- FGS 变更史：https://developer.android.com/develop/background-work/services/fgs/changes
- FGS 类型：https://developer.android.com/develop/background-work/services/fgs/service-types
- 通知运行时权限（POST_NOTIFICATIONS）：https://developer.android.com/develop/ui/views/notifications/notification-permission

---

## 10. 附：临时副本结构（便于复现）

```
%TEMP%\applocker-deps-probe\
├─ gradle\libs.versions.toml        # 探针版本目录（最终态=方案 A 对齐 + Room/serialization/libsu 可选）
├─ gradle\wrapper\gradle-wrapper.properties  # networkTimeout 改为 60000
├─ app\build.gradle.kts             # plugins + 全量依赖 + optimization{enable=true} + debug 签名
├─ app\src\main\keepRules\rules.keep# 探针 keep 规则（KeepMe）
├─ app\src\main\AndroidManifest.xml # 探针 AccessibilityService 组件 + 权限
├─ app\src\main\java\...\probe\DepsProbe.kt        # biometric/datastore/navigation/lifecycle/activity/libsu/splashscreen/icons 编译探针
├─ ...\probe\SerializationProbe.kt # @Serializable + Json（验证插件可用）
├─ ...\probe\RoomProbe.kt          # Room Entity/Dao/Database（验证 KSP）
├─ ...\probe\ProbeAccessibilityService.kt / ProbeRootService.kt / KeepMe.kt  # R8/keep 探针
└─ app\build\outputs\...           # debug/release APK、mapping、configuration.txt 证据
```

> 说明：以上临时副本仅用于验证，未同步回 `E:\Project\AppLocker`；正式落地时按 §3 的配置修改工程文件（届时再改 `libs.versions.toml` / `app/build.gradle.kts`）。
