package com.droiddesk

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.droiddesk.linux.ContainerState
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
            _state.update { it.copy(setup = deviceSetup.status()) }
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
        if (_state.value.setupBusy) return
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
                            !s.settingsReady -> "freeform 设置写入失败，请检查 root 权限"
                            !s.anlandConfigured ->
                                "桌面窗口设置已开启；Anland 未就绪（检查 host APK 与模块）"
                            !s.daemonRunning -> "配置已写入，Anland daemon 未运行，可重启设备后再试"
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
