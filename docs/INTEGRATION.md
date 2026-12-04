# 上游集成说明

本文记录 DroidDesk 依赖的 Droidspaces / Anland 接口与真机命令，便于联调。

## 1. Droidspaces

仓库：<https://github.com/ravindu644/Droidspaces-OSS>（GPL-3.0）

### 1.1 工作区

```
/data/local/Droidspaces/
├── Containers/<name>/container.config
└── ...
```

### 1.2 常用命令

```sh
# 当前运行中的容器（JSON；旧版本为 CONT_<name>=<pid> 行）
droidspaces show --format

# 容器 init PID，未运行输出 NONE
droidspaces -n <name> pid

# 从持久配置启动（会走 systemd/OpenRC）
droidspaces --config /data/local/Droidspaces/Containers/<name>/container.config start

# 停止
droidspaces -n <name> stop

# 在容器内执行（run 的参数会交给容器内 sh -c）
droidspaces -n <name> run 'id'
```

DroidDesk 的 `DsCli` 用 base64 包裹容器内脚本，避免多层引号转义：

```sh
droidspaces -n '<name>' run "$(echo <BASE64> | base64 -d)"
```

### 1.3 Anland 相关约定

- 宿主机 `/data/local/tmp/awl` bind mount 到容器 `/run/anland`
  （Droidspaces `container.config` 的 `bind_mounts`）。应用内安装会检查并自动
  追加 `bind_mounts=/data/local/tmp/awl:/run/anland`：需要先停止容器，原配置
  备份为 `container.config.droiddesk.bak`，写入后重新启动；已有同目标挂载时
  不会改动。也可以用 `droidspaces -B /data/local/tmp/awl:/run/anland start`。
- 容器内启动环境：
  - `XDG_RUNTIME_DIR=/run/anland`
  - `WAYLAND_DISPLAY=wayland-0`
  - `XDG_SESSION_TYPE=wayland`
  - `MESA_LOADER_DRIVER_OVERRIDE=kgsl`
  - `GALLIUM_DRIVER=kgsl`
  - `FD_FORCE_KGSL=1`
- 桌面用户会话：`anland-session.service`，发布 `~/.anlandx`（X display）和 `~/.anlandx-env`
- 应用通过 `systemd-run --user --unit app-<exe>-<ts>` 启动，避免 root 运行 GUI 应用

### 1.4 内核/ROM 要求

- root（KernelSU / SukiSU 推荐；Magisk/APatch 需 daemon mode）
- 命名空间、cgroup v1/v2、seccomp
- 主线内核通常已满足；Droidspaces 设置页有需求检查器

## 2. Anland 6.x

仓库：<https://github.com/SuperTurtleDev/anland>（GPL-3.0，`main` 分支为 6.x）

DroidDesk 维护的 fork：<https://github.com/Yousaling0624/anland>
（分支 `droiddesk`，只增加打包/签名工作流）。构建产物发布在滚动 prerelease
`droiddesk-latest`，同时会被 DroidDesk 的 release job 附带发布。

### 2.1 组成与获取

| 组件 | 位置 | 作用 |
| --- | --- | --- |
| `waylandbridge` | `/data/adb/modules/anland-awl/` | root daemon：Wayland 协议 + GPU 渲染 |
| host APK | `com.anlandnext` | 每个窗口一个 `AwlWindowActivity`，**单独安装不提供 daemon** |
| root 模块 | `/data/adb/modules/anland-awl` | 刷入 `anland-awl.zip` 并重启后才有 `waylandbridge` |
| `anlandx` | 容器内 | Xwayland + mini-wm + session D-Bus |
| pulse | 宿主机 | PulseAudio → Android 音频 |

获取方式：

1. **应用内一键安装（推荐）**：DroidDesk 设置 → **一键安装并配置**。
   Release 版 APK 已内嵌 `assets/anland/` 下的 `anland-wayland.apk`、
   `anland-awl.zip`、`anlandx.tar.gz` 和 `SHA256SUMS.txt`，安装时逐个校验
   SHA-256 后再执行 root 操作，全程无需联网。本地开发构建没有内嵌文件，会
   回退到
   `https://github.com/Yousaling0624/anland/releases/download/droiddesk-latest/`
   下载同一批文件。
2. **DroidDesk Release**：每个 DroidDesk prerelease 都附带同一批文件，可离线取用。
3. **自行构建**：`git clone` fork 的 `droiddesk` 分支后运行 `make`（见上游 README）。

签名：fork CI 用固定 keystore（secret `ANLAND_KEYSTORE_BASE64`，别名/密码
`anland`）签名，保证覆盖升级。上游签名的 Anland APK 与 DroidDesk 构建签名不同，
一键安装会在 `INSTALL_FAILED_UPDATE_INCOMPATIBLE` 时自动卸载旧版后再装。

