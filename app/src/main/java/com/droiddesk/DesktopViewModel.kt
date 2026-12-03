package com.droiddesk

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.droiddesk.linux.ContainerState
import com.droiddesk.linux.DsCli
import com.droiddesk.model.AppKind
import com.droiddesk.model.LaunchableApp
import com.droiddesk.model.WindowTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class DesktopUiState(
    val loading: Boolean = true,
    val androidApps: List<LaunchableApp> = emptyList(),
    val linuxApps: List<LaunchableApp> = emptyList(),
    val containers: List<ContainerState> = emptyList(),
    val activeContainer: String = "",
    val tasks: List<WindowTask> = emptyList(),
    val section: AppKind? = null,
    val busy: Boolean = false,
    val rootOk: Boolean? = null,
    val setup: DeviceSetup.Status? = null,
    val setupBusy: Boolean = false,
    val anlandBusy: Boolean = false,
    val anlandStep: String? = null,
    val anlandProgress: Float? = null,
    val anlandReboot: Boolean = false,
    /** Container-session failure that must stay visible after the toast goes. */
    val anlandWarning: String? = null,
    val autoSetup: Boolean = false,
    val message: String? = null,
)

class DesktopViewModel(app: Application) : AndroidViewModel(app) {

    private val settings = SettingsStore(app)
    private val androidRepo = AndroidAppRepository(app)
    private val linuxRepo = LinuxRepository(settings)
    private val taskManager = TaskManager(app, settings)
    private val deviceSetup = DeviceSetup(app)

    private val _state = MutableStateFlow(
        DesktopUiState(
            activeContainer = settings.activeContainer,
            autoSetup = settings.autoSetup,
        )
    )
    val state: StateFlow<DesktopUiState> = _state.asStateFlow()

    private var pollJob: Job? = null

    init {
        viewModelScope.launch {
            val root = taskManager.isRootAvailable()
            _state.update { it.copy(rootOk = root) }
            if (!root) {
                _state.update { it.copy(loading = false, message = "未获得 root 权限（su 不可用）") }
                return@launch
            }
            refreshAll()
            startPolling()
            if (settings.autoSetup) {
                val repaired = deviceSetup.repairIfNeeded().getOrDefault(false)
                if (repaired) {
                    delay(800)
                    refreshSetup()
                    _state.update { it.copy(message = "已自动修复系统集成设置") }
                }
            }
        }
    }

    private fun startPolling() {
        if (pollJob != null) return
        pollJob = viewModelScope.launch {
            while (isActive) {
                val tasks = taskManager.listTasks()
                _state.update { it.copy(tasks = tasks) }
                delay(1500)
            }
        }
    }

