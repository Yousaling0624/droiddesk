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
| `DroidDesk-<version>.apk` | 桌面 Shell + LSPosed 模块，内置 Anland 组件（只需安装这一个） |
| `anland-wayland.apk` | Anland 6.x host APK（`com.anlandnext`） |
| `anland-awl.zip` | Anland 6.x root 模块（`waylandbridge` + PulseAudio） |
| `anlandx.tar.gz` | 容器内会话（anland-session / Xwayland / mini-wm） |
| `anland-awllib.aar` | Anland 客户端库（后续窗口列表/关闭集成用） |
| `ANLAND_VERSION.txt` | Anland 构建来源与提交 |
| `SHA256SUMS.txt` | 所有产物的 SHA-256 校验和 |

DroidDesk 设置里的 **一键安装并配置** 直接使用 APK 内置的 Anland 组件，
不需要联网、不需要手动刷模块或安装 APK。Release 里单独附带的文件保留给
离线/恢复场景。

前置条件：

- crDroid / Android 17 设备，支持 freeform / 桌面窗口（目标机型 MateBook E Go，arm64）
- root（KernelSU / SukiSU 推荐；Magisk / APatch 尽力兼容）+ LSPosed
- 已安装 Droidspaces，并创建好 Linux 容器
- Release 版 APK 已内置 Anland 组件，安装过程无需联网；本地开发构建没有内置，
  会回退到从 GitHub 下载

安装步骤：

1. 下载并安装 `DroidDesk-<version>.apk`（同时是桌面和 LSPosed 模块）。
2. 在 LSPosed 中启用 **DroidDesk**，作用域为 **系统框架**（System Framework）。
   APK 已通过 `xposedscope` 写入推荐作用域，LSPosed 通常会自动选中；若没有，
   手动只勾选「系统框架」即可。重启设备。LSPosed 的模块授权属于安全边界，
   应用无法替用户打开，但只需做一次。
3. 打开 DroidDesk → 设置 → **一键安装并配置**。
   应用会使用并校验 APK 内置的 Anland 组件（无需联网），然后：
   - 安装 `com.anlandnext` host APK（签名不匹配时自动卸载旧版再装）
   - 通过 `ksud` / Magisk / `apd` 刷入 `anland-awl.zip`
   - 把 `anlandx.tar.gz` 放进运行时目录，并在选中的容器里安装依赖、执行
     `setupanlandx.sh`
   - 写入 freeform / 可缩放 Activity / Anland `auto_attach=1`
4. 刷入 root 模块后需要重启。设置页会出现 **重启设备以生效**，点击即可
   （也可以稍后手动重启）。重启后模块的 daemon 会随系统启动。
5. 在设置里选择 Droidspaces 容器、运行用户和环境变量。
   如果 `auto_attach` 没有在重启后立即生效，再点一次 **一键配置**。
6. 从应用抽屉启动 Android 或 Linux 应用，窗口会以 freeform Task 出现。

> [!NOTE]
> 一键安装使用 APK 内置的、由 DroidDesk 维护的 Anland 构建（见下方「Anland 集成」），
> 并在执行任何 root 命令前用打包时的 `SHA256SUMS.txt` 校验文件。
> 本地开发构建没有内置组件，会回退到从 GitHub Release 下载。
> 容器会话步骤面向 Debian/Ubuntu 容器；其他发行版会跳过依赖安装并报告原因。
> GPU 专用的 mesa-for-android-container 包体积大且必须按发行版选择，暂不自动下载；
> 需要硬件加速时可再运行 Anland 的 `deps_noble.sh --mesa <URL>`。

> [!IMPORTANT]
> **Anland 5.x 不兼容 DroidDesk 的逐窗口模式。** 5.x（`com.anland.consumer` +
> `anland-daemon`）把整个 Linux 桌面串流到一个 Android 窗口；DroidDesk 需要
> 6.x（`com.anlandnext` + `anland-awl`）的「每个 Wayland 窗口一个 Activity」模型。
> 5.x 仍可以作为普通 Android 应用在 DroidDesk 里开一个整桌面窗口，但 Linux 应用
> 不会各自成为独立窗口。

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

## Anland 集成

Anland 6.x 由本仓库维护的 fork 构建，并和 DroidDesk 一起发布：

