package com.droiddesk

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Small `su -c` command layer.
 *
 * DroidDesk intentionally keeps all privileged work in a handful of explicit
 * shell commands (am / droidspaces / config files) instead of linking a root
 * service. It is slower per call but easy to audit and debug on a rooted
 * device. A persistent root helper can replace this later.
 */
object RootShell {

    data class Result(
        val exit: Int,
        val stdout: String,
        val stderr: String,
        val error: String? = null,
    ) {
        val ok: Boolean get() = error == null && exit == 0
        fun firstError(): String = error ?: stderr.trim().lineSequence().firstOrNull()
            ?: "exit $exit"
    }

    suspend fun exec(command: String, timeoutMs: Long = 30_000): Result =
        withContext(Dispatchers.IO) {
            var process: Process? = null
            try {
                process = ProcessBuilder("su", "-c", command).start()
                val stdout = StringBuilder()
                val stderr = StringBuilder()
                val outThread = reader(process.inputStream, stdout)
                val errThread = reader(process.errorStream, stderr)

                val finished = process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                outThread.join(2_000)
                errThread.join(2_000)
                if (!finished) {
                    process.destroyForcibly()
                    return@withContext Result(
                        exit = -1,
                        stdout = stdout.toString(),
                        stderr = stderr.toString(),
                        error = "timeout after ${timeoutMs}ms",
                    )
                }
                Result(process.exitValue(), stdout.toString(), stderr.toString())
            } catch (t: Throwable) {
                process?.destroyForcibly()
                Result(-1, "", "", "su failed: ${t.message}")
            }
        }

    /** POSIX single-quote escaping, for the few fixed-position values we embed. */
    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    private fun reader(input: InputStream, sink: StringBuilder): Thread =
        Thread({
            try {
                input.bufferedReader(StandardCharsets.UTF_8).use { r ->
                    val buf = CharArray(8192)
                    while (true) {
                        val n = r.read(buf)
                        if (n <= 0) break
                        sink.append(buf, 0, n)
                    }
                }
            } catch (_: Throwable) {
                // The child died or the stream closed; keep what we have.
            }
        }, "droiddesk-root-reader").apply {
            isDaemon = true
            start()
        }
}
