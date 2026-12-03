package com.droiddesk

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSetupTest {

    private val fullOutput = """
        freeform=1
        resizable=1
        anland_module=1
        auto_attach=1
        daemon=1
        socket=1
        droidspaces=1
        hook_boot=boot-abc
        boot_id=boot-abc
    """.trimIndent()

    @Test
    fun `configured when settings and Anland are present`() {
        val status = DeviceSetup.parseStatus(fullOutput, hostApk = true)

        assertTrue(status.freeform)
        assertTrue(status.forceResizable)
        assertTrue(status.anlandConfigured)
        assertTrue(status.configured)
        assertTrue(status.daemonRunning)
        assertTrue(status.droidspaces)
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
                droidspaces=0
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