- fork：<https://github.com/Yousaling0624/anland>，维护分支 `droiddesk`
- 分支内容：上游 `main`（6.x）+ 打包/签名工作流；Anland 源码保持上游原样
- 构建产物发布在 fork 的滚动 prerelease `droiddesk-latest`
- DroidDesk 的 release job 下载这些文件：一份内嵌进 DroidDesk APK，一份附带到 Release
- 应用内 **一键安装并配置** 优先使用 APK 内置组件；仅开发构建从
  `droiddesk-latest` 下载。两条路径都先校验 `SHA256SUMS.txt` 再执行 root 操作

更新 Anland：

```sh
git clone https://github.com/Yousaling0624/anland.git
cd anland
git remote add upstream https://github.com/SuperTurtleDev/anland.git
git fetch upstream main
git checkout droiddesk
git rebase upstream/main
git push origin droiddesk     # 触发新构建并刷新 droiddesk-latest
```

签名：fork 的 CI 用仓库 secret `ANLAND_KEYSTORE_BASE64` 恢复固定 keystore，
保证 `com.anlandnext` 可以覆盖升级。若之前装过上游签名的 Anland APK，
一键安装会自动卸载旧版再装（签名不匹配，Anland 无用户数据可丢）。

## 目录

| 路径 | 用途 |
| --- | --- |
| `app/` | 桌面 Shell（Kotlin + Compose） |
| `app/.../linux/` | 移植自 anland-shell 的 Droidspaces / `.desktop` 后端 |
| `app/.../lsposed/` | 内置 LSPosed 模块（Java + Xposed API 82） |
| `app/.../DeviceSetup.kt` | 应用内一键配置 / Anland 环境安装 |
| `app/.../AnlandInstaller.kt` | 下载、校验并安装 Anland 组件（APK / 模块 / anlandx） |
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

1. 从 Anland fork 的 `droiddesk-latest` 下载并校验 Anland 组件，内嵌进 APK
2. 安装 JDK 21 / Android SDK 37，运行 `testDebugUnitTest`、`lintDebug`
3. 用仓库 secret 中的 keystore 签名 `assembleRelease`
4. 上传 DroidDesk APK、Anland 组件与 `SHA256SUMS.txt` 到 Actions artifact
5. 创建 `v0.1.<run_number>` tag 和 **prerelease** Release

版本号由 CI 注入（`0.1.<run_number>`），不要手改版本号或手动打 tag。
发布签名密钥只存放在 GitHub Actions secrets，不进入仓库。

## 设备初始化

常规安装不需要电脑：在 DroidDesk 设置里点 **一键安装并配置** 即可。它会：

- 读取并校验 APK 内置的 Anland host APK / root 模块 / anlandx
  （本地开发构建没有内置时回退到从 GitHub 下载）
- `pm install` host APK（签名不匹配时自动卸载旧版）
- 用 `ksud` / Magisk / `apd` 刷入 `anland-awl.zip`
- 在选中的容器里安装 Debian/Ubuntu 构建依赖并执行 `setupanlandx.sh`
- `enable_freeform_support=1`
- `force_resizable_activities=1`
- Anland `config.json` 的 `auto_attach=1`（让 Linux 窗口自动出现在 Android 任务栈）
- 重启 `waylandbridge` daemon（模块刷入后仍需重启设备加载 SELinux/开机服务）

安装完成后设置页会显示 **重启设备以生效**。设置里可以打开「启动时自动检查并修复」；
应用每次启动只补写缺失项，不会重复下载。

adb 备用路径（headless / 首次批量部署）：

```bash
scripts/deploy.sh                # 安装 APK 并启动桌面
scripts/setup-device.sh          # 可选：不打开应用时直接配置设备
```

`setup-device.sh` 只处理系统设置和 Anland 配置，不会下载/刷入 Anland 组件；
headless 场景请从 Release 手动取 `anland-awl.zip` / `anland-wayland.apk`。

## 上游项目