### 2.1.1 自动安装流程

`app/src/main/java/com/droiddesk/AnlandInstaller.kt`：

1. 读取 `SHA256SUMS.txt`（优先用 APK 内置副本，开发构建才下载），解析
   `sha256sum` 输出（兼容 `./name` 和 `*name`）。
2. 优先复制 `assets/anland/` 的内置组件，缺失时再从 Release 下载；逐个校验
   64 位十六进制 SHA-256，任一失败立即中止，不执行 root。
3. 通过 root 把文件复制到 `/data/local/tmp/droiddesk-anland/`
   （`RootShell.quote` 处理路径）。
4. `pm install -r -d` 安装 host APK；签名不匹配时 `pm uninstall` 后重试。
5. 依次尝试 `ksud module install`、`/data/adb/ksud`、`magisk --install-module`、
   `apd module install`，并检查 `/data/adb/modules/anland-awl/module.prop`。
6. 把 `anlandx.tar.gz` 复制到 `/data/local/tmp/awl/`（容器内 `/run/anland/`）。
7. 如果选中了容器：必要时启动容器，在容器内选择桌面用户（设置里的启动用户，
   或第一个 UID 1000–59999），安装 Debian/Ubuntu 构建依赖（含 `libpam-systemd`），
   解压 anlandx，以该用户运行 `setupanlandx.sh`。安装器还会写入
   `anland-session.service.d/10-droiddesk-wayland.conf`，把服务的
   `WAYLAND_DISPLAY` 固定为 daemon socket 名 `wayland-0`：会话脚本会把应用侧
   别名 `wayland-anland` 写进 systemd 用户环境，重启时若不固定会拿它去找
   `/run/anland/wayland-anland`，导致服务永远启动失败。非 Debian/Ubuntu、
   容器 PID 1 不是 systemd 或 setup 失败时只记为警告，并保留日志尾部供设置页显示。
   容器内失败可以在设置页点「重试配置容器会话」单独重跑，不必重装主机组件。
8. 调用 `DeviceSetup.apply()` 写 freeform / `auto_attach` 并尝试启动 daemon。
9. 返回 `rebootRequired=true`；设置页显示「重启设备以生效」。

容器依赖（gcc、libc6-dev、libx11-dev、libxcomposite-dev、xwayland、libcap-dev、
meson、ninja-build、libpam-systemd、libgl1-mesa-dri、libgbm1 等）会自动
`apt-get install`。`libc6-dev` 必须显式列出：`gcc` 只 Recommends 它，配合
`--no-install-recommends` 会被跳过，导致 `Xlib.h` 找不到 `sys/types.h`。
容器默认通常只有 `deb` 源；脚本会先启用 `deb-src` 再执行
`apt-get build-dep xwayland`，以便编译打过补丁的 Xwayland——anland 合成器需要
补丁版，系统 Xwayland 会挂起或崩溃。安装后脚本会逐个用 `dpkg -s` 复查并打印
缺失包名。会话服务失败时会附带 `/run/user/<uid>/anland-session.log` 的尾部，
直接给出 Xwayland/会话启动失败的原因。GPU 专用的
mesa-for-android-container 包需要按发行版选择，暂不自动下载。

`anland-session` 是 systemd **用户**服务：容器必须由 systemd 作为 PID 1 启动
（用 `droidspaces --config ... start`，不要用 `run` 直接进 shell），并且
`libpam-systemd` 可用。缺少这些时设置页会显示「容器内未安装 anland-session」，
点「重试配置容器会话」会重新执行并显示容器日志尾部。

### 2.1.2 版本差异（重要）

| | Anland 5.x | Anland 6.x |
| --- | --- | --- |
| 模式 | 整块 Linux 桌面串流 | 每个 Wayland toplevel 一个 Android Activity |
| 模块 | `anland-daemon`（`display_daemon`） | `anland-awl`（`waylandbridge`） |
| APK | `com.anland.consumer` | `com.anlandnext` |
| 配置 | 无 `auto_attach` | `config.json` 的 `auto_attach` |
| DroidDesk | 只能作为一个整桌面窗口 | 逐窗口映射到任务栏 |

DroidDesk 的 Linux 窗口管理、`AwlWindowActivity` 识别、`auto_attach` 都按 6.x 实现；
5.x 不在支持范围内。

### 2.2 配置

`/data/adb/modules/anland-awl/config.json`：

```json
{
  "zoom": 100,
  "init_w": 800,
  "init_h": 600,
  "scale_mode": 0,
  "xwayland_scale": 1,
  "auto_attach": 1,
  "sc_enabled": 1,
  "runtime_dir": "/data/local/tmp/awl",
  "socket_listen": 1
}
```

