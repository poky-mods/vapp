package com.vapp.core.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoragePathPolicyTest {

    /**
     * The sandbox root *is* the clone's external directory, i.e. the value
     * passed as `sandboxRoot` is `.../com.example/external`, not the slot root.
     * `/sdcard/x` therefore maps to `<sandbox>/x`.
     */
    private val sandbox = "/data/user/0/com.vapp.app/files/vapp/data/2/com.example/external"

    private val canonical = StoragePathPolicy.EXTERNAL_ROOTS.first()

    @Test
    fun externalPathsAreRewrittenIntoTheSlot() {
        assertEquals(
            "$sandbox/save.dat",
            StoragePathPolicy.toSandbox("/sdcard/save.dat", sandbox),
        )
        assertEquals(
            "$sandbox/Download/a.zip",
            StoragePathPolicy.toSandbox("/storage/emulated/0/Download/a.zip", sandbox),
        )
        // The root itself maps to the sandbox root, with no trailing segment.
        assertEquals(sandbox, StoragePathPolicy.toSandbox("/mnt/sdcard", sandbox))
        assertEquals(sandbox, StoragePathPolicy.toSandbox("/storage/self/primary", sandbox))
    }

    @Test
    fun privatePathsAreLeftAlone() {
        assertEquals("/data/data/x/files/a", StoragePathPolicy.toSandbox("/data/data/x/files/a", sandbox))
        // A directory that merely shares the prefix is not external.
        assertEquals("/data/sdcard_backup/a", StoragePathPolicy.toSandbox("/data/sdcard_backup/a", sandbox))
        // "contains /sdcard" is not "is under /sdcard".
        assertEquals("/data/tmp/x/sdcard/a", StoragePathPolicy.toSandbox("/data/tmp/x/sdcard/a", sandbox))
    }

    @Test
    fun rewritingIsIdempotent() {
        val once = StoragePathPolicy.toSandbox("/sdcard/a/b", sandbox)
        val twice = StoragePathPolicy.toSandbox(once, sandbox)
        assertEquals(once, twice)
        // The classic bug this guards against: <sandbox>/external/external/b.
        assertFalse(twice.contains("external/external"))
    }

    @Test
    fun guestPathIsRestoredOnTheWayOut() {
        val inSandbox = StoragePathPolicy.toSandbox("/sdcard/Music/a.mp3", sandbox)
        assertEquals("$canonical/Music/a.mp3", StoragePathPolicy.toGuest(inSandbox, sandbox))
    }

    @Test
    fun roundTripIsStableOnceNormalised() {
        // `/sdcard` and `/storage/emulated/0` are the same directory; the mapping
        // normalises to the canonical spelling, so a round trip is stable from
        // the canonical form onwards.
        val guest = "$canonical/Pictures/p.jpg"
        val roundTripped = StoragePathPolicy.toGuest(StoragePathPolicy.toSandbox(guest, sandbox), sandbox)
        assertEquals(guest, roundTripped)
        // And a second round trip is a no-op.
        assertEquals(roundTripped, StoragePathPolicy.toGuest(StoragePathPolicy.toSandbox(roundTripped, sandbox), sandbox))
    }

    @Test
    fun nonSandboxPathsAreNotRewrittenOnTheWayOut() {
        assertEquals("/data/other/x", StoragePathPolicy.toGuest("/data/other/x", sandbox))
        // Prefix match must respect segment boundaries.
        assertEquals("${sandbox}extra/x", StoragePathPolicy.toGuest("${sandbox}extra/x", sandbox))
    }

    @Test
    fun externalDetectionUsesSegmentBoundaries() {
        assertTrue(StoragePathPolicy.isExternalPath("/sdcard"))
        assertTrue(StoragePathPolicy.isExternalPath("/storage/emulated/0/DCIM"))
        assertFalse(StoragePathPolicy.isExternalPath("/sdcard_backup"))
        assertFalse(StoragePathPolicy.isExternalPath("/data/local/tmp"))
    }

    @Test
    fun anEmptySandboxDisablesRewriting() {
        // Better to leave a guest seeing the real path than to rewrite into
        // "/x", which would target the filesystem root.
        assertEquals("/sdcard/a", StoragePathPolicy.toSandbox("/sdcard/a", ""))
        assertEquals("$sandbox/x", StoragePathPolicy.toGuest("$sandbox/x", ""))
    }

    @Test
    fun containmentCheckRespectsSegmentBoundaries() {
        assertTrue(StoragePathPolicy.isInside("$sandbox/a", sandbox))
        assertTrue(StoragePathPolicy.isInside(sandbox, sandbox))
        assertFalse(StoragePathPolicy.isInside("${sandbox}2/a", sandbox))
    }
}