- [ravindu644/Droidspaces-OSS](https://github.com/ravindu644/Droidspaces-OSS) — GPL-3.0
- [SuperTurtleDev/anland](https://github.com/SuperTurtleDev/anland) — GPL-3.0（上游）
- [Yousaling0624/anland](https://github.com/Yousaling0624/anland) — GPL-3.0（DroidDesk 维护的 `droiddesk` 分支）
- [SuperTurtleDev/anland-shell](https://github.com/SuperTurtleDev/anland-shell) — GPL-3.0（Droidspaces 后端参考/移植来源）
- [Android 17 Desktop Windowing](https://developer.android.com/about/versions/17) — AOSP

## 已知限制 / 排错

- Release 版一键安装不需要联网（组件已内嵌）；本地开发构建会从 GitHub 下载组件。
  之后的启动/配置都不需要网络。
- 容器会话配置面向 Debian/Ubuntu：会自动 `apt-get` 构建依赖、启用 `deb-src`
  并编译 mini-wm / bwrap / 补丁版 Xwayland（anland 合成器需要补丁版，系统
  Xwayland 会挂起或崩溃）。其他发行版会跳过并提示。
  GPU 加速用的 mesa-for-android-container 需按发行版选择，暂不自动下载；
  不装它时 Xwayland/GL 可能起不来，会话日志会给出具体原因。
- Anland 6.x 上游仍在补齐 5.x 的完整桌面/虚拟键盘/无障碍功能；逐窗口模式可用，
  但不要期待与 5.x 完全等价。
- 一键安装会替换上游签名的 `com.anlandnext`（签名不匹配时自动卸载旧版）。
  Anland host 没有需要保留的用户数据。
- Android 17 的桌面模式需要设备配置/输入设备触发；crDroid 的具体开关需真机确认。
- Anland 的 `auto_attach` 默认关闭；应用内一键配置会打开它。

### 一键安装失败

设置页会显示具体步骤和错误。常见原因：

- 下载失败：只有本地开发构建才需要访问 GitHub；若提示 `Unable to resolve host`，
  检查设备 DNS/代理，或改用 Release 版 APK（组件内嵌，无需联网）。
- 校验失败：Release 的 `SHA256SUMS.txt` 与文件不一致，安装会中止（不会执行 root）。
- 刷模块失败：确认 root 管理器是 KernelSU/SukiSU（`ksud`）、Magisk 或 APatch；
  Magisk/APatch 的模块兼容性未在真机验证。
- 容器会话失败：检查容器是否已创建、是否 Debian/Ubuntu、能否 `apt-get update`。
  应用会自动把宿主机 `/data/local/tmp/awl` 挂载到容器 `/run/anland`
  （写入 `container.config` 的 `bind_mounts`，原文件备份为
  `container.config.droiddesk.bak`，改动后容器会重启）；也可以手动用
  `droidspaces -B /data/local/tmp/awl:/run/anland start` 添加。
  `anland-session` 是 systemd 用户服务：容器的 PID 1 必须是 systemd
  （用 `droidspaces --config ... start` 启动，而不是 `run` 进 shell），并且容器内
  有 `libpam-systemd`。设置页出现「容器内未安装 anland-session」或容器会话失败时
  可以点 **重试配置容器会话**，只重跑容器步骤；失败信息会附带用户服务
  `/run/user/<uid>/anland-session.log` 的尾部，直接显示 Xwayland/会话失败原因。
  如果刚刷入或更新 root 模块，先重启设备（Anland daemon 重启后才会创建
  `/run/anland/wayland-0`），再重试容器会话；主机侧 APK/模块保留。
- 安装后仍未生效：root 模块需要重启；重启后再点一次 **一键配置**。

### 设置里 Anland 相关项一直是红色

先区分 Android 权限和 Anland 运行环境：

```sh
su -c 'ls -ld /data/adb/modules/anland-awl; ls -l /data/adb/modules/anland-awl/config.json /data/adb/modules/anland-awl/waylandbridge; pidof waylandbridge; tail -n 40 /data/local/tmp/awl_daemon.log'
```

- `/data/adb/modules/anland-awl` 不存在 → Anland root 模块没刷入，或刷入后没重启。
  host APK 单独安装不会提供 daemon。
- 目录存在但 `waylandbridge` 不存在/不可执行 → Anland 模块不完整，重新刷 `anland-awl.zip`。
- daemon 不在运行 → 看 `awl_daemon.log`；常见原因是 SELinux/root 管理器不是
  KernelSU/SukiSU，或模块刷入后没有重启。
- `Droidspaces` 显示红色但容器列表正常 → 旧版 DroidDesk 只查 `PATH`；0.1.6 起会同时
  检查 `/data/local/Droidspaces/bin/droidspaces`。
- 用 `am` 启动窗口后再 `am task resize`，首次打开可能有一帧全屏/默认尺寸。
- 关闭单个 Anland 窗口不能 `am force-stop com.anlandnext`（会关掉所有 Linux 窗口），需要 LSPosed/Anland binder 接口，当前版本暂不提供单窗口关闭。
- 任务栏目前属于 HOME Activity，最大化窗口会遮住它；系统级悬浮任务栏在路线图中。
