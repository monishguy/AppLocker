# 应用锁 AppLocker

Android 12+（minSdk 31 / compileSdk & targetSdk 37）的本机应用锁，MD3 / Jetpack Compose，纯本地、无网络权限、无广告。

> 当前版本：**v1.0（versionCode 1）** · 仓库：<https://github.com/monishguy/AppLocker> · License：MIT © 2026 Monishguy

## 当前状态

- [x] 工程基线：AGP 9.3.3 + Gradle 9.5 + Compose BOM 2026.02.01，Debug / Release（R8）构建通过
- [x] 数据层：DataStore（全局设置 / 每应用配置 JSON）+ PBKDF2-HMAC-SHA256 凭证哈希 + 失败限流
- [x] 拦截引擎：无障碍前台检测 + 全屏 SAW 盾 + 解锁 Activity + 惰性会话/自动上锁（立即 / 1–10 分钟）
- [x] **低功耗运行**：不使用前台服务保活、无常驻通知；保护由系统绑定的无障碍服务承担，息屏/亮屏广播在服务内处理
- [x] **应用自身启动锁**：打开本应用需要输入全局密码（后台超过 3 秒回来同样拦截；与应用解锁页往返/旋转不重复）
- [x] **桌面伪装**：设置内把桌面图标/名称伪装成「计算器 / 天气 / 阅读 / 短信」，解锁页封面同步伪装（5 个 activity-alias 单实例切换）
- [x] **极速卸载（伪装快捷方式）**：长按桌面图标出现「极速卸载」垃圾桶快捷方式 → 假卸载界面（显示当前伪装名称/图标）→ 假进度 → 「卸载失败」；真实卸载入口在 设置 → 关于与免责声明 → 真正的卸载方式
- [x] **防卸载**：Root 设置内可启用「设备管理员」真实防止被卸载（启用后他人无法直接卸载；真正卸载需先关闭该项）
- [x] **Root 增强**：开机自动恢复无障碍；「离开被锁应用即销毁最近任务」防最近任务缩略图泄露（实测 `cmd activity stack remove`，代价是冷启动）
- [x] 设置页「关于与免责声明」：版本信息、软件仓库、MIT 许可证、免责声明、真正的卸载方式
- [x] UI：主列表 / 添加应用 / 多选批量 / 每应用设置面板（自适应高度，5 项完整可见） / 解锁页（PIN+手势，动效增强） / 密码设置 / 引导 / 设置 / 关于
- [x] 真机验证（Redmi / Android 17 / 已 root，PIN6）：启动拦截、PIN 解锁、自动上锁、自锁、桌面伪装、假卸载、root 自动恢复无障碍均通过
- [ ] 通知拦截真机端到端验证（代码已实现：通知监听 + 按包取消）
- [ ] 设备管理员激活后的卸载拦截真机回归（代码已实现，未在测试机激活）

> 已知限制（产品必须明示）：本应用无法对抗 ADB / root / 安全模式 / 强制停止；**无 root 时无法隐藏其他应用的最近任务缩略图**（root 可用「离开即销毁最近任务」缓解，代价是应用冷启动）；通知拦截为 best-effort；冷启动存在极短内容闪现的可能；桌面伪装只改桌面图标/名称，系统设置里仍显示应用本名「应用锁」。

## 构建与安装

```powershell
# Debug 构建
.\gradlew.bat :app:assembleDebug

# 安装到已连接设备
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb install -r app\build\outputs\apk\debug\app-debug.apk

# 单元测试 / Lint / Release（R8 + 签名）
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:lintDebug
.\gradlew.bat :app:assembleRelease
```

### Release 签名

- 本地 `keystore.properties`（**不入库**，见 `.gitignore`）配置 `storeFile / storePassword / keyAlias / keyPassword`；
- 密钥库默认在 `keystore/applocker-release.jks`（PKCS12，key 密码与 store 密码相同）；
- **请务必备份密钥库与密码**：后续版本必须用同一密钥签名才能覆盖升级；
- 注意：从 Debug 版切换到 Release 版签名不同，需先卸载（会清空应用数据与密码）；同签名 release 可 `adb install -r` 覆盖升级。

首次使用：按引导设置全局密码（4/6 位 PIN 或手势）→ 开启无障碍服务 → 授予悬浮窗权限 → （可选）通知使用权 → 添加并上锁应用。

调试提示（仅开发机，等同于用户手动授权）：
```powershell
# 查看无障碍是否启用
& $adb shell settings get secure enabled_accessibility_services
# 查看通知使用权
& $adb shell cmd notification allow_listener com.monish.applocker/.service.NotificationGuardService
# 查看已注册的「极速卸载」shortcut
& $adb shell cmd shortcut get-shortcuts --user 0 com.monish.applocker
```

## 截图

| 主列表 | 解锁页 |
|---|---|
| ![主列表](docs/screenshots/main_list.png) | ![解锁页](docs/screenshots/unlock_screen.png) |

| 桌面伪装 | 伪装后的启动锁 |
|---|---|
| ![桌面伪装](docs/screenshots/settings_disguise.png) | ![伪装启动锁](docs/screenshots/self_lock_disguise.png) |

| 极速卸载（伪装） | 卸载失败（伪装） |
|---|---|
| ![假卸载](docs/screenshots/decoy_uninstall_initial.png) | ![假卸载失败](docs/screenshots/decoy_uninstall_failed.png) |

| Root 增强 | 关于与免责声明 |
|---|---|
| ![Root](docs/screenshots/settings_root.png) | ![关于](docs/screenshots/settings_about.png) |

## 工程结构

```
app/src/main/java/com/monish/applocker/
├─ App.kt / di/AppContainer.kt    Application（动态 shortcut / 旧通知清理）+ 手动依赖容器
├─ core/                          模型、加密、DataStore、权限/黑名单/排序、root、桌面伪装
├─ data/                          设置、每应用配置、已安装应用、会话、失败限流仓库
├─ domain/                        LockEngine（拦截决策中心）、CredentialManager
├─ service/                       无障碍、开机、通知监听、设备管理员
├─ ui/
│  ├─ MainActivity.kt             单 Activity + 自研导航 + 自身启动锁
│  ├─ list/                       主列表、添加应用、多选
│  ├─ detail/                     每应用设置面板、上锁时间滚轮
│  ├─ unlock/                     解锁页 + PIN/手势组件
│  ├─ password/                   密码设置页
│  ├─ onboarding/ settings/ about/
│  ├─ decoy/                      极速卸载假卸载流程
│  ├─ shield/                     全屏遮挡盾（WindowManager）
│  ├─ components/ theme/
└─ res/xml/                       accessibility / device_admin / shortcuts
```

## 文档

- `docs/应用锁-设计方案.md`：需求规格、架构、会话状态机、安全设计、里程碑、待拍板项
- `docs/research/`：拦截架构、通知/卸载/root 可行性、MD3 UI 规格、产品/竞品、AGP9 依赖、**最近任务缩略图实测**（`recents-thumbnail.md`）
- `docs/marketing/`：带图宣传稿（完整版 / 短文案 / 图文卡片）
- `docs/screenshots/`：真机验证截图
