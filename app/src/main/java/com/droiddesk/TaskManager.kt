package com.droiddesk

import android.content.ComponentName
import android.content.Context
import android.graphics.Rect
import android.view.WindowManager
import com.droiddesk.model.WindowTask
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

/**
 * Window/task control through root `am` commands.
 *
 * This is deliberately the least-privileged implementation that works on a
 * stock Android 17 build: launch with --windowingMode 5, discover tasks with
 * `am stack list`, then focus/resize with `am task`. LSPosed can later replace
 * the discovery/resize path with direct ActivityTaskManager calls.
 */
class TaskManager(
    private val context: Context,
    private val settings: SettingsStore,
) {

    companion object {
        private const val FREEFORM = 5
        private const val TASKBAR_DP = 72
        private const val MARGIN_DP = 24
    }

    suspend fun isRootAvailable(): Boolean =
        RootShell.exec("id -u", 5_000).let { it.ok && it.stdout.trim() == "0" }

    suspend fun screenBounds(): Rect = withContext(Dispatchers.IO) {
        val r = RootShell.exec("wm size", 5_000)
        if (r.ok) {
            // Prefer an override size when present.
            val m = Regex("""(?:Override|Physical) size:\s*(\d+)x(\d+)""")
                .findAll(r.stdout)
                .lastOrNull()
            if (m != null) {
                val w = m.groupValues[1].toInt()
                val h = m.groupValues[2].toInt()
                if (w > 0 && h > 0) return@withContext Rect(0, 0, w, h)
            }
        }
        val wm = context.getSystemService(WindowManager::class.java)
        val b = wm.maximumWindowMetrics.bounds
        Rect(0, 0, b.width(), b.height())
    }

    suspend fun listTasks(): List<WindowTask> = withContext(Dispatchers.IO) {
        val r = RootShell.exec("am stack list", 15_000)
        if (!r.ok) return@withContext emptyList()
        parseTasks(r.stdout)
    }

    private fun parseTasks(output: String): List<WindowTask> {
        val pm = context.packageManager
        val out = ArrayList<WindowTask>()
        for (parsed in TaskListParser.parse(output)) {
            val id = parsed.taskId
            val bounds = Rect(parsed.left, parsed.top, parsed.right, parsed.bottom)
            if (bounds.width() <= 0 || bounds.height() <= 0) continue
            val topActivity = parsed.topActivity ?: parsed.taskName
            val component = topActivity.substringBefore(' ')
            val pkg = component.substringBefore('/')
            if (pkg.isBlank()) continue
            if (pkg == context.packageName) continue
            if (pkg in EXCLUDED_PACKAGES) continue
            if (pkg == "com.anlandnext" && component.contains(".MainActivity")) continue

            val isLinux = pkg == "com.anlandnext" && component.contains("AwlWindowActivity")
            val label = if (isLinux) {
                "Linux · #$id"
            } else {
                runCatching {
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                }.getOrDefault(pkg)
            }
            out += WindowTask(id, pkg, activityNameOf(component), bounds, label, isLinux)
        }
        return out.sortedBy { it.taskId }
    }

    private fun activityNameOf(component: String): String {
        val slash = component.indexOf('/')
        if (slash < 0) return component
        val pkg = component.substring(0, slash)
        var cls = component.substring(slash + 1)
        if (cls.startsWith(".")) cls = pkg + cls
        return cls
    }

    /**
     * Launch an Android activity into a freeform task and place it.
     * Returns the task id when it can be discovered.
     */
    suspend fun launchAndroid(component: ComponentName, bounds: Rect? = null): Result<Int?> =
        withContext(Dispatchers.IO) {
            val flat = component.flattenToShortString()
            val r = RootShell.exec(
                "am start -W --windowingMode $FREEFORM -n ${RootShell.quote(flat)}",
                30_000,
            )
            if (!r.ok) {
                return@withContext Result.failure(
                    IllegalStateException(r.firstError())
                )
            }
            var task: WindowTask? = null
            val deadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < deadline) {
                val tasks = listTasks()
                task = tasks.firstOrNull {
                    it.packageName == component.packageName && it.activityName == component.className
                } ?: tasks.firstOrNull { it.packageName == component.packageName }
                if (task != null) break
                delay(300)
            }
            if (task == null) return@withContext Result.success(null)

            val target = bounds ?: settings.boundsFor(component.packageName)
            if (target != null) {
                resize(task.taskId, target)
                settings.setBounds(component.packageName, target)
            }
            focus(task.taskId)
            Result.success(task.taskId)
        }

    /**
     * Resize newly appeared Anland tasks after a Linux app launch.
     *
     * Window creation is asynchronous (Wayland client -> daemon -> am start),
     * so poll for a few seconds instead of assuming the task exists 300ms
     * after `droidspaces run` returns.
     */
    suspend fun arrangeLinuxTasks(knownIds: Set<Int>, cascade: Int = 0): List<WindowTask> =
        withContext(Dispatchers.IO) {
            val display = screenBounds()
            val deadline = System.currentTimeMillis() + 8_000
            var arranged = emptyList<WindowTask>()
            while (System.currentTimeMillis() < deadline) {
                val tasks = listTasks()
                val fresh = tasks.filter { it.isLinux && it.taskId !in knownIds }
                if (fresh.isNotEmpty()) {
                    fresh.forEachIndexed { i, task ->
                        val b = settings.boundsFor("linux:${task.taskId}")
                            ?: defaultBounds(display, cascade + i)
                        resize(task.taskId, b)
                    }
                    arranged = fresh
                    break
                }
                delay(400)
            }
            arranged
        }

    suspend fun resize(taskId: Int, bounds: Rect): Boolean = withContext(Dispatchers.IO) {
        val r = RootShell.exec(
            "am task resize $taskId ${bounds.left} ${bounds.top} ${bounds.right} ${bounds.bottom}",
            10_000,
        )
        r.ok
    }

    suspend fun focus(taskId: Int): Boolean = withContext(Dispatchers.IO) {
        RootShell.exec("am task focus $taskId", 10_000).ok
    }

    /**
     * Android has no `am task remove` for leaf tasks. For normal Android apps
     * force-stop is acceptable; for Anland it would kill every Linux window,
     * so we refuse until the LSPosed/daemon path is wired.
     */
    suspend fun close(task: WindowTask): Result<Unit> = withContext(Dispatchers.IO) {
        if (task.isLinux) {
            return@withContext Result.failure(
                IllegalStateException("单窗口关闭需要 LSPosed/Anland binder，当前版本暂不支持")
            )
        }
        val r = RootShell.exec("am force-stop ${RootShell.quote(task.packageName)}", 15_000)
        if (r.ok) Result.success(Unit)
        else Result.failure(IllegalStateException(r.firstError()))
    }

    fun defaultBounds(display: Rect, cascade: Int = 0): Rect {
        val density = context.resources.displayMetrics.density
        val margin = (MARGIN_DP * density).toInt()
        val taskbar = (TASKBAR_DP * density).toInt()
        val w = min(display.width() - margin * 2, max((display.width() * 0.62f).toInt(), 720))
        val h = min(
            display.height() - margin * 2 - taskbar,
            max((display.height() * 0.68f).toInt(), 520),
        )
        val maxLeft = max(0, display.width() - w - margin)
        val maxTop = max(0, display.height() - h - taskbar - margin)
        val step = (48 * density).toInt()
        val left = margin + ((cascade * step) % max(1, maxLeft - margin + 1))
        val top = margin + ((cascade * step) % max(1, maxTop - margin + 1))
        return Rect(left, top, left + w, top + h)
    }

    private val EXCLUDED_PACKAGES = setOf(
        "com.android.systemui",
        "com.android.launcher3",
        "com.android.inputmethod.latin",
        "com.google.android.inputmethod.latin",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
    )
}
