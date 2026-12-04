package com.droiddesk

import android.content.Context
import android.os.Build
import android.util.Base64
import com.droiddesk.linux.DsCli
import com.droiddesk.linux.ShellUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Downloads the Anland components shipped with DroidDesk and installs them
 * without asking the user to flash/install anything by hand:
 *
 *  1. `anland-wayland.apk` → `pm install` (host APK)
 *  2. `anland-awl.zip`     → ksud / Magisk module install (root daemon)
 *  3. `anlandx.tar.gz`     → copied into the Droidspaces runtime bind mount and
 *                            configured inside the container as the desktop user
 *
 * Everything is fetched either from the APK itself (release builds embed the
 * components under `assets/anland/`) or, for local/debug builds, over HTTPS
 * from the rolling `droiddesk-latest` release. Both paths are verified against
 * `SHA256SUMS.txt` before any root command runs, so the install works without
 * network access. No runtime dependency is added; downloads use
 * HttpURLConnection.
 *
 * The container step is best-effort. Missing KernelSU/Magisk, an unselected
 * container, a non-Debian container or a failed dependency build is reported
 * as a warning, while the host APK and root module stay installed.
 */
class AnlandInstaller(private val context: Context) {

    data class Outcome(
        val moduleInstalled: Boolean,
        val containerConfigured: Boolean,
        val rebootRequired: Boolean,
        val warnings: List<String> = emptyList(),
    ) {
        fun summary(): String = buildString {
            append("Anland 环境已安装")
            append(if (containerConfigured) "（模块 + APK + 容器会话）" else "（模块 + APK）")
            if (rebootRequired) append("，重启设备后生效")
            if (warnings.isNotEmpty()) append("。").append(warnings.joinToString("；"))
        }
    }

