package com.droiddesk

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * In-app replacement for scripts/setup-device.sh.
 *
 * Everything here is an idempotent root command: enable freeform, make
 * activities resizable, turn on Anland's auto_attach and restart its daemon.
 * The shell script remains as a headless/recovery path, but normal users only
 * need the button in Settings.
 */
class DeviceSetup(private val context: Context) {

    data class Status(
        val freeform: Boolean = false,
        val forceResizable: Boolean = false,
        val hostApk: Boolean = false,
        val moduleDir: Boolean = false,
        val autoAttach: Boolean = false,
        val daemonRunning: Boolean = false,
        val socket: Boolean = false,
        val droidspaces: Boolean = false,
        val hookActive: Boolean = false,
        val detail: String? = null,
    ) {
        /** The persistent settings the app can fix on its own. */
        val settingsReady: Boolean get() = freeform && forceResizable

        /** Anland is installed and configured to attach new windows. */
        val anlandConfigured: Boolean get() = hostApk && moduleDir && autoAttach

        val configured: Boolean get() = settingsReady && anlandConfigured
    }

    suspend fun status(): Status = withContext(Dispatchers.IO) {
        val hostApk = runCatching {
            context.packageManager.getPackageInfo("com.anlandnext", 0)
            true
        }.getOrDefault(false)

        val r = RootShell.exec(STATUS_SCRIPT, 15_000)
        parseStatus(r.stdout, hostApk).copy(
            detail = r.error ?: r.stderr.trim().takeIf { it.isNotBlank() },
        )
    }

    /**
     * Applies every persistent setting and restarts Anland's daemon so
     * auto_attach takes effect immediately. Existing Linux windows will close.
     */
    suspend fun apply(): Result<Unit> = withContext(Dispatchers.IO) {
        val r = RootShell.exec(APPLY_SCRIPT, 30_000)
        if (r.ok) Result.success(Unit)
        else Result.failure(IllegalStateException(r.firstError()))
    }

    /**
     * Used by the "startup auto-repair" switch. Only writes when something is
     * missing, and restarts Anland if its daemon is not running. When no
     * Anland module is installed there is nothing useful to restart.
     */
    suspend fun repairIfNeeded(): Result<Boolean> {
        val s = status()
        val missing = !s.settingsReady ||
            (s.moduleDir && (!s.autoAttach || !s.daemonRunning))
        if (!missing) return Result.success(false)
        return apply().map { true }
    }

    companion object {
        private const val CONFIG = "/data/adb/modules/anland-awl/config.json"

        /**
         * Parses the key=value lines from [STATUS_SCRIPT]. Kept pure so the
         * stale-marker and partial-output cases can be unit tested.
         */
        internal fun parseStatus(stdout: String, hostApk: Boolean): Status {
            val values = stdout.lineSequence()
                .mapNotNull { line ->
                    val i = line.indexOf('=')
                    if (i <= 0) null else line.substring(0, i) to line.substring(i + 1).trim()
                }
                .toMap()

            val hookBoot = values["hook_boot"].orEmpty()
            val bootId = values["boot_id"].orEmpty()
            return Status(
                freeform = values["freeform"] == "1",
                forceResizable = values["resizable"] == "1",
                hostApk = hostApk,
                moduleDir = values["anland_module"] == "1",
                autoAttach = values["auto_attach"] == "1",
                daemonRunning = values["daemon"] == "1",
                socket = values["socket"] == "1",
                droidspaces = values["droidspaces"] == "1",
                hookActive = hookBoot.isNotBlank() && bootId.isNotBlank() && hookBoot == bootId,
            )
        }

        private val STATUS_SCRIPT = """
            echo freeform=${'$'}(settings get global enable_freeform_support 2>/dev/null)
            echo resizable=${'$'}(settings get global force_resizable_activities 2>/dev/null)
            if [ -d /data/adb/modules/anland-awl ]; then echo anland_module=1; else echo anland_module=0; fi
            if [ -f "$CONFIG" ] && grep -Eq '"auto_attach"[[:space:]]*:[[:space:]]*1' "$CONFIG"; then
              echo auto_attach=1
            else
              echo auto_attach=0
            fi
            if pidof waylandbridge >/dev/null 2>&1; then echo daemon=1; else echo daemon=0; fi
            if [ -S /data/local/tmp/awl/wayland-0 ]; then echo socket=1; else echo socket=0; fi
            if command -v droidspaces >/dev/null 2>&1; then echo droidspaces=1; else echo droidspaces=0; fi
            echo hook_boot=${'$'}(head -n 1 /data/system/droiddesk_hooks 2>/dev/null)
            echo boot_id=${'$'}(cat /proc/sys/kernel/random/boot_id 2>/dev/null)
        """.trimIndent()

        private val APPLY_SCRIPT = """
            settings put global enable_freeform_support 1
            settings put global force_resizable_activities 1
            if [ -d /data/adb/modules/anland-awl ]; then
              if [ -f "$CONFIG" ]; then
                if grep -q '"auto_attach"' "$CONFIG"; then
                  sed -i 's/"auto_attach"[[:space:]]*:[[:space:]]*0/"auto_attach": 1/' "$CONFIG"
                else
                  sed -i 's/}/, "auto_attach": 1 }/' "$CONFIG"
                fi
              fi
              if [ -f /data/adb/modules/anland-awl/service.sh ]; then
                # [w] keeps pkill from matching this script's own cmdline.
                pkill -f '[w]aylandbridge' >/dev/null 2>&1 || true
                sleep 1
                nohup sh /data/adb/modules/anland-awl/service.sh >/dev/null 2>&1 &
              fi
            fi
            echo applied
        """.trimIndent()
    }
}
