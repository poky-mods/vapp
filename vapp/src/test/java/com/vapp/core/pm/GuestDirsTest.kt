package com.vapp.core.pm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The guarantee Stage 7 introduces: two clones of the same package get two
 * disjoint directory trees. These are plain JVM tests — [GuestDirs] only touches
 * `java.io.File`, so no device or emulator is needed.
 */
class GuestDirsTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun guest(userId: Int, root: File = temp.root): GuestPackage = GuestPackage(
        packageName = "com.example.app",
        userId = userId,
        versionCode = 1L,
        versionName = "1.0",
        label = "Example",
        sourceDir = File(root, "base.apk").absolutePath,
        dataDir = File(root, "data/$userId").absolutePath,
        nativeLibraryDir = File(root, "data/$userId/lib").absolutePath,
        targetSdk = 30,
        minSdk = 26,
        launchActivity = "com.example.app.MainActivity",
        applicationClass = "com.example.app.ExampleApp",
    )

    @Test
    fun `ensure creates the whole per-slot layout`() {
        val slot = guest(userId = 0)
        GuestDirs.ensure(slot)

        listOf("files", "cache", "code_cache", "databases", "shared_prefs", "no_backup").forEach {
            assertTrue("$it should exist", File(slot.dataDir, it).isDirectory)
        }
        assertTrue("native lib dir should exist", File(slot.nativeLibraryDir).isDirectory)
    }

    @Test
    fun `accessors resolve inside the slot`() {
        val slot = guest(userId = 3)
        GuestDirs.ensure(slot)

        assertEquals(File(slot.dataDir, "files"), GuestDirs.files(slot))
        assertEquals(File(slot.dataDir, "cache"), GuestDirs.cache(slot))
        assertEquals(File(slot.dataDir, "code_cache"), GuestDirs.codeCache(slot))
        assertEquals(File(slot.dataDir, "databases/app.db"), GuestDirs.database(slot, "app.db"))
        assertEquals(File(slot.dataDir, "external/files"), GuestDirs.external(slot, "files"))
    }

    @Test
    fun `two clones of the same package never share a directory`() {
        val first = guest(userId = 0)
        val second = guest(userId = 1)

        GuestDirs.ensure(first)
        GuestDirs.ensure(second)

        assertNotEquals(first.dataDir, second.dataDir)
        assertNotEquals(GuestDirs.files(first), GuestDirs.files(second))
        assertNotEquals(GuestDirs.cache(first), GuestDirs.cache(second))
        // Same package, so the APK copy is intentionally shared.
        assertEquals(first.packageName, second.packageName)
    }
}
