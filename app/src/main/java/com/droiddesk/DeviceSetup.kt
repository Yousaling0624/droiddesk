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

    private val installer = AnlandInstaller(context.applicationContext)

    data class Status(
        val freeform: Boolean = false,
        val forceResizable: Boolean = false,
        val hostApk: Boolean = false,
        val hostApkVersion: String = "",
        val moduleDir: Boolean = false,
        val moduleVersion: String = "",
        val anland5Apk: Boolean = false,
        val anland5Module: Boolean = false,
        val autoAttach: Boolean = false,
        val daemonRunning: Boolean = false,
        val daemonLog: String = "",
        val socket: Boolean = false,
        val droidspacesPath: String = "",
        val hookActive: Boolean = false,
        val detail: String? = null,
    ) {
        val droidspaces: Boolean get() = droidspacesPath.isNotBlank()

        /** Anland 5.x is a full-desktop stream and cannot back per-window hosting. */
        val anland5Detected: Boolean get() = anland5Apk || anland5Module

        /** The persistent settings the app can fix on its own. */
        val settingsReady: Boolean get() = freeform && forceResizable

        /** Anland is installed and configured to attach new windows. */
        val anlandConfigured: Boolean get() = hostApk && moduleDir && autoAttach

        val configured: Boolean get() = settingsReady && anlandConfigured
    }

    suspend fun status(): Status = withContext(Dispatchers.IO) {
        val hostApk = installed("com.anlandnext")
        val hostApkVersion = versionName("com.anlandnext")
        val host5Apk = installed("com.anland.consumer")

        val r = RootShell.exec(STATUS_SCRIPT, 15_000)
        parseStatus(r.stdout, hostApk, host5Apk, hostApkVersion).copy(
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
     * One-tap Anland environment install: download + verify the host APK,
     * root module and anlandx package, install all of them, then write the
     * DroidDesk settings. The module needs a reboot to load its SELinux
     * policy and boot service, which the caller surfaces as [rebootRequired].
     */
    suspend fun installAnland(
        container: String,
        user: String,
        onStep: (String) -> Unit,
        onProgress: (Float) -> Unit,
    ): Result<AnlandInstaller.Outcome> = withContext(Dispatchers.IO) {
        installer.install(container, user, onStep, onProgress).mapCatching { outcome ->
            val warnings = outcome.warnings.toMutableList()
            onStep("写入 DroidDesk 系统集成配置…")
            val applied = apply()
            if (applied.isFailure) {
                warnings += "auto_attach 配置失败：${applied.exceptionOrNull()?.message}"
            }
            outcome.copy(warnings = warnings)
        }
    }

    /** Re-runs only the in-container session setup after a failed install step. */
    suspend fun configureContainerSession(
        container: String,
        user: String,
        onStep: (String) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        installer.configureContainerSession(container, user, onStep)
    }

    /** Reboots the device after the Anland module has been flashed. */
    suspend fun reboot(): Result<Unit> = withContext(Dispatchers.IO) {
        val r = RootShell.exec("reboot || svc power reboot", 10_000)
        // The device normally disappears before `su` can report; a timeout is
        // expected, while a su/permission failure is not.
        if (r.ok || r.error?.startsWith("timeout") == true) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalStateException(r.firstError()))
        }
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

    private fun installed(pkg: String): Boolean = runCatching {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    }.getOrDefault(false)

    /** versionName is nullable in the framework API; show "" when absent. */
    private fun versionName(pkg: String): String = runCatching {
        context.packageManager.getPackageInfo(pkg, 0).versionName.orEmpty()
    }.getOrDefault("")

    companion object {
        private const val CONFIG = "/data/adb/modules/anland-awl/config.json"

        /**
         * Parses the key=value lines from [STATUS_SCRIPT]. Kept pure so the
         * stale-marker and partial-output cases can be unit tested.
         */
        internal fun parseStatus(
            stdout: String,
            hostApk: Boolean,
            host5Apk: Boolean = false,
            hostApkVersion: String = "",
        ): Status {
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
                hostApkVersion = hostApkVersion,
                moduleDir = values["anland_module"] == "1",
                moduleVersion = values["module_version"].orEmpty(),
                anland5Apk = host5Apk,
                anland5Module = values["anland5_module"] == "1",
                autoAttach = values["auto_attach"] == "1",
                daemonRunning = values["daemon"] == "1",
                daemonLog = values["daemon_log"].orEmpty().take(180),
                socket = values["socket"] == "1",
                droidspacesPath = values["droidspaces_path"].orEmpty(),
                hookActive = hookBoot.isNotBlank() && bootId.isNotBlank() && hookBoot == bootId,
            )
        }

        private val STATUS_SCRIPT = """
            echo freeform=${'$'}(settings get global enable_freeform_support 2>/dev/null)
            echo resizable=${'$'}(settings get global force_resizable_activities 2>/dev/null)
            if [ -d /data/adb/modules/anland-awl ]; then echo anland_module=1; else echo anland_module=0; fi
            echo module_version=${'$'}(sed -n 's/^version=//p' /data/adb/modules/anland-awl/module.prop 2>/dev/null | head -n 1)
            if [ -d /data/adb/modules/anland-daemon ]; then echo anland5_module=1; else echo anland5_module=0; fi
            if [ -f "$CONFIG" ] && grep -Eq '"auto_attach"[[:space:]]*:[[:space:]]*1' "$CONFIG"; then
              echo auto_attach=1
            else
              echo auto_attach=0
            fi
            if pidof waylandbridge >/dev/null 2>&1; then echo daemon=1; else echo daemon=0; fi
            echo daemon_log=${'$'}(tail -n 1 /data/local/tmp/awl_daemon.log 2>/dev/null)
            if [ -S /data/local/tmp/awl/wayland-0 ]; then echo socket=1; else echo socket=0; fi
            dsp=${'$'}(command -v droidspaces 2>/dev/null)
            if [ -z "${'$'}dsp" ] && [ -x /data/local/Droidspaces/bin/droidspaces ]; then
              dsp=/data/local/Droidspaces/bin/droidspaces
            fi
            echo droidspaces_path=${'$'}dsp
            echo hook_boot=${'$'}(head -n 1 /data/system/droiddesk_hooks 2>/dev/null)
            echo boot_id=${'$'}(cat /proc/sys/kernel/random/boot_id 2>/dev/null)
        """.trimIndent()

        private val APPLY_SCRIPT = """
            settings put global enable_freeform_support 1
            settings put global force_resizable_activities 1
            MOD=/data/adb/modules/anland-awl
            CFG=${'$'}MOD/config.json
            if [ -d "${'$'}MOD" ]; then
              if [ ! -f "${'$'}CFG" ]; then
                # Anland only writes config.json after a binder config change.
                # A fresh module install has no file, so create the defaults
                # with auto_attach already enabled.
                printf '%s\n' '{"zoom":100,"init_w":800,"init_h":600,"scale_mode":0,"xwayland_scale":1,"auto_attach":1,"sc_enabled":1,"runtime_dir":"/data/local/tmp/awl","socket_listen":1}' > "${'$'}CFG"
                chmod 600 "${'$'}CFG" 2>/dev/null || true
              fi
              if grep -q '"auto_attach"' "${'$'}CFG"; then
                sed -i 's/"auto_attach"[[:space:]]*:[[:space:]]*0/"auto_attach": 1/' "${'$'}CFG"
              else
                sed -i 's/}/, "auto_attach": 1 }/' "${'$'}CFG"
              fi
              if [ -f "${'$'}MOD/service.sh" ]; then
                # [w] keeps pkill from matching this script's own cmdline.
                pkill -f '[w]aylandbridge' >/dev/null 2>&1 || true
                sleep 1
                nohup sh "${'$'}MOD/service.sh" >/dev/null 2>&1 &
              fi
            fi
            echo applied
        """.trimIndent()
    }
}
