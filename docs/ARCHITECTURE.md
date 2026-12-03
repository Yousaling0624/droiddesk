# DroidDesk 架构设计

> 状态：草案 v0.1（2026-12）。所有 Android 17 / crDroid 行为都需要真机验证。

## 1. 设计原则

1. **不重写窗口系统**：优先复用 Android 17 的 Desktop Windowing（`Desk` root task + freeform leaf task）。DroidDesk 只做桌面壳、启动器、任务栏和策略。
2. **Linux 窗口是 Android 窗口**：不把整个 Linux 桌面塞进一个 SurfaceView。Anland 6.x 已经做到「每个 `xdg_toplevel` = 一个 Activity = 一个 Android 任务」，我们只负责启动和编排。
3. **特权集中、权限最小化**：`su` 命令层只做 Droidspaces / `am` / 配置读写；LSPosed 只 hook 必要的系统权限与窗口策略，不接管整个 SystemUI。
4. **先能用，再无缝**：第一版允许「先全屏/默认尺寸，再 resize」的一帧瑕疵；后续用 `ActivityOptions.setLaunchBounds` / LSPosed 消除。
5. **GPL-3.0**：与 Droidspaces、Anland、anland-shell 保持一致。

## 2. 组件

### 2.1 `app` — DroidDesk Shell

- 默认 HOME Activity：壁纸、桌面图标、应用抽屉、任务栏。
- `DesktopViewModel`：聚合 Android 应用、Linux 应用、运行中任务。
- `RootShell`：`su -c` 执行命令，捕获 stdout/stderr，超时保护。
- `TaskManager`：窗口化启动、任务列表、focus、resize、force-stop。
- `linux/`：从 anland-shell 移植的 Droidspaces 后端（容器发现、`.desktop` 解析、启动环境）。
- `SettingsStore`：容器名、启动用户、默认窗口 bounds、自定义环境变量、启动时自动修复。
- `DeviceSetup`：应用内执行 `settings put` / Anland 配置写入 / daemon 重启，并提供状态检测；
  与 `scripts/setup-device.sh` 等价，日常用户不需要 adb。

第一版中任务栏是 HOME Activity 的一部分。后续会改成 `TYPE_APPLICATION_OVERLAY` 的系统悬浮层，保证窗口最大化时仍可见。

### 2.2 `app/.../lsposed` — 内置 LSPosed 模块

LSPosed 模块与桌面 Shell 是**同一个 APK**（`com.droiddesk`）。manifest 中的
`xposedmodule` 元数据和 `assets/xposed_init` 让 LSPosed 识别它；hook 类只依赖
Android framework / Xposed API，不引用 Compose，因此可以在 system_server 中加载。

作用域：`android`（system_server，LSPosed UI 中显示为 **系统框架** / System Framework）。
APK 通过 manifest 的 `xposedscope` 元数据把该作用域声明为「推荐作用域」；LSPosed
通常会自动选中，用户仍可在 Manager 中确认。模块启用仍需手动操作并重启；这是
LSPosed 的安全边界，应用内一键配置无法代替。

第一版 hook：

| Hook | 目的 |
| --- | --- |
| `ActivityTaskManagerService.enforceTaskPermission` | 允许 DroidDesk UID 调用任务管理 API |
| `ActivityTaskManagerService.checkPermission` | 同上（`MANAGE_ACTIVITY_TASKS` 等） |
| `ActivityManagerService.checkComponentPermission` | 同上（`REMOVE_TASKS`、`REORDER_TASKS` 等） |
| `ActivityStarter.setInitialState`（after） | 把 `com.anlandnext` 的窗口强制为 freeform |

第三项只对白名单 UID（DroidDesk 包）放行，不改变其他应用的权限结果。

后续 hook 方向：

- `ActivityOptions.setLaunchBounds`：Linux 窗口首帧就出现在正确位置。
- `Task` / `WindowContainer`：自绘标题栏、贴边、最小化动画。
- `SystemUI` / `Launcher3`：隐藏原生 caption bar / 接管任务栏（视 crDroid 行为而定）。
- Anland host Activity：注入图标、标题、进程信息，改进任务栏映射。

### 2.3 上游集成

- **Droidspaces**：通过 CLI（`droidspaces show --format`、`-n <name> start/pid/run`）调用，不链接其代码。
- **Anland**：
  - 宿主机侧：`waylandbridge` root daemon、`com.anlandnext` host APK。
  - 容器内：`anland-session`（Xwayland + mini-wm）、`~/.anlandx-env`。
  - Droidspaces 通过 bind mount 把 `/data/local/tmp/awl` 映射到容器 `/run/anland`。
  - Linux 应用启动环境必须包含 `XDG_RUNTIME_DIR=/run/anland`、`WAYLAND_DISPLAY=wayland-0`、KGSL/Mesa 变量（已由移植的 `DsCli` 提供）。
  - 组件由 DroidDesk 维护的 Anland fork（分支 `droiddesk`）构建，发布在
    `droiddesk-latest` 并随 DroidDesk Release 附带。
  - `AnlandInstaller` 在应用内完成下载、SHA-256 校验、APK 安装、root 模块刷入
    （ksud/Magisk/apd）和容器会话配置；刷模块后必须重启才能加载 SELinux 与开机服务。
  - 安装是幂等的：已安装时「一键配置」只补写设置，不重复下载。

## 3. Android 窗口化

### 3.1 启动

