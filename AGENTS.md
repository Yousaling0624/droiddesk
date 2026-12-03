# AGENTS.md

给在本仓库工作的自动化代理 / 贡献者的说明。

## 项目定位

DroidDesk 是一个 Android 桌面 Shell：Android 应用和 Linux 应用都以 freeform
窗口运行。Linux 侧由 Droidspaces 提供容器，Anland 6.x 把每个 Wayland/X11
toplevel 映射成原生 Android Activity；root 命令层负责启动、缩放、聚焦，LSPosed
模块负责任务权限与 Anland 强制窗口化。

- 目标设备：MateBook E Go（arm64），crDroid / Android 17，主线 Linux 内核
- 许可证：GPL-3.0；修改上游移植代码时必须保留 `NOTICE` 与文件头署名
- 运行时尚未在真机验证，不要在文档/Release 中声称"已可用"

## 目录

| 路径 | 内容 |
| --- | --- |
| `app/` | Kotlin + Compose 桌面 Shell、root 命令层、Droidspaces/Anland 集成 |
| `app/src/main/java/com/droiddesk/linux/` | 移植自 anland-shell 的后端代码（GPL-3.0） |
| `app/src/main/java/com/droiddesk/lsposed/` | 内置 LSPosed 模块（Java + Xposed API 82，与桌面共用 APK） |
| `app/src/main/java/com/droiddesk/DeviceSetup.kt` | 应用内一键配置、Anland 环境安装与状态检测 |
| `app/src/main/java/com/droiddesk/AnlandInstaller.kt` | 下载/校验/安装 Anland APK、root 模块、anlandx |
| `scripts/` | 构建、部署、adb 备用初始化 |
| `docs/` | 架构、集成、路线图 |

## 迭代与发布

- 改动范围：`app/`、`scripts/`、`docs/`、构建配置
- 验证命令：
  ```bash
  export JAVA_HOME="$HOME/.local/share/jdk-21"
  export ANDROID_HOME="$HOME/android-sdk"
  ./gradlew testDebugUnitTest lintDebug assembleDebug
  ```
- 纯逻辑（解析、边界计算、状态转换）必须放在可单测的类中并补单测；
  不删除、跳过或削弱已有测试。
- 部署：`scripts/deploy.sh` 安装 debug APK；设备配置优先用应用内「一键安装并配置」，
  `scripts/setup-device.sh` 仅作 adb / headless 备用。LSPosed 模块授权必须由用户手动完成。
- 发布：push `main` → `.github/workflows/release.yml` → GitHub Actions 构建并发布
  prerelease（`v0.1.<run_number>`）
- Anland 集成：`SuperTurtleDev/anland` 的 fork（当前账号下的 `anland` 仓库，
  分支 `droiddesk`）由独立工作流构建并发布到 `droiddesk-latest`；
  DroidDesk 的 `release.yml` 会下载这些文件，内嵌进 APK 的
  `assets/anland/`，同时附加到自己的 Release。
  更新 Anland 需要先更新 fork 分支并等构建完成，再触发 DroidDesk 发布。
- 应用内一键安装优先使用 APK 内置的 Anland 组件（Release 版离线可用），
  开发构建才回退到从 `droiddesk-latest` 下载；两条路径都必须先校验
  `SHA256SUMS.txt`，校验失败不得执行任何 root 命令。
- 版本：CI 注入 `0.1.<run_number>`；禁止手改版本号、手打 tag、手写 Release
- 产物：`DroidDesk-<version>.apk`（单 APK：桌面 + LSPosed 模块）、`SHA256SUMS.txt`
- CI 触发路径：`app/**`、Gradle 配置、workflow 自身；纯文档改动不发版
- 签名：keystore 与密码只存在 GitHub Actions secrets
  （`DROIDDESK_KEYSTORE_BASE64`、`DROIDDESK_KEYSTORE_PASSWORD`），
  本地没有这些环境变量时只构建 debug 包，不生成可发布签名
- 发布前置：构建、单测、lint 全绿；不在失败时创建 tag/Release
- 需要先问用户：改签名策略、改 applicationId、上架应用商店、删除 tag/Release、
  force push 或改写 `main`

## 代码约定

- 用户可见文案用中文；日志/异常信息给出下一步操作，而不只是错误码。
- 不新增运行时依赖或框架（尤其是窗口管理器、Compose 之外的 UI 框架）。
- root 命令必须经由 `RootShell`，并保持参数引用（`RootShell.quote`），不要拼接未转义输入。
- 下载外部文件时使用 HTTPS，校验 Release 的 SHA-256 后才能交给 root 安装；
  不新增运行时依赖（下载使用 `HttpURLConnection`，不引入 OkHttp 等）。
- LSPosed 权限 hook 只对 `com.droiddesk` 生效，不得扩大白名单；hook 类只能依赖
  Android framework 与 Xposed API，不得引用 Compose/应用类，保证 system_server 可加载。
- 单 APK 依赖 `assets/xposed_init` 与 manifest 的 `xposedmodule` 元数据，不要移除。
- 推荐作用域由 manifest 的 `xposedscope` 指向 `@array/xposed_scope` 声明，内容必须是
  `android`（LSPosed 会映射为 System Framework）；不要改成 `system` 或加入 Anland 包。
- 不提交 `local.properties`、`.gradle/`、`build/`、keystore、截图或 adb 抓包。
- Commit 信息以用户视角描述改动，结尾附：
  `Co-Authored-By: Claude Code <noreply@anthropic.com>`
