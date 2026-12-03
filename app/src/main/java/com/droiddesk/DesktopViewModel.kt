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
    val anland: AnlandIntegration.Status? = null,
    val message: String? = null,
)

class DesktopViewModel(app: Application) : AndroidViewModel(app) {

    private val settings = SettingsStore(app)
    private val androidRepo = AndroidAppRepository(app)
    private val linuxRepo = LinuxRepository(settings)
    private val taskManager = TaskManager(app, settings)
    private val anland = AnlandIntegration(app)

    private val _state = MutableStateFlow(DesktopUiState(activeContainer = settings.activeContainer))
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
            refreshAnland()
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

    fun refreshAnland() {
        viewModelScope.launch {
            _state.update { it.copy(anland = anland.status()) }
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

    fun applyAnlandAutoAttach() {
        viewModelScope.launch {
            val r = anland.ensureAutoAttach()
            _state.update {
                it.copy(
                    message = if (r.isSuccess) {
                        "auto_attach 已启用；重启 Anland daemon 后生效"
                    } else {
                        r.exceptionOrNull()?.message
                    },
                )
            }
            refreshAnland()
        }
    }
}