- **`auto_attach` 必须为 1**：否则 daemon 只创建 Wayland 窗口，不会自动 `am start` host Activity；DroidDesk 的 Linux 应用点击后不会出现窗口。
- `sc_enabled=1`：SurfaceControl 合成，移动略慢、GPU 开销低；`0`：EGL 合成，移动平滑。
- `runtime_dir` 默认 `/data/local/tmp/awl`，不要随意改（Droidspaces 的 bind mount 与之对应）。
- 修改后需要重启 daemon（或重启设备）：

```sh
su -c 'pkill -f "[w]aylandbridge"; sh /data/adb/modules/anland-awl/service.sh'
```

DroidDesk 设置里的 **一键安装并配置**（组件已安装时是 **一键配置**）会写入上面这些值并重启 daemon；`scripts/setup-device.sh`
只是 adb / headless 备用路径。

### 2.3 daemon attach 命令

Anland 源码 `services/waylandbridge/waylandbridge.cpp` 中：

```sh
am start -n <AWL_WIN_ACT> -d 'anland://win/<id>' \
  --el id <id> --es title '<title>' -f 0x90000000
```

DroidDesk 目前不直接调用它，而是让 daemon 自动 attach。后续若要做「窗口列表 → 手动 attach」，需要实现 Anland 的 binder 客户端（`libawl`）或解析 daemon 的 window list。

### 2.4 真机检查

```sh
# daemon 是否运行
su -c 'pidof waylandbridge; test -S /data/local/tmp/awl/wayland-0 && echo socket-ok'

# host APK 是否安装
pm list packages | grep com.anlandnext

# 容器内 session
su -c "droidspaces -n <name> run 'pgrep -af anland-session; cat ~/.anlandx 2>/dev/null'"

# 当前窗口任务
su -c 'am stack list'

# Anland 日志
su -c 'tail -100 /data/local/tmp/awl_daemon.log'
```

## 3. Android 17 窗口命令

```sh
# 启动到 freeform
am start -W --windowingMode 5 -n <pkg>/<activity>

# 任务列表
am stack list

# 聚焦 / 调整大小
am task focus <taskId>
am task resize <taskId> <left> <top> <right> <bottom>

# 强制可调整大小（0=unresizeable, 1=resizeable, 2=resizeable-via-sdk, 3=forced）
am task resizeable <taskId> 3

# 关闭普通应用（会杀掉该包所有任务）
am force-stop <pkg>
```

全局设置：

```sh
settings put global enable_freeform_support 1
settings put global force_resizable_activities 1
```

桌面模式相关（AOSP 17）：

```sh
getprop ro.build.characteristics
dumpsys window | grep -i -E 'desktop|freeform'
dumpsys activity activities | grep -i -E 'Desk|freeform'
```

AOSP 17 的 `DesktopDisplayModeController` 会在「触控板 + 物理键盘」「外接显示器」「laptop lid」等条件下进入 desktop-first。MateBook E Go 的键盘/触控板是否被识别为内置设备需要实测。

## 4. LSPosed

- 模块 APK：`com.droiddesk`（与桌面 Shell 是同一个 APK，不再单独安装）
- 入口类：`com.droiddesk.lsposed.DroidDeskModule`（`assets/xposed_init`）
- 作用域：`android`（system_server，LSPosed UI 中为 **系统框架**）
- 推荐作用域：manifest `xposedscope` → `@array/xposed_scope`，其中只有 `android`；
  LSPosed 会映射为 System Framework 并默认勾选
- 启用后需要重启（或至少重启 system_server/设备）
- 日志：

```sh
adb logcat -s LSPosed-Bridge DroidDeskHooks
```

模块只对 `com.droiddesk` 的 UID 放行任务权限；如果修改包名，需要同步 `PermissionHooks.TRUSTED_PACKAGE`。

## 5. 已知兼容性问题

1. **Anland 5.x vs 6.x**：5.x 是「整个 Linux 桌面一个 Android 窗口」的旧协议；本项目按 6.x 的「每窗口一个 Activity」设计。安装前确认：

   ```sh
   pm path com.anlandnext
   ls /data/adb/modules/anland-awl
   ```

   如果没有 `com.anlandnext`，说明是 5.x / 旧版，需要先升级 Anland。

2. **`am stack` 在新版本可能被标记 deprecated**：Android 17 仍保留 `stack`/`task` 子命令；若 crDroid 移除，改用 `dumpsys activity activities` 解析 + LSPosed 直接调用 `ActivityTaskManager`。

3. **SELinux**：`su -c am start` 通常以 `u:r:su:s0` 运行，能访问 ActivityManager；如果 crDroid 限制了 su 域，可用 LSPosed 模块直接在 system_server 内调用。

4. **Anland 窗口首帧尺寸**：daemon `am start` 没有 `--windowingMode` / bounds，依赖桌面模式默认值。DroidDesk 会在任务出现后 resize。