    suspend fun install(
        container: String,
        user: String,
        onStep: (String) -> Unit,
        onProgress: (Float) -> Unit,
    ): Result<Outcome> = withContext(Dispatchers.IO) {
        try {
            Result.success(doInstall(container, user, onStep, onProgress))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    /**
     * Re-runs only the in-container anlandx setup (dependencies + session
     * service), leaving the host APK and root module untouched. Settings uses
     * this when the container step of [install] failed.
     */
    suspend fun configureContainerSession(
        container: String,
        user: String,
        onStep: (String) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            if (container.isBlank()) throw IOException("未选择 Droidspaces 容器")
            val work = File(context.cacheDir, "anland-install").apply { mkdirs() }
            val tar = File(work, "anlandx.tar.gz")
            val staged = "$STAGE/anlandx.tar.gz"
            if (copyBundled("anlandx.tar.gz", tar)) {
                onStep("准备容器会话包…")
                stageFiles(mapOf("anlandx.tar.gz" to tar))
            } else if (!RootShell.exec("test -s ${RootShell.quote(staged)}", 15_000).ok) {
                onStep("下载容器会话包…")
                download("anlandx.tar.gz", tar, null)
                stageFiles(mapOf("anlandx.tar.gz" to tar))
            }
            copyAnlandxToRuntime(staged)
            onStep("配置容器会话（会重启容器；首次要装依赖并编译，可能较久）…")
            configureContainer(container, user).getOrThrow()
            Result.success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private suspend fun doInstall(
        container: String,
        user: String,
        onStep: (String) -> Unit,
        onProgress: (Float) -> Unit,
    ): Outcome {
        if (Build.SUPPORTED_ABIS.none { it == "arm64-v8a" }) {
            throw IOException("Anland 组件仅提供 arm64-v8a 构建，当前设备 ABI 为 ${Build.SUPPORTED_ABIS.joinToString()}")
        }
        val work = File(context.cacheDir, "anland-install").apply { mkdirs() }
        work.listFiles()?.forEach { it.deleteRecursively() }

        onStep("读取 Anland 组件校验和…")
        val manifest = File(work, MANIFEST)
        if (!copyBundled(MANIFEST, manifest)) download(MANIFEST, manifest, null)
        val expected = parseChecksums(manifest.readText())
        if (expected.isEmpty()) throw IOException("Anland 校验和文件为空，已停止安装")
        val missing = missingComponents(expected, ASSETS)
        if (missing.isNotEmpty()) {
            throw IOException("Anland 校验和缺少 ${missing.joinToString()}，已停止安装")
        }

        val files = LinkedHashMap<String, File>()
        ASSETS.forEachIndexed { index, name ->
            val file = File(work, name)
            if (copyBundled(name, file)) {
                onStep("校验内置组件：$name")
                onProgress((index + 1f) / ASSETS.size)
            } else {
                onStep("下载 Anland 组件：$name")
                download(name, file) { fraction ->
                    onProgress(((index + fraction) / ASSETS.size).coerceIn(0f, 1f))
                }
            }
            val want = expected[name]
                ?: throw IOException("校验和缺少 $name，拒绝安装未经验证的组件")
            val got = sha256Hex(file)
            if (!got.equals(want, ignoreCase = true)) {
                throw IOException("$name 校验失败（期望 $want，实际 $got）")
            }
            files[name] = file
        }
        onProgress(1f)

        onStep("准备安装目录…")
        stageFiles(files)

        onStep("安装 Anland host APK…")
        installApk("$STAGE/${ASSETS[0]}")

        onStep("刷入 Anland root 模块…")
        installModule("$STAGE/${ASSETS[1]}")

        onStep("复制容器会话包…")
        copyAnlandxToRuntime("$STAGE/${ASSETS[2]}")

        var containerConfigured = false
        val warnings = mutableListOf<String>()
        if (container.isBlank()) {
            warnings += "未选择 Droidspaces 容器，已跳过容器会话配置"
        } else {
            onStep("配置容器会话（会重启容器；首次要装依赖并编译，可能较久）…")
            val r = configureContainer(container, user)
            if (r.isSuccess) {
                containerConfigured = true
            } else {
                warnings += "容器会话配置失败：${r.exceptionOrNull()?.message}"
            }
        }

        onStep("清理临时文件…")
        runCatching { RootShell.exec("rm -rf ${RootShell.quote(STAGE)}", 15_000) }
        runCatching { work.deleteRecursively() }

        return Outcome(
            moduleInstalled = true,
            containerConfigured = containerConfigured,
            rebootRequired = true,
            warnings = warnings,
        )
    }

    /**
     * Copies a component embedded by the release build under `assets/anland/`.
     * Returns false when this build does not embed it (local/debug builds), in
     * which case the caller falls back to downloading from the release URL.
     */
    private fun copyBundled(name: String, dest: File): Boolean {
        val input = try {
            context.assets.open("$BUNDLED_DIR/${bundledAssetName(name)}")
        } catch (e: FileNotFoundException) {
            return false
        }
        input.use { source ->
            dest.outputStream().use { output -> source.copyTo(output) }
        }
        return dest.length() > 0L
    }

    private fun download(name: String, dest: File, onProgress: ((Float) -> Unit)?): File {
        val base = context.getString(R.string.anland_release_base).trimEnd('/')
        val url = URL(assetUrl(base, name))
        val connection = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "DroidDesk")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) throw IOException("下载 $name 失败：HTTP $code")
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                dest.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var read = 0L
                    var reported = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        if (n == 0) continue
                        output.write(buffer, 0, n)
                        read += n
                        if (onProgress != null && total > 0 && read - reported >= 256 * 1024) {
                            reported = read
                            onProgress((read.toDouble() / total).toFloat().coerceIn(0f, 1f))
                        }
                    }
                }
            }
            if (dest.length() == 0L) throw IOException("下载 $name 得到空文件")
            return dest
        } catch (e: UnknownHostException) {
            throw IOException(
                "无法解析 ${url.host}：设备 DNS 不可用。这个安装包没有内置 Anland 组件" +
                    "（本地/开发构建），需要能访问 ${url.host}；请检查网络或代理后重试，" +
                    "或改用内置组件的 Release 版 DroidDesk。",
                e,
            )
        } finally {
            connection.disconnect()
        }
    }

    private suspend fun stageFiles(files: Map<String, File>) {
        val script = buildString {
            appendLine("set -e")
            appendLine("STAGE=${RootShell.quote(STAGE)}")
            appendLine("rm -rf \"\$STAGE\"")
            appendLine("mkdir -p \"\$STAGE\"")
            files.forEach { (name, file) ->
                appendLine("cp ${RootShell.quote(file.absolutePath)} \"\$STAGE/$name\"")
            }
            appendLine("chmod 644 \"\$STAGE\"/*")
        }
        val r = RootShell.exec(script, 60_000)
        if (!r.ok) throw IOException("复制组件到 $STAGE 失败：${r.firstError()}")
    }

    private suspend fun installApk(apk: String) {
        val script = """
            set -e
            APK=${RootShell.quote(apk)}
            OUT=${'$'}(pm install -r -d "${'$'}APK" 2>&1) || {
              case "${'$'}OUT" in
                *INSTALL_FAILED_UPDATE_INCOMPATIBLE*|*signatures\ do\ not\ match*|*Signature*)
                  pm uninstall com.anlandnext >/dev/null 2>&1 || true
                  OUT=${'$'}(pm install -r -d "${'$'}APK" 2>&1) || { echo "${'$'}OUT"; exit 1; }
                  echo "已卸载上游签名版本并重新安装"
                  ;;
                *) echo "${'$'}OUT"; exit 1 ;;
              esac
            }
            pm path com.anlandnext >/dev/null
            echo "${'$'}OUT"
        """.trimIndent()
        val r = RootShell.exec(script, 180_000)
        if (!r.ok) throw IOException("安装 host APK 失败：${r.firstError()}")
    }

    private suspend fun installModule(zip: String) {
        val script = """
            set -e
            ZIP=${RootShell.quote(zip)}
            if command -v ksud >/dev/null 2>&1; then
              ksud module install "${'$'}ZIP"
            elif [ -x /data/adb/ksud ]; then
              /data/adb/ksud module install "${'$'}ZIP"
            elif command -v magisk >/dev/null 2>&1; then
              magisk --install-module "${'$'}ZIP"
            elif command -v apd >/dev/null 2>&1; then
              apd module install "${'$'}ZIP"
            else
              echo "未找到 KernelSU/SukiSU (ksud)、Magisk 或 APatch (apd)，无法自动刷入模块"
              exit 1
            fi
            [ -f /data/adb/modules/anland-awl/module.prop ] || {
              echo "模块安装后仍未找到 /data/adb/modules/anland-awl/module.prop"
              exit 1
            }
            echo "module_version=${'$'}(sed -n 's/^version=//p' /data/adb/modules/anland-awl/module.prop | head -n 1)"
        """.trimIndent()
        val r = RootShell.exec(script, 180_000)
        if (!r.ok) throw IOException("刷入 root 模块失败：${r.firstError()}")
    }

    private suspend fun copyAnlandxToRuntime(tar: String) {
        val script = """
            set -e
            mkdir -p /data/local/tmp/awl
            cp ${RootShell.quote(tar)} /data/local/tmp/awl/anlandx.tar.gz
            chmod 644 /data/local/tmp/awl/anlandx.tar.gz
        """.trimIndent()
        val r = RootShell.exec(script, 60_000)
        if (!r.ok) throw IOException("复制 anlandx 到运行时目录失败：${r.firstError()}")
    }

    private suspend fun configureContainer(container: String, user: String): Result<Unit> {
        try {
            // Anland expects the host runtime dir (the daemon's socket dir)
            // bind-mounted at /run/anland; add it to the Droidspaces config
            // when the container was created without it.
            ensureRuntimeMount(container).exceptionOrNull()?.let { return Result.failure(it) }
            if (DsCli.pid(container) <= 0) {
                val start = DsCli.start(container)
                if (!start.ok) {
                    return Result.failure(
                        IllegalStateException("启动容器失败：${start.error ?: start.stderr.trim()}")
                    )
                }
                if (!DsCli.awaitRunning(container, 120_000)) {
                    return Result.failure(IllegalStateException("容器 $container 启动超时"))
                }
            }
            val safeUser = user.trim().takeIf {
                it != "auto" && it.matches(Regex("[A-Za-z_][A-Za-z0-9._-]*"))
            }.orEmpty()
            val r = DsCli.runSh(container, containerScript(safeUser), 30 * 60_000)
            if (r.ok) return Result.success(Unit)
            // The script logs to /tmp/droiddesk-anlandx.log and prints its tail
            // on stdout, so the actionable error is there, not on stderr.
            val detail = r.error ?: logTail(r.stdout)
                ?: r.stderr.trim().lineSequence().lastOrNull { it.isNotBlank() }
                ?: "exit ${r.exit}"
            return Result.failure(IllegalStateException(detail))
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            return Result.failure(IllegalStateException("容器会话配置被中断"))
        }
    }

    /**
     * Makes sure the container config bind-mounts the host Anland runtime dir
     * at [AWL_DEST]. Droidspaces reads `container.config` at start, so a
     * running container is stopped, the file edited (kept as a `.bak`), and
     * the container started again. Returns whether the config changed.
     */
    private suspend fun ensureRuntimeMount(container: String): Result<Boolean> {
        val cfg = "${DsCli.CONTAINERS}/$container/container.config"
        val read = RootShell.exec("cat ${RootShell.quote(cfg)}", 15_000)
        if (!read.ok) {
            return Result.failure(
                IOException("读取容器配置失败（$cfg）：${read.firstError()}")
            )
        }
        val updated = ensureRuntimeBindMount(read.stdout) ?: return Result.success(false)

        val wasRunning = DsCli.pid(container) > 0
        if (wasRunning) {
            val stop = DsCli.stop(container)
            if (!stop.ok) {
                return Result.failure(
                    IllegalStateException(
                        "停止容器失败（需要重启容器才能挂载 /run/anland）：" +
                            (stop.error ?: stop.stderr.trim().ifEmpty { "exit ${stop.exit}" }),
                    )
                )
            }
            if (!awaitStopped(container, 90_000)) {
                return Result.failure(IllegalStateException("容器 $container 停止超时，未修改配置"))
            }
        }

        val b64 = Base64.encodeToString(updated.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        val write = RootShell.exec(
            """
            set -e
            CFG=${RootShell.quote(cfg)}
            [ -f "${'$'}CFG.droiddesk.bak" ] || cp "${'$'}CFG" "${'$'}CFG.droiddesk.bak"
            echo ${RootShell.quote(b64)} | base64 -d > "${'$'}CFG"
            """.trimIndent(),
            30_000,
        )
        if (!write.ok) {
            // No config change was applied; restart the container we stopped.
            if (wasRunning) runCatching { DsCli.start(container) }
            return Result.failure(IOException("写入容器配置失败：${write.firstError()}"))
        }

        val start = DsCli.start(container)
        if (!start.ok || !DsCli.awaitRunning(container, 120_000)) {
            // Roll back so a failed start does not leave the container broken.
            val restore = RootShell.exec(
                "cp ${RootShell.quote("$cfg.droiddesk.bak")} ${RootShell.quote(cfg)}",
                30_000,
            )
            runCatching { DsCli.stop(container) }
            if (restore.ok) runCatching { DsCli.start(container) }
            return Result.failure(
                IllegalStateException(
                    "添加 /run/anland 挂载后容器启动失败，已还原配置：" +
                        (start.error ?: start.stderr.trim().ifEmpty { "启动超时" }),
                )
            )
        }
        return Result.success(true)
    }

    private fun awaitStopped(container: String, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (DsCli.pid(container) <= 0) return true
            Thread.sleep(1_000)
        }
        return DsCli.pid(container) <= 0
    }

    private fun containerScript(user: String): String {
        val userLine = if (user.isBlank()) "" else "U=${ShellUtils.shQuote(user)}"
        return """
            set +e
            export PATH="/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin:${'$'}PATH"
            LOG=/tmp/droiddesk-anlandx.log
            : > "${'$'}LOG"
            (
              set -e
              TAR=/run/anland/anlandx.tar.gz
              [ -f "${'$'}TAR" ] || {
                echo "容器内找不到 ${'$'}TAR：/data/local/tmp/awl 未挂载到 /run/anland"
                exit 1
              }
              U=
              $userLine
              if [ -z "${'$'}U" ]; then
                U=${'$'}(awk -F: '${'$'}3 >= 1000 && ${'$'}3 < 60000 && ${'$'}1 != "nobody" {print ${'$'}1; exit}' /etc/passwd)
              fi
              [ -n "${'$'}U" ] || { echo "容器内没有可用的桌面用户"; exit 1; }
              H=${'$'}(getent passwd "${'$'}U" | cut -d: -f6)
              [ -n "${'$'}H" ] && [ -d "${'$'}H" ] || { echo "用户 ${'$'}U 的 home 不存在"; exit 1; }
              # anland-session is a systemd user service: without systemd as
              # PID 1 there is no user manager to enable/start it.
              if [ "${'$'}(ps -p 1 -o comm= 2>/dev/null)" != "systemd" ]; then
                echo "容器 PID 1 不是 systemd（当前：${'$'}(ps -p 1 -o comm= 2>/dev/null || echo unknown)）：anland-session 需要 systemd 用户服务。请用 droidspaces 的 start 启动容器，或先在容器内启用 systemd。"
                exit 1
              fi
              if command -v apt-get >/dev/null 2>&1; then
                export DEBIAN_FRONTEND=noninteractive
                echo "apt: 安装容器内构建依赖…"
                # setupanlandx.sh builds the vendored (patched) Xwayland, and
                # its build dependencies come from `apt-get build-dep
                # xwayland`. That needs deb-src index entries; Ubuntu/Debian
                # images normally ship deb only, so enable deb-src before
                # update. This only fetches the Sources index — no distro
                # source package is downloaded or installed.
                if ! grep -rqsE '^Types:.*deb-src|^deb-src ' \
                      /etc/apt/sources.list /etc/apt/sources.list.d/ 2>/dev/null; then
                  echo "apt: 启用 deb-src（仅用于 build-dep）…"
                  for f in /etc/apt/sources.list.d/*.sources; do
                    [ -f "${'$'}f" ] || continue
                    sed -i 's/^Types: deb${'$'}/Types: deb deb-src/' "${'$'}f"
                  done
                  if [ -f /etc/apt/sources.list ]; then
                    sed -i 's/^deb \(.*\)${'$'}/deb \1\ndeb-src \1/' /etc/apt/sources.list
                  fi
                fi
                apt-get update -qq || true
                # libpam-systemd is required: without pam_systemd the systemd
                # --user manager cannot start (anland-session is a user unit).
                # --no-upgrade: Droidspaces images can hold packages such as
                # xwayland. A plain `apt-get install xwayland` then tries to
                # upgrade the held package and apt aborts the whole
                # transaction ("Held packages were changed ... use
                # --allow-change-held-packages"), so none of the other
                # dependencies get installed. Setup only needs the packages
                # present, never a newer version, so keep installed ones as-is.
                APT_PKGS="${CONTAINER_APT_PACKAGES.joinToString(" ")}"
                if ! apt-get install -y --no-upgrade --no-install-recommends ${'$'}APT_PKGS; then
                  echo "apt 批量安装失败，改为逐个安装缺少的依赖…"
                  for p in ${'$'}APT_PKGS; do
                    dpkg -s "${'$'}p" >/dev/null 2>&1 \
                      || apt-get install -y --no-upgrade --no-install-recommends "${'$'}p" \
                      || echo "apt: ${'$'}p 安装失败，继续"
                  done
                fi
                apt-get build-dep -y bubblewrap >/dev/null 2>&1 \
                  || echo "warning: apt-get build-dep bubblewrap 失败，bwrap 可能编译失败"
                apt-get build-dep -y xwayland >/dev/null 2>&1 \
                  || echo "warning: apt-get build-dep xwayland 失败，补丁版 Xwayland 可能编译失败（系统 Xwayland 无法在 anland 合成器上正常启动）"
                # Surface the package that apt could not install instead of a
                # raw compiler error later (e.g. missing libc6-dev headers).
                for p in ${'$'}APT_PKGS; do
                  dpkg -s "${'$'}p" >/dev/null 2>&1 \
                    || echo "warning: apt 未能安装 ${'$'}p，setupanlandx.sh 可能编译失败；请检查容器软件源后重试"
                done
              else
                echo "非 Debian/Ubuntu 容器，跳过 apt 依赖"
              fi
              RUID=${'$'}(id -u "${'$'}U")
              mkdir -p "/run/user/${'$'}RUID"
              chown "${'$'}U:" "/run/user/${'$'}RUID" 2>/dev/null || true
              chmod 700 "/run/user/${'$'}RUID" 2>/dev/null || true
              loginctl enable-linger "${'$'}U" >/dev/null 2>&1 || true
              # linger starts user@<uid>.service asynchronously; wait for its bus.
              i=0
              while [ ! -S "/run/user/${'$'}RUID/bus" ] && [ "${'$'}i" -lt 20 ]; do
                i=${'$'}((i + 1)); sleep 1
              done
              [ -S "/run/user/${'$'}RUID/bus" ] || echo "warning: /run/user/${'$'}RUID/bus 未出现，systemd 用户实例可能未启动（loginctl 是否可用？）"
              # anland-session connects Xwayland to the daemon's socket. Check
              # the container view before starting: a freshly flashed root
              # module needs a reboot before the daemon creates it.
              [ -S /run/anland/wayland-0 ] \
                || echo "warning: 容器内看不到 /run/anland/wayland-0，Anland daemon 可能未运行；若刚刷入模块，请先重启设备再重试。"
              rm -rf "${'$'}H/anlandx"
              tar -xzf "${'$'}TAR" -C "${'$'}H"
              chown -R "${'$'}U:" "${'$'}H/anlandx" 2>/dev/null || true
              # anland-session publishes the app-facing alias
              # WAYLAND_DISPLAY=wayland-anland to the systemd user manager.
              # On a restart the unit reads that value back and looks for the
              # daemon socket at /run/anland/wayland-anland, which never
              # exists — the service then loops on "no wayland socket". Pin
              # the daemon socket name for the unit; the script itself still
              # exports the app-facing alias for Xwayland/apps.
              DROPIN="${'$'}H/.config/systemd/user/anland-session.service.d"
              mkdir -p "${'$'}DROPIN"
              printf '%s\n' \
                '[Service]' \
                'Environment=WAYLAND_DISPLAY=wayland-0' \
                > "${'$'}DROPIN/10-droiddesk-wayland.conf"
              chown -R "${'$'}U:" "${'$'}H/.config/systemd/user" 2>/dev/null || true
              SESSION_OK=1
              if ! su - "${'$'}U" -c "cd '${'$'}H/anlandx' && bash setupanlandx.sh"; then
                SESSION_OK=0
                echo "setupanlandx.sh 执行失败（见上方输出）"
              fi
              # The unit appends its output to anland-session.log, so
              # `systemctl status` only exposes the exit code. Always print
              # the log tail: it carries the real reason Xwayland/session
              # startup failed.
              if [ -f "/run/user/${'$'}RUID/anland-session.log" ]; then
                echo "--- anland-session.log（最后 40 行）---"
                tail -n 40 "/run/user/${'$'}RUID/anland-session.log"
                echo "--- anland-session.log 结束 ---"
              fi
              if [ "${'$'}SESSION_OK" -ne 1 ]; then
                exit 1
              fi
              [ -x "${'$'}H/.local/bin/anland-session" ] || {
                echo "setupanlandx.sh 完成但未生成 ${'$'}H/.local/bin/anland-session"
                exit 1
              }
              echo "anland-session 已安装：${'$'}H/.local/bin/anland-session"
              if [ -f "${'$'}H/.anlandx" ]; then
                echo "DISPLAY=${'$'}(cat '${'$'}H/.anlandx')"
              else
                echo "warning: ~/.anlandx 尚未生成，查看 /run/user/${'$'}RUID/anland-session.log"
              fi
            ) >> "${'$'}LOG" 2>&1
            RC=${'$'}?
            tail -n 80 "${'$'}LOG"
            exit ${'$'}RC
        """.trimIndent()
    }

    companion object {
        private const val STAGE = "/data/local/tmp/droiddesk-anland"
        private const val BUNDLED_DIR = "anland"
        private const val MANIFEST = "SHA256SUMS.txt"

        /** Host runtime dir of the Anland daemon and its container mount point. */
        internal const val AWL_SOURCE = "/data/local/tmp/awl"
        internal const val AWL_DEST = "/run/anland"
        private val ASSETS = listOf(
            "anland-wayland.apk",
            "anland-awl.zip",
            "anlandx.tar.gz",
        )

        /**
         * Debian/Ubuntu packages `setupanlandx.sh` needs to build miniwm,
         * bwrap and Xwayland. `gcc` only *Recommends* `libc6-dev`, so with
         * `--no-install-recommends` the C library headers were missing and
         * miniwm failed at `Xlib.h` with "sys/types.h: 没有那个文件或目录".
         * Keep `libc6-dev` explicit; the compiler itself will not pull it in.
         */
        internal val CONTAINER_APT_PACKAGES = listOf(
            "gcc",
            "libc6-dev",
            "libx11-dev",
            "libxcomposite-dev",
            "libcap-dev",
            "xwayland",
            "meson",
            "ninja-build",
            "pkg-config",
            "m4",
            "patch",
            "ca-certificates",
            "curl",
            "libpam-systemd",
            // Runtime GL stack the session and X11 apps need. Without a DRI
            // driver (libgl1-mesa-dri) Xwayland's glamor cannot initialise,
            // so the user unit exits immediately even though it installed.
            "libegl-mesa0",
            "libglx-mesa0",
            "libgbm1",
            "libgl1-mesa-dri",
            "mesa-vulkan-drivers",
            "libegl1",
            "libgl1",
            "libglx0",
            "mesa-utils",
        )

        /**
         * Adds `bind_mounts=<AWL_SOURCE>:<AWL_DEST>` to a Droidspaces
         * `container.config`, keeping every other line intact. Returns null
         * when something is already mounted at [AWL_DEST].
         */
        internal fun ensureRuntimeBindMount(config: String): String? {
            val lines = if (config.isEmpty()) mutableListOf() else config.lines().toMutableList()
            val isBind = { line: String -> line.substringBefore('=').trim() == "bind_mounts" }
            val entries = lines.filter(isBind)
                .flatMap { it.substringAfter('=', "").split(',') }
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (entries.any { mountDestination(it) == AWL_DEST }) return null

            val entry = "$AWL_SOURCE:$AWL_DEST"
            val index = lines.indexOfFirst(isBind)
            if (index >= 0) {
                val line = lines[index]
                lines[index] = if (line.substringAfter('=', "").isBlank()) {
                    "bind_mounts=$entry"
                } else {
                    line.trimEnd() + ",$entry"
                }
            } else {
                // Keep a trailing newline of the original file at the end.
                val insertAt = if (lines.lastOrNull() == "") lines.size - 1 else lines.size
                lines.add(insertAt, "bind_mounts=$entry")
            }
            return lines.joinToString("\n")
        }

        /** Destination of a `SRC:DEST[:ro]` bind entry. */
        internal fun mountDestination(entry: String): String? =
            entry.split(':', limit = 3).getOrNull(1)?.trim()?.trimEnd('/')

        internal fun assetUrl(base: String, name: String): String =
            base.trimEnd('/') + "/" + name

        /** Required component names that the checksum file does not cover. */
        internal fun missingComponents(
            expected: Map<String, String>,
            required: Collection<String>,
        ): List<String> = required.filter { expected[it].isNullOrBlank() }

        /** Last non-empty output lines, used to surface container errors. */
        internal fun logTail(output: String, maxLines: Int = 8): String? =
            output.trim().lineSequence().filter { it.isNotBlank() }.toList()
                .takeLast(maxLines).joinToString("\n").ifBlank { null }

        /**
         * Asset file name for a bundled component. aapt2 transparently unpacks
         * `.gz` assets (and renames them), so the tarball is stored with a
         * `.bin` suffix to keep its original bytes and name.
         */
        internal fun bundledAssetName(name: String): String =
            if (name.endsWith(".gz")) "$name.bin" else name

        /**
         * Parses `sha256sum` output (the release workflow hashes the whole
         * directory, so names arrive as `./name`). The binary-mode `*name`
         * marker is accepted too. Only 64-char hex digests are kept, so stray
         * text is ignored.
         */
        internal fun parseChecksums(text: String): Map<String, String> =
            text.lineSequence().mapNotNull { line ->
                val parts = line.trim().split(Regex("\\s+"), limit = 2)
                if (parts.size != 2) return@mapNotNull null
                val hash = parts[0].lowercase()
                if (hash.length != 64 || hash.any { it !in "0123456789abcdef" }) {
                    return@mapNotNull null
                }
                val name = parts[1].removePrefix("*").substringAfterLast('/')
                if (name.isBlank()) null else name to hash
            }.toMap()

        internal fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }
    }
}