    fun refreshAll() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            val android = withContext(Dispatchers.IO) { androidRepo.load() }
            val containers = linuxRepo.containers()
            val active = chooseContainer(containers)
            _state.update {
                it.copy(
                    androidApps = android,
                    containers = containers,
                    activeContainer = active,
                    loading = false,
                )
            }
            refreshLinuxApps()
            refreshTasks()
            refreshSetup()
        }
    }

    private fun chooseContainer(list: List<ContainerState>): String {
        val remembered = settings.activeContainer
        if (list.any { it.name == remembered }) return remembered
        val pick = list.firstOrNull { it.running() }?.name
            ?: list.firstOrNull()?.name
            ?: ""
        settings.activeContainer = pick
        return pick
    }

    fun refreshLinuxApps() {
        val container = _state.value.activeContainer
        viewModelScope.launch {
            if (container.isBlank()) {
                _state.update { it.copy(linuxApps = emptyList()) }
                return@launch
            }
            val result = linuxRepo.apps(container)
            if (result.isFailure) {
                _state.update { it.copy(linuxApps = emptyList()) }
                return@launch
            }
            val apps = result.getOrThrow().map { app ->
                LaunchableApp(
                    id = "linux:$container:${app.id}",
                    name = app.name,
                    kind = AppKind.LINUX,
                    icon = null,
                    linux = app,
                )
            }
            _state.update { it.copy(linuxApps = apps) }
        }
    }

    fun refreshTasks() {
        viewModelScope.launch {
            val tasks = taskManager.listTasks()
            _state.update { it.copy(tasks = tasks) }
        }
    }

    fun refreshSetup() {
        viewModelScope.launch {
            val status = deviceSetup.status()
            _state.update { it.copy(setup = status) }
            if (status.hostApk && status.moduleDir) checkContainerSession()
        }
    }

    /**
     * A green host-side status does not mean Linux apps can start: the
     * in-container anland-session is a separate systemd user service. Surface
     * its absence so Settings can offer the container-only retry.
     */
    private fun checkContainerSession() {
        val container = _state.value.activeContainer
        if (container.isBlank()) return
        viewModelScope.launch {
            val installed = withContext(Dispatchers.IO) {
                if (DsCli.pid(container) <= 0) null
                else DsCli.anlandxInstalled(container, settings.launchUser)
            }
            _state.update {
                it.copy(
                    anlandWarning = when {
                        installed == null -> it.anlandWarning
                        installed -> it.anlandWarning
                            ?.takeUnless { w -> w.contains("anland-session") }
                        else -> it.anlandWarning
                            ?: "容器内未安装 anland-session（Linux 应用需要它）"
                    },
                )
            }
        }
    }

    fun selectContainer(name: String) {
        settings.activeContainer = name
        _state.update { it.copy(activeContainer = name, linuxApps = emptyList()) }
        refreshLinuxApps()
    }

    fun selectSection(kind: AppKind?) {
        _state.update { it.copy(section = kind) }
    }

    fun startContainer() {
        val container = _state.value.activeContainer
        if (container.isBlank()) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val r = linuxRepo.ensureRunning(container)
            _state.update {
                it.copy(
                    busy = false,
                    message = r.exceptionOrNull()?.message,
                    containers = linuxRepo.containers(),
                )
            }
            refreshLinuxApps()
        }
    }

    fun launch(app: LaunchableApp) {
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val error = when (app.kind) {
                AppKind.ANDROID -> {
                    val component = app.androidComponent
                    if (component == null) {
                        "缺少组件信息"
                    } else {
                        val display = taskManager.screenBounds()
                        val bounds = settings.boundsFor(component.packageName)
                            ?: taskManager.defaultBounds(display, _state.value.tasks.size)
                        taskManager.launchAndroid(component, bounds).exceptionOrNull()?.message
                    }
                }

                AppKind.LINUX -> {
                    val linuxApp = app.linux
                    if (linuxApp == null) {
                        "缺少 Linux 应用信息"
                    } else {
                        val known = _state.value.tasks.filter { it.isLinux }.map { it.taskId }.toSet()
                        val r = linuxRepo.launch(_state.value.activeContainer, linuxApp)
                        if (r.isSuccess) {
                            delay(300)
                            taskManager.arrangeLinuxTasks(known, _state.value.tasks.size)
                            null
                        } else {
                            r.exceptionOrNull()?.message
                        }
                    }
                }
            }
            refreshTasks()
            _state.update { it.copy(busy = false, message = error ?: it.message) }
        }
    }

    fun focus(task: WindowTask) {
        viewModelScope.launch { taskManager.focus(task.taskId) }
    }

    fun close(task: WindowTask) {
        viewModelScope.launch {
            val r = taskManager.close(task)
            _state.update { it.copy(message = r.exceptionOrNull()?.message) }
            refreshTasks()
        }
    }

    fun consumeMessage() {
        _state.update { it.copy(message = null) }
    }

    fun setLaunchUser(value: String) {
        settings.launchUser = value.trim()
    }

    fun setLaunchEnv(value: String) {
        settings.launchEnv = value
    }

    fun launchUser(): String = settings.launchUser

    fun launchEnv(): String = settings.launchEnv

    /** One tap: freeform + resizable + Anland auto_attach + daemon restart. */
    fun applySetup() {
        if (_state.value.setupBusy || _state.value.anlandBusy) return
        val current = _state.value.setup
        if (current == null) {
            refreshSetup()
            return
        }
        // Nothing to configure until the components exist: install them first.
        if (!current.hostApk || !current.moduleDir) {
            installAnlandEnvironment()
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(setupBusy = true) }
            val r = deviceSetup.apply()
            if (r.isSuccess) {
                // service.sh starts the daemon in the background.
                delay(1_200)
                val s = deviceSetup.status()
                settings.autoSetup = true
                _state.update {
                    it.copy(
                        setupBusy = false,
                        setup = s,
                        autoSetup = true,
                        message = when {
                            !s.settingsReady ->
                                "freeform 设置写入失败，请检查 root 权限"
                            s.anland5Detected && !s.anlandConfigured ->
                                "检测到 Anland 5.x（整块桌面串流）。请先卸载 5.x（com.anland.consumer / anland-daemon），再点『安装 Anland 组件』安装 6.x"
                            !s.moduleDir ->
                                "已开启桌面窗口；未检测到 Anland 6.x root 模块，请点『安装 Anland 组件』重试"
                            !s.hostApk ->
                                "已开启桌面窗口；未安装 Anland host APK，请点『安装 Anland 组件』重试"
                            !s.autoAttach ->
                                "Anland 配置写入失败，请检查 /data/adb/modules/anland-awl/config.json"
                            !s.daemonRunning -> buildString {
                                append("配置已写入，但 Anland daemon 未启动")
                                if (s.daemonLog.isNotBlank()) append("：").append(s.daemonLog)
                            }
                            !s.socket ->
                                "Anland daemon 已启动，但 Wayland socket 未创建"
                            else -> "系统集成已开启：freeform + Anland auto_attach"
                        },
                    )
                }
            } else {
                _state.update { it.copy(setupBusy = false, message = r.exceptionOrNull()?.message) }
                refreshSetup()
            }
        }
    }

    /**
     * One-tap Anland environment install. Also used by [applySetup] when the
     * host APK or root module is missing. The container step is best-effort;
     * the module always needs a reboot, surfaced through [DesktopUiState.anlandReboot].
     */
    fun installAnlandEnvironment() {
        if (_state.value.anlandBusy || _state.value.setupBusy) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    anlandBusy = true,
                    anlandStep = "准备安装 Anland 环境…",
                    anlandProgress = null,
                    anlandReboot = false,
                    message = null,
                )
            }
            val current = _state.value
            val r = deviceSetup.installAnland(
                container = current.activeContainer,
                user = settings.launchUser,
                onStep = { step -> _state.update { it.copy(anlandStep = step) } },
                onProgress = { p -> _state.update { it.copy(anlandProgress = p) } },
            )
            val s = deviceSetup.status()
            if (r.isSuccess) settings.autoSetup = true
            val outcome = r.getOrNull()
            _state.update {
                it.copy(
                    anlandBusy = false,
                    anlandStep = null,
                    anlandProgress = null,
                    anlandReboot = outcome?.rebootRequired ?: false,
                    anlandWarning = r.fold(
                        onSuccess = { o ->
                            if (o.containerConfigured) null
                            else o.warnings.joinToString("；").ifBlank { "容器会话未配置" }
                        },
                        onFailure = { e -> "Anland 安装失败：${e.message}" },
                    ),
                    setup = s,
                    autoSetup = settings.autoSetup,
                    message = r.fold(
                        onSuccess = { o -> o.summary() },
                        onFailure = { e -> "Anland 安装失败：${e.message}" },
                    ),
                )
            }
        }
    }

    /** Retries only the container session step after a partial install. */
    fun retryContainerSession() {
        if (_state.value.anlandBusy || _state.value.setupBusy) return
        val container = _state.value.activeContainer
        viewModelScope.launch {
            _state.update {
                it.copy(
                    anlandBusy = true,
                    anlandStep = "配置容器会话…",
                    anlandProgress = null,
                    message = null,
                )
            }
            val r = deviceSetup.configureContainerSession(
                container = container,
                user = settings.launchUser,
                onStep = { step -> _state.update { it.copy(anlandStep = step) } },
            )
            val s = deviceSetup.status()
            _state.update {
                it.copy(
                    anlandBusy = false,
                    anlandStep = null,
                    anlandProgress = null,
                    setup = s,
                    anlandWarning = r.exceptionOrNull()?.message,
                    message = r.fold(
                        onSuccess = { "容器会话已配置，可以直接启动 Linux 应用" },
                        onFailure = { e -> "容器会话配置失败：${e.message}" },
                    ),
                )
            }
        }
    }

    fun rebootDevice() {
        viewModelScope.launch {
            _state.update { it.copy(message = "正在重启…") }
            val r = deviceSetup.reboot()
            if (r.isFailure) {
                _state.update { it.copy(message = r.exceptionOrNull()?.message) }
            }
        }
    }

    fun setAutoSetup(enabled: Boolean) {
        settings.autoSetup = enabled
        _state.update { it.copy(autoSetup = enabled) }
        if (!enabled) return
        viewModelScope.launch {
            val r = deviceSetup.repairIfNeeded()
            if (r.getOrDefault(false)) {
                delay(800)
                refreshSetup()
            }
            _state.update {
                it.copy(
                    message = if (r.isSuccess) {
                        "启动时自动检查已开启"
                    } else {
                        r.exceptionOrNull()?.message
                    },
                )
            }
        }
    }
}
