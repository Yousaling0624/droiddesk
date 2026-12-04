package com.droiddesk.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DsCliTest {

    @Test
    fun `session probe parses the user and anland environment`() {
        val s = DsCli.parseSession(
            """
            UID=1000
            USER=Gold
            HOME=/home/Gold
            BUS=unix:path=/run/user/1000/bus
            DISP=:0
            DISP=:5
            XA=/run/user/1000/xauth_abc
            E_XDG_RUNTIME_DIR=/run/user/1000
            E_WAYLAND_DISPLAY=wayland-anland
            E_DBUS_SESSION_BUS_ADDRESS=unix:path=/run/user/1000/bus
            """.trimIndent(),
        )

        assertNotNull(s)
        s!!
        assertEquals("1000", s.uid)
        assertEquals("Gold", s.user)
        assertEquals("/home/Gold", s.home)
        assertEquals("unix:path=/run/user/1000/bus", s.bus)
        // The anlandx display (second DISP line) wins over the legacy :0.
        assertEquals(":5", s.disp)
        assertEquals("/run/user/1000/xauth_abc", s.xa)
        assertEquals(
            listOf(
                "XDG_RUNTIME_DIR" to "/run/user/1000",
                "WAYLAND_DISPLAY" to "wayland-anland",
                "DBUS_SESSION_BUS_ADDRESS" to "unix:path=/run/user/1000/bus",
            ),
            s.anlandEnv.map { it[0] to it[1] },
        )
    }

    @Test
    fun `session probe without a USER line means the account is missing`() {
        assertNull(DsCli.parseSession(""))
        assertNull(DsCli.parseSession("UID=1000\nHOME=/home/Gold\n"))
    }

    @Test
    fun `session probe always exits zero so optional files are not a missing user`() {
        val script = DsCli.userProbe("Gold")

        assertTrue(script.startsWith("ent=\$(getent passwd 'Gold') || exit 0"))
        // ~/.anlandx-env and the socket checks are optional. The script used
        // to end with `[ -f ... ] && sed ...`; when the file was absent the
        // whole probe exited 1 and an existing user was reported as missing.
        assertTrue(script.trimEnd().endsWith("exit 0"))
    }
}