```sh
am start -W --windowingMode 5 -n <package>/<activity>
```

`--windowingMode 5` 即 `WINDOWING_MODE_FREEFORM`。如果设备已进入桌面模式，任务会落入 `Desk` root task；否则会创建/复用 freeform root task。

### 3.2 查询

```sh
am stack list
```

输出包含每个 root task 及其子任务：

```
RootTask id=... bounds=... displayId=0 userId=0
 configuration={... winMode=5 ...}
  taskId=42: com.example/.MainActivity bounds=[100,100][900,700] userId=0 visible=true topActivity=...
```

DroidDesk 解析 `taskId / bounds / topActivity`，并过滤自己的 HOME、SystemUI、Launcher、输入法等任务。

### 3.3 编排

```sh
am task focus <taskId>
am task resize <taskId> <left> <top> <right> <bottom>
am task resizeable <taskId> <mode>
am force-stop <package>
```

- 首次启动：`am start` 后延迟 300–800ms，查到新 task 再 resize。
- 默认 bounds：屏幕可用区域（扣除任务栏）内层叠偏移。
- 单窗口关闭：`am` 没有 leaf task remove；当前对普通 Android 应用用 `am force-stop`，对 Anland 暂不提供（会杀掉所有 Linux 窗口）。后续用 LSPosed/Anland binder 的 `removeTask`。

### 3.4 Desktop mode 依赖

AOSP 17 的桌面模式由 WM Shell 的 `DesktopStateImpl` / `DesktopDisplayModeController` 控制，触发条件包括键盘 + 触控板、外接显示器、laptop lid 等。MateBook E Go 是二合一设备，理论上满足条件。crDroid 是否启用相关 config/aconfig 需要在设备上确认：

```sh
adb shell dumpsys window | grep -i desktop
adb shell dumpsys activity activities | grep -i -E 'Desk|freeform'
adb shell settings get global enable_freeform_support
adb shell settings get global force_resizable_activities
```

若 crDroid 未启用桌面模式，DroidDesk 仍可通过 `--windowingMode 5` 创建 freeform 任务，但任务栏/窗口装饰将由 AOSP 默认行为决定。

## 4. Anland 窗口映射

Anland 6.x 的 daemon 在创建 Wayland 窗口时执行：

```sh
am start -n com.anlandnext/com.anlandnext.awl.AwlWindowActivity \
  -d anland://win/<id> --el id <id> --es title '<title>' -f 0x90000000
```

关键点：

- `auto_attach` 默认 `0`。DroidDesk 初始化脚本把它改成 `1`，否则窗口创建后不会自动拉起 host Activity。
- host Activity 使用 `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_NEW_DOCUMENT`，每个窗口独立 task。
- 任务栏通过 `topActivity` 包含 `com.anlandnext` 识别 Linux 窗口。
- Linux 窗口标题/图标由 Anland 通过 `setTaskDescription` 设置；`am stack list` 拿不到标题，后续需要 LSPosed 或 Anland binder 的 window list。

## 5. 启动 Linux 应用

```
用户点击 Linux 应用
  → 检查 Droidspaces 容器（必要时 start + 轮询 pid）
  → 检查 anland-session（~/.anlandx / ~/.anlandx-env）
  → DsCli.launchApp(container, exec, user, env)
      → droidspaces -n <name> run <base64 shell>
      → systemd-run --user --unit app-<exe>-<ts>
  → Wayland client 连接 waylandbridge
  → daemon am start host Activity
  → DroidDesk 轮询 am stack list，发现新 task 并 resize
```

Chromium/Electron 拒绝 root 运行，因此默认使用容器内第一个非 root 用户（`DsCli.autoUser`）。用户可在设置中覆盖。

## 6. 安全边界

- Droidspaces 是特权容器运行时，不是安全沙箱。不要在容器里运行不受信任代码。
- LSPosed 权限放行只针对 DroidDesk 的 UID；但 DroidDesk 本身拥有 root 能力，因此 DroidDesk 的代码/更新必须可信。
- 应用内「一键配置」与 `scripts/setup-device.sh` 都会修改系统设置和 Anland 配置；
  会重启 Anland daemon（现有 Linux 窗口关闭）。
- 应用内「一键安装」需要 `INTERNET` 权限，只从 HTTPS GitHub Release 下载
  Anland 组件，并在任何 root 命令前用 Release 的 `SHA256SUMS.txt` 校验；
  校验失败立即中止。HTTPS 提供传输完整性，发布权限仍由 GitHub 仓库控制。
- APK 安装使用 `pm install`，模块刷入使用 `ksud` / `magisk` / `apd`；
  两者都以 root 执行，等同于用户手动安装同一文件。
- LSPosed 模块授权无法由应用自动完成，必须由用户在 LSPosed Manager 中启用并重启。
- 不把 `su` 密码、签名密钥、设备序列号提交到仓库。

## 7. 待验证清单

1. crDroid Android 17 是否默认启用 Desktop Windowing / Desk。
2. MateBook E Go 的键盘/触控板是否被识别为内置输入设备并触发 desktop-first。
3. `am stack list` 在 crDroid 17 上的实际输出格式。
4. Anland 6.x 的 host Activity 是否进入 freeform；若否，LSPosed hook 是否生效。
5. `auto_attach=1` 后，多个 Linux 窗口是否稳定、是否能被 resize。
6. `am task resize` 对 non-resizeable Android 应用的行为；是否需要 `force_resizable_activities` / `am task resizeable`。
