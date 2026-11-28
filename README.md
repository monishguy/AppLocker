# 应用锁 AppLocker

Android 12+（minSdk 31 / compileSdk & targetSdk 37）的本机应用锁，MD3 / Jetpack Compose，纯本地、无网络权限、无广告。

## 当前状态

- [x] 工程基线：AGP 9.3.3 + Gradle 9.5 + Compose BOM 2026.02.01，`assembleDebug` 通过
- [x] 数据层：DataStore（全局设置 / 每应用配置 JSON）+ PBKDF2 凭证哈希 + 失败限流
- [x] 拦截引擎：无障碍前台检测 + 全屏 SAW 盾 + 解锁 Activity + 惰性会话/自动上锁
- [x] **低功耗运行**：不使用前台服务保活、无常驻通知；保护由系统绑定的无障碍服务承担，息屏/亮屏广播在服务内处理
- [x] **应用自身启动锁**：打开本应用需要输入全局密码（后台切回同样拦截）
- [x] **Root 增强**：设置内检测/申请 root；可选「开机自动恢复无障碍」（root 写回系统设置，解决重启后保护失效）
- [x] UI：主列表 / 添加应用 / 多选批量 / 每应用设置面板（自适应高度，5 项完整可见） / 解锁页（PIN+手势，动效增强） / 密码设置 / 引导 / 设置 / 关于
- [x] 真机验证（Redmi / Android 17 / 已 root）：启动拦截、PIN 解锁、自动上锁、自锁、root 自动恢复无障碍均通过
- [ ] 通知拦截真机端到端验证（代码已实现：通知监听 + 按包取消）
- [ ] 「允许卸载」真正阻止卸载（需 Device Owner；当前为实验性门控）

> 已知限制（产品必须明示）：本应用无法对抗 ADB / root / 安全模式 / 强制停止；无法隐藏其他应用的最近任务缩略图；通知拦截为 best-effort；冷启动存在极短内容闪现的可能。

## 构建与安装

```powershell
# Debug 构建
.\gradlew.bat :app:assembleDebug

# 安装到已连接设备
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
& $adb install -r app\build\outputs\apk\debug\app-debug.apk

# 单元测试
.\gradlew.bat :app:testDebugUnitTest
```

首次使用：按引导设置全局密码（4/6 位 PIN 或手势）→ 开启无障碍服务 → 授予悬浮窗权限 → 添加并上锁应用。

调试提示（仅开发机，等同于用户手动授权）：
```powershell
# 查看无障碍是否启用
& $adb shell settings get secure enabled_accessibility_services
# 查看通知使用权
& $adb shell cmd notification allow_listener com.monish.applocker/.service.NotificationGuardService
```

## 工程结构

```
app/src/main/java/com/monish/applocker/
├─ App.kt / di/AppContainer.kt    Application + 手动依赖容器
├─ core/                          模型、加密、DataStore、权限/黑名单/排序工具、root 探测
├─ data/                          设置、每应用配置、已安装应用、会话、失败限流仓库
├─ domain/                        LockEngine（拦截决策中心）、CredentialManager
├─ service/                       无障碍、前台服务、开机、通知监听
├─ ui/
│  ├─ MainActivity.kt             单 Activity + 自研导航
│  ├─ list/                       主列表、添加应用、多选
│  ├─ detail/                     每应用设置面板、上锁时间滚轮
│  ├─ unlock/                     解锁页 + PIN/手势组件
│  ├─ password/                   密码设置页
│  ├─ onboarding/ settings/ about/
│  ├─ shield/                     全屏遮挡盾（WindowManager）
│  ├─ components/ theme/
└─ res/xml/accessibility_service_config.xml
```

## 设计文档

- `docs/应用锁-设计方案.md`：需求规格、架构、会话状态机、安全设计、里程碑、待拍板项
- `docs/research/`：拦截架构、通知/卸载/root 可行性、MD3 UI 规格、产品/竞品、AGP9 依赖预研（约 6000 行，含官方来源）
