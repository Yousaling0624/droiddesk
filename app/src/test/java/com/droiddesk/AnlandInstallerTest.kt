package com.droiddesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AnlandInstallerTest {

    @Test
    fun `container packages include the C library headers gcc only recommends`() {
        val packages = AnlandInstaller.CONTAINER_APT_PACKAGES

        // gcc only Recommends libc6-dev; --no-install-recommends used to leave
        // sys/types.h out, so miniwm.c failed to compile.
        assertTrue("libc6-dev 缺失会导致 sys/types.h 编译失败", "libc6-dev" in packages)
        listOf(
            "gcc",
            "libx11-dev",
            "libxcomposite-dev",
            "libcap-dev",
            "xwayland",
            "meson",
            "ninja-build",
            "libpam-systemd",
            // Xwayland 的 glamor 需要 DRI 驱动；缺 libgl1-mesa-dri 时会话
            // 服务启动即退出。
            "libgl1-mesa-dri",
            "libgbm1",
        ).forEach { assertTrue("$it 是容器会话构建/运行所需", it in packages) }
        assertEquals("依赖列表不应有重复项", packages.size, packages.toSet().size)
    }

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

    @Test
    fun `bundled asset names avoid aapt gz unpacking`() {
        assertEquals("anlandx.tar.gz.bin", AnlandInstaller.bundledAssetName("anlandx.tar.gz"))
        assertEquals("anland-wayland.apk", AnlandInstaller.bundledAssetName("anland-wayland.apk"))
        assertEquals("anland-awl.zip", AnlandInstaller.bundledAssetName("anland-awl.zip"))
        assertEquals("SHA256SUMS.txt", AnlandInstaller.bundledAssetName("SHA256SUMS.txt"))
    }

    @Test
    fun `bind mount is appended to an empty or existing config`() {
        assertEquals(
            "bind_mounts=/data/local/tmp/awl:/run/anland",
            AnlandInstaller.ensureRuntimeBindMount(""),
        )
        assertEquals(
            """
            name=debian
            bind_mounts=/srv/www:/var/www:ro,/data/local/tmp/awl:/run/anland
            rootfs_path=/x.img
            """.trimIndent() + "\n",
            AnlandInstaller.ensureRuntimeBindMount(
                "name=debian\nbind_mounts=/srv/www:/var/www:ro\nrootfs_path=/x.img\n",
            ),
        )
        assertEquals(
            "name=debian\nbind_mounts=/data/local/tmp/awl:/run/anland\n",
            AnlandInstaller.ensureRuntimeBindMount("name=debian\n"),
        )
    }

    @Test
    fun `bind mount is left alone when the destination is already mounted`() {
        assertEquals(
            null,
            AnlandInstaller.ensureRuntimeBindMount(
                "bind_mounts=/data/local/tmp/awl:/run/anland\n",
            ),
        )
        assertEquals(
            null,
            AnlandInstaller.ensureRuntimeBindMount(
                "bind_mounts=/other:/run/anland/:ro\n",
            ),
        )
        assertEquals("/run/anland", AnlandInstaller.mountDestination("/data/local/tmp/awl:/run/anland/:ro"))
        assertEquals(null, AnlandInstaller.mountDestination("not-a-mount"))
    }

    @Test
    fun `log tail keeps the last non-empty lines`() {
        assertEquals(
            "b\nc\nd",
            AnlandInstaller.logTail("\n\na\nb\n\nc\n\nd\n\n", maxLines = 3),
        )
        assertEquals(null, AnlandInstaller.logTail("  \n\n"))
    }

    @Test
    fun `missing components reports names absent from the checksum file`() {
        val sum = "a".repeat(64)
        val expected = mapOf(
            "anland-wayland.apk" to sum,
            "anland-awl.zip" to "",
        )
        val required = listOf(
            "anland-wayland.apk",
            "anland-awl.zip",
            "anlandx.tar.gz",
        )

        assertEquals(
            listOf("anland-awl.zip", "anlandx.tar.gz"),
            AnlandInstaller.missingComponents(expected, required),
        )
        assertEquals(
            emptyList<String>(),
            AnlandInstaller.missingComponents(
                mapOf("anlandx.tar.gz" to sum),
                listOf("anlandx.tar.gz"),
            ),
        )
    }
}
