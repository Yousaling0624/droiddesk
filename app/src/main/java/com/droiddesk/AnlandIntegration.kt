package com.droiddesk

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Diagnostics + the one config change DroidDesk needs: Anland's daemon must
 * auto-attach new Wayland windows. The daemon config is root-owned, so the
 * setup script does the actual write; this class only reports state and can
 * apply the change on demand from settings.
 */
class AnlandIntegration(private val context: Context) {

    data class Status(
        val hostApk: Boolean,
        val moduleDir: Boolean,
        val daemonRunning: Boolean,
        val socket: Boolean,
        val autoAttach: Boolean,
        val detail: String,
    )

    suspend fun status(): Status = withContext(Dispatchers.IO) {
        val apk = runCatching {
            context.packageManager.getPackageInfo("com.anlandnext", 0)
            true
        }.getOrDefault(false)

        val r = RootShell.exec(
            "test -d /data/adb/modules/anland-awl && echo module=1 || echo module=0;" +
                " pidof waylandbridge >/dev/null 2>&1 && echo daemon=1 || echo daemon=0;" +
                " test -S /data/local/tmp/awl/wayland-0 && echo socket=1 || echo socket=0;" +
                " grep -o '\"auto_attach\"[[:space:]]*:[[:space:]]*[01]' " +
                "/data/adb/modules/anland-awl/config.json 2>/dev/null || true",
            10_000,
        )
        val out = r.stdout
        val module = out.lineSequence().any { it.trim() == "module=1" }
        val daemon = out.lineSequence().any { it.trim() == "daemon=1" }
        val socket = out.lineSequence().any { it.trim() == "socket=1" }
        val auto = Regex("""auto_attach"?\s*:\s*1""").containsMatchIn(out)
        Status(apk, module, daemon, socket, auto, r.firstError())
    }

    /** Root-side write; only touches the auto_attach value. Reboot/daemon restart required. */
    suspend fun ensureAutoAttach(): Result<Unit> = withContext(Dispatchers.IO) {
        val cmd = """
            cfg=/data/adb/modules/anland-awl/config.json
            [ -f "${'$'}cfg" ] || { echo "missing ${'$'}cfg" >&2; exit 2; }
            if grep -q '"auto_attach"' "${'$'}cfg"; then
              sed -i 's/"auto_attach"[[:space:]]*:[[:space:]]*0/"auto_attach": 1/' "${'$'}cfg"
            else
              sed -i 's/}/, "auto_attach": 1 }/' "${'$'}cfg"
            fi
            grep -o '"auto_attach"[[:space:]]*:[[:space:]]*[01]' "${'$'}cfg"
        """.trimIndent()
        val r = RootShell.exec(cmd, 10_000)
        if (r.ok) Result.success(Unit)
        else Result.failure(IllegalStateException(r.firstError()))
    }
}
