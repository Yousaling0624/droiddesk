package com.droiddesk

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSetupTest {

    private val fullOutput = """
        freeform=1
        resizable=1
        anland_module=1
        module_version=0.4
        auto_attach=1
        daemon=1
        daemon_log=daemon ready
        socket=1
        droidspaces_path=/data/local/Droidspaces/bin/droidspaces
        hook_boot=boot-abc
        boot_id=boot-abc
    """.trimIndent()

    @Test
    fun `configured when settings and Anland are present`() {
        val status = DeviceSetup.parseStatus(
            fullOutput,
            hostApk = true,
            hostApkVersion = "0.1",
        )

        assertTrue(status.freeform)
        assertTrue(status.forceResizable)
        assertTrue(status.anlandConfigured)
        assertTrue(status.configured)
        assertTrue(status.daemonRunning)
        assertTrue(status.droidspaces)
        assertTrue(status.droidspacesPath.endsWith("/bin/droidspaces"))
        assertTrue(status.daemonLog.isNotBlank())
        assertTrue(status.moduleVersion == "0.4")
        assertTrue(status.hostApkVersion == "0.1")
    }

    @Test
    fun `module version is optional and may contain spaces`() {
        val status = DeviceSetup.parseStatus(
            """
                anland_module=1
                module_version=0.4 (DroidDesk build)
            """.trimIndent(),
            hostApk = true,
        )

        assertTrue(status.moduleVersion == "0.4 (DroidDesk build)")
        assertTrue(status.hostApkVersion.isEmpty())
    }

    @Test
    fun `hook marker from an older boot is ignored`() {
        val status = DeviceSetup.parseStatus(
            fullOutput.replace("boot_id=boot-abc", "boot_id=boot-new"),
            hostApk = true,
        )

        assertFalse(status.hookActive)
    }

    @Test
    fun `missing Anland config is not reported as configured`() {
        val status = DeviceSetup.parseStatus(
            """
                freeform=1
                resizable=1
                anland_module=1
                auto_attach=0
                daemon=0
                socket=0
                droidspaces_path=
            """.trimIndent(),
            hostApk = false,
        )

        assertTrue(status.settingsReady)
        assertFalse(status.anlandConfigured)
        assertFalse(status.configured)
        assertFalse(status.hostApk)
        assertFalse(status.hookActive)
    }

    @Test
    fun `Anland 5 x is detected but never treated as 6 x`() {
        val status = DeviceSetup.parseStatus(
            """
                freeform=1
                resizable=1
                anland_module=0
                anland5_module=1
            """.trimIndent(),
            hostApk = false,
            host5Apk = true,
        )

        assertTrue(status.anland5Detected)
        assertFalse(status.anlandConfigured)
        assertFalse(status.configured)
    }

    @Test
    fun `settings null or empty is not ready`() {
        val status = DeviceSetup.parseStatus(
            """
                freeform=null
                resizable=
            """.trimIndent(),
            hostApk = true,
        )

        assertFalse(status.freeform)
        assertFalse(status.forceResizable)
        assertFalse(status.settingsReady)
    }
}
