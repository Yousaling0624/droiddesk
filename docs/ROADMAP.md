# 路线图

## M0 — 项目骨架（当前）

- [x] 单 APK：桌面 Shell + LSPosed 模块（manifest 元数据 + `assets/xposed_init`）
- [x] Compose 桌面 Shell：应用网格、Android/Linux 分组、任务栏
- [x] root 命令层：`am` 窗口化启动、任务列表、resize/focus
- [x] Droidspaces `.desktop` 读取与启动
- [x] 应用内一键配置 + 启动时自动修复
- [x] 应用内一键安装 Anland 环境（APK + root 模块 + anlandx，SHA-256 校验）
- [x] Anland fork 的独立构建/发布，产物随 DroidDesk Release 分发
- [x] adb / headless 初始化脚本（备用）
- [ ] 真机编译/安装验证

## M1 — 真机可用

- [ ] 确认 crDroid Android 17 的 Desktop Windowing 状态
- [ ] Android 应用稳定进入 freeform、默认 bounds 正确
- [ ] Anland 窗口自动出现并可 resize
- [ ] 验证应用内一键安装（KernelSU/SukiSU、Magisk、APatch）
- [ ] 任务栏正确区分 Android / Linux 窗口
- [ ] 单窗口关闭（LSPosed `removeTask` 或 Anland binder）
- [ ] 图标：Android 应用图标、Linux `.desktop` 图标
- [ ] 容器自动启动、anland-session 自动拉起
- [ ] 错误提示与日志（启动失败、容器未运行、Anland 未安装）

## M2 — 桌面体验

- [ ] 系统级悬浮任务栏（窗口最大化仍可见）
- [ ] 窗口最小化 / 恢复 / 贴边 / 全屏
- [ ] 窗口位置与大小持久化
- [ ] 应用搜索、最近使用、固定到任务栏
- [ ] 壁纸与主题
- [ ] 多显示器 / 分辨率变化

## M3 — 无感 Linux

- [ ] Linux 应用注册为 Android 桌面快捷方式
- [ ] 文件关联：Android 文件用 Linux 应用打开，反之亦然
- [ ] 剪贴板 / 拖放 / 通知 / 音频统一
- [ ] Linux 应用窗口首帧即正确 bounds（LSPosed `ActivityOptions`）
- [ ] 窗口标题栏与 Android caption bar 统一（或隐藏原生 caption）
- [ ] 容器生命周期与桌面会话绑定
- [ ] 开机自启、崩溃恢复

## M4 — 产品化

- [ ] 首次启动向导（检测 root / LSPosed / Droidspaces / Anland）
- [ ] 兼容性检查与自动修复
- [ ] OTA/升级不破坏容器
- [ ] 多容器 / 多发行版
- [ ] 性能（任务栏轮询改为 binder 事件、GPU 合成策略）
