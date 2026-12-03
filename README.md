# DroidDesk

[![Build and release](https://github.com/Yousaling0624/droiddesk/actions/workflows/release.yml/badge.svg)](https://github.com/Yousaling0624/droiddesk/actions/workflows/release.yml)

Android 桌面环境：Android 应用与 Linux 应用都以普通窗口运行，目标是让 Linux 环境像 Wine 一样「无感」。

- **目标设备**：MateBook E Go（arm64），crDroid / Android 17，主线 Linux 内核
- **Linux 容器**：Droidspaces
- **Linux 显示**：Anland 6.x（每个 Wayland/X11 窗口 = 一个原生 Android 窗口）
- **窗口基础**：Android 17 Desktop Windowing / freeform
- **特权能力**：root + LSPosed（任务权限、强制窗口化、后续自定义窗口装饰）
- **许可证**：GPL-3.0（与 Droidspaces、Anland 兼容）

## 当前状态

项目骨架 + 第一版实现（未在真机验证）：

- [x] Kotlin + Jetpack Compose 桌面 Shell
- [x] Android 应用窗口化启动（`am start --windowingMode 5` + `am task resize`）
- [x] 运行中窗口列表 / 聚焦 / 缩放（`am stack list`、`am task`）
- [x] Droidspaces 容器与 Linux `.desktop` 应用读取、启动（移植自 anland-shell）
- [x] 单 APK：桌面 Shell 与 LSPosed 模块合并（任务权限放行 + Anland 强制 freeform）
- [x] 应用内「一键配置」：freeform、可缩放 Activity、Anland auto_attach、daemon 重启
- [x] 设备初始化脚本保留为 adb / headless 备用路径
- [x] `assembleDebug` 构建通过（AGP 9.5.0 / Kotlin Compose plugin 2.2.10 / Gradle 9.8.2 / SDK 37）
- [ ] 真机联调：Anland 窗口与任务栏的映射、图标、关闭/最小化
- [ ] 自绘窗口标题栏 / 窗口贴边 / 多桌面
- [ ] 任务栏系统级悬浮层（窗口最大化时仍可见）

## 下载与安装

安装包发布在 [Releases](https://github.com/Yousaling0624/droiddesk/releases)：

| 文件 | 用途 |
| --- | --- |
| `DroidDesk-<version>.apk` | 桌面 Shell + LSPosed 模块（只需这一个） |
| `SHA256SUMS.txt` | APK 的 SHA-256 校验和 |

前置条件：

- crDroid / Android 17 设备，支持 freeform / 桌面窗口（目标机型 MateBook E Go，arm64）
- root + LSPosed
- 已安装 Droidspaces，并创建好 Linux 容器
- 已安装 Anland 6.x（`waylandbridge` daemon + `com.anlandnext`）

安装步骤：

1. 下载并安装 `DroidDesk-<version>.apk`（同时是桌面和 LSPosed 模块）。
2. 在 LSPosed 中启用 **DroidDesk**，作用域为 **系统框架**（System Framework）。
   APK 已通过 `xposedscope` 写入推荐作用域，LSPosed 通常会自动选中；若没有，
   手动只勾选「系统框架」即可。重启设备。LSPosed 的模块授权属于安全边界，
   应用无法替用户打开，但只需做一次。
3. 打开 DroidDesk → 设置 → **一键配置**。应用会通过 root 写入
   freeform / 可缩放 Activity / Anland `auto_attach=1`，并重启 Anland daemon。
   无需 adb，也无需 `setup-device.sh`。
4. 在设置里选择 Droidspaces 容器、运行用户和环境变量。
5. 从应用抽屉启动 Android 或 Linux 应用，窗口会以 freeform Task 出现。

> [!WARNING]
> 当前是 alpha 版本：CI 已验证单测、lint、签名和构建，但尚未在目标真机上完成运行时验证。
> 安装前请确认你能通过 recovery / adb 恢复设备。

## 架构

```
┌──────────────────────────────────────────────────────────┐
│                    DroidDesk（HOME / 桌面 Shell）          │
│   桌面图标 · 应用抽屉 · 任务栏 · 窗口列表 · 设置            │
├───────────────────────────┬──────────────────────────────┤
│ Android 应用              │ Linux 应用                    │
│ freeform Task             │ Anland host Activity          │
│ （Android 17 Desktop）     │ （每个 Wayland toplevel 一个） │
├───────────────────────────┴──────────────────────────────┤
│ root 命令层：am / droidspaces / Anland 配置 / 一键配置      │
├──────────────────────────────────────────────────────────┤
│ LSPosed（与桌面同一个 APK）：任务权限、强制 freeform、hook  │
├──────────────────────────────────────────────────────────┤
│ Android 17 WindowManager / SurfaceFlinger                 │
└──────────────────────────────────────────────────────────┘
```

Linux 应用链路：

```
.desktop → droidspaces run → Wayland/X11 client
        → anland waylandbridge（root daemon）
        → com.anlandnext AwlWindowActivity（每个窗口一个 Activity）
        → Android freeform Task
        → DroidDesk 任务栏
```

详细设计见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)，上游接口见 [docs/INTEGRATION.md](docs/INTEGRATION.md)。

## 目录

| 路径 | 用途 |
| --- | --- |
| `app/` | 桌面 Shell（Kotlin + Compose） |
| `app/.../linux/` | 移植自 anland-shell 的 Droidspaces / `.desktop` 后端 |
| `app/.../lsposed/` | 内置 LSPosed 模块（Java + Xposed API 82） |
| `app/.../DeviceSetup.kt` | 应用内一键配置（替代 setup-device.sh） |
| `scripts/` | 构建、部署、adb 备用初始化 |
| `docs/` | 架构、集成与路线图 |

## 构建

需要 JDK 21 + Android SDK 37（`platforms;android-37.0`、`build-tools;37.0.0`）。

```bash
# 单测 + lint + debug APK
./gradlew testDebugUnitTest lintDebug assembleDebug

# 发布构建（未提供签名环境变量时不会签名）
./gradlew assembleRelease
```

本地 Linux/WSL 直接使用 Gradle：

```bash
export JAVA_HOME="$HOME/.local/share/jdk-21"
export ANDROID_HOME="$HOME/android-sdk"
./gradlew assembleDebug
```

调试产物：`app/build/outputs/apk/debug/app-debug.apk`（单 APK，同时包含桌面与 hook）。

### CI 发布流程

`.github/workflows/release.yml` 在 `main` 收到源码改动时自动：

1. 安装 JDK 21 / Android SDK 37，运行 `testDebugUnitTest`、`lintDebug`
2. 用仓库 secret 中的 keystore 签名 `assembleRelease`
3. 上传 APK 与 `SHA256SUMS.txt` 到 Actions artifact
4. 创建 `v0.1.<run_number>` tag 和 **prerelease** Release

版本号由 CI 注入（`0.1.<run_number>`），不要手改版本号或手动打 tag。
发布签名密钥只存放在 GitHub Actions secrets，不进入仓库。

## 设备初始化

常规安装不需要电脑：在 DroidDesk 设置里点 **一键配置** 即可。它等价于：

- `enable_freeform_support=1`
- `force_resizable_activities=1`
- Anland `config.json` 的 `auto_attach=1`（让 Linux 窗口自动出现在 Android 任务栈）
- 重启 `waylandbridge` daemon

设置里可以打开「启动时自动检查并修复」；应用每次启动只补写缺失项。

adb 备用路径（headless / 首次批量部署）：

```bash
scripts/deploy.sh                # 安装 APK 并启动桌面
scripts/setup-device.sh          # 可选：不打开应用时直接配置设备
```

## 上游项目

- [ravindu644/Droidspaces-OSS](https://github.com/ravindu644/Droidspaces-OSS) — GPL-3.0
- [SuperTurtleDev/anland](https://github.com/SuperTurtleDev/anland) — GPL-3.0
- [SuperTurtleDev/anland-shell](https://github.com/SuperTurtleDev/anland-shell) — GPL-3.0（Droidspaces 后端参考/移植来源）
- [Android 17 Desktop Windowing](https://developer.android.com/about/versions/17) — AOSP

## 已知限制

- Android 17 的桌面模式需要设备配置/输入设备触发；crDroid 的具体开关需真机确认。
- Anland 的 `auto_attach` 默认关闭；本项目的初始化脚本会打开它。
- 用 `am` 启动窗口后再 `am task resize`，首次打开可能有一帧全屏/默认尺寸。
- 关闭单个 Anland 窗口不能 `am force-stop com.anlandnext`（会关掉所有 Linux 窗口），需要 LSPosed/Anland binder 接口，当前版本暂不提供单窗口关闭。
- 任务栏目前属于 HOME Activity，最大化窗口会遮住它；系统级悬浮任务栏在路线图中。
