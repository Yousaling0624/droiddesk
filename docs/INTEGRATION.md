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

### 2.1 组成

| 组件 | 位置 | 作用 |
| --- | --- | --- |
| `waylandbridge` | `/data/adb/modules/anland-awl/` | root daemon：Wayland 协议 + GPU 渲染 |
| host APK | `com.anlandnext` | 每个窗口一个 `AwlWindowActivity` |
| `anlandx` | 容器内 | Xwayland + mini-wm + session D-Bus |
| pulse | 宿主机 | PulseAudio → Android 音频 |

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

DroidDesk 设置里的 **一键配置** 会写入上面这些值并重启 daemon；`scripts/setup-device.sh`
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
