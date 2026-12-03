package com.droiddesk

import com.droiddesk.linux.AppEntry
import com.droiddesk.linux.ContainerState
import com.droiddesk.linux.DesktopEntry
import com.droiddesk.linux.DsCli
import com.droiddesk.linux.EnvVars
import com.droiddesk.linux.ShellUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Droidspaces + Anland integration. All blocking CLI work stays on IO.
 *
 * The actual launch environment (XDG_RUNTIME_DIR, WAYLAND_DISPLAY, KGSL/Mesa
 * overrides, anland-session env, systemd-run as the desktop user) is inherited
 * from anland-shell's DsCli, which is the upstream-supported path.
 */
class LinuxRepository(private val settings: SettingsStore) {

    suspend fun containers(): List<ContainerState> = withContext(Dispatchers.IO) {
        DsCli.listContainers()
    }

    suspend fun availableReason(): String? = withContext(Dispatchers.IO) {
        DsCli.unavailableReason()
    }

    suspend fun apps(container: String): Result<List<AppEntry>> = withContext(Dispatchers.IO) {
        if (container.isBlank()) return@withContext Result.success(emptyList())
        if (DsCli.pid(container) <= 0) {
            return@withContext Result.failure(IllegalStateException("容器 $container 未运行"))
        }
        val r = DsCli.listDesktopDump(container)
        if (!r.ok) {
            return@withContext Result.failure(
                IllegalStateException(r.error ?: r.stderr.trim().ifEmpty { "exit ${r.exit}" })
            )
        }
        Result.success(DesktopEntry.parse(container, r.stdout))
    }

    suspend fun ensureRunning(container: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (container.isBlank()) {
            return@withContext Result.failure(IllegalStateException("未选择容器"))
        }
        if (DsCli.pid(container) > 0) return@withContext Result.success(Unit)
        val start = DsCli.start(container)
        if (!start.ok) {
            return@withContext Result.failure(
                IllegalStateException(start.error ?: start.stderr.trim().ifEmpty { "start exit ${start.exit}" })
            )
        }
        val running = DsCli.awaitRunning(container, 90_000)
        if (!running) {
            return@withContext Result.failure(IllegalStateException("容器启动超时"))
        }
        Result.success(Unit)
    }

    suspend fun launch(container: String, app: AppEntry): Result<Unit> = withContext(Dispatchers.IO) {
        val user = settings.launchUser
        ensureRunning(container).getOrElse { return@withContext Result.failure(it) }

        if (!DsCli.anlandxInstalled(container, user)) {
            return@withContext Result.failure(
                IllegalStateException("容器内未找到 anland-session（请先运行 setupanlandx.sh）")
            )
        }

        val argv = ShellUtils.parseExec(app.exec)
        if (argv.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Exec 为空: ${app.exec}"))
        }
        val customEnv = EnvVars.parse(settings.launchEnv)
        val r = DsCli.launchApp(container, argv, user, customEnv)
        if (!r.ok) {
            return@withContext Result.failure(
                IllegalStateException(r.error ?: r.stderr.trim().ifEmpty { "launch exit ${r.exit}" })
            )
        }
        // Give Anland a moment to create the host Activity/task.
        delay(700)
        Result.success(Unit)
    }
}
