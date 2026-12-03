package com.droiddesk

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class AnlandInstallerTest {

    @Test
    fun `checksums accept sha256sum output with dot slash and binary marker`() {
        val a = "a".repeat(64)
        val b = "B".repeat(64)
        val map = AnlandInstaller.parseChecksums(
            """
            $a  ./anland-wayland.apk
            $b *anland-awl.zip
            not-a-checksum
            ${"c".repeat(63)}  anlandx.tar.gz
            """.trimIndent()
        )

        assertEquals(a, map["anland-wayland.apk"])
        assertEquals(b.lowercase(), map["anland-awl.zip"])
        assertEquals(2, map.size)
    }

    @Test
    fun `sha256 matches a known vector`() {
        val file = File.createTempFile("droiddesk-sha", ".txt")
        try {
            file.writeText("abc")
            assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                AnlandInstaller.sha256Hex(file),
            )
        } finally {
            file.delete()
        }
    }

    @Test
    fun `asset url joins a trailing slash base`() {
        assertEquals(
            "https://example.test/releases/download/droiddesk-latest/anland-awl.zip",
            AnlandInstaller.assetUrl(
                "https://example.test/releases/download/droiddesk-latest/",
                "anland-awl.zip",
            ),
        )
    }
}
