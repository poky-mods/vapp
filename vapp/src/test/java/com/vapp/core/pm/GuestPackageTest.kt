package com.vapp.core.pm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class GuestPackageTest {

    private fun guest(
        packageName: String,
        userId: Int,
        splits: List<String> = emptyList(),
    ) = GuestPackage(
        packageName = packageName,
        userId = userId,
        versionCode = 1L,
        versionName = "1.0",
        label = packageName,
        sourceDir = "/data/app/$packageName/base.apk",
        dataDir = "/data/user/0/vapp/data/$userId/$packageName",
        nativeLibraryDir = "/data/user/0/vapp/data/$userId/$packageName/lib",
        targetSdk = 30,
        minSdk = 21,
        launchActivity = "$packageName.MainActivity",
        splitDirs = splits,
    )

    @Test
    fun keyCombinesPackageAndSlot() {
        assertEquals("com.example:3", GuestPackage.keyOf("com.example", 3))
    }

    @Test
    fun samePackageInTwoSlotsHasDistinctKeys() {
        val first = guest("com.example", 0)
        val second = guest("com.example", 1)

        assertNotEquals(first.key, second.key)
        // Slots must never share data — that is the whole point of cloning.
        assertNotEquals(first.dataDir, second.dataDir)
    }

    @Test
    fun copyIdentityIsTheSameSlot() {
        assertEquals(guest("com.example", 2).key, guest("com.example", 2).key)
    }

    @Test
    fun dexPathIsTheBaseApkWhenThereAreNoSplits() {
        val single = guest("com.example", 0)
        assertEquals(single.sourceDir, single.dexPath)
    }

    @Test
    fun dexPathPutsTheBaseApkFirstAndAppendsSplits() {
        val splits = listOf(
            "/data/vapp/app/com.example/split_0.apk",
            "/data/vapp/app/com.example/split_1.apk",
        )
        val split = guest("com.example", 0, splits)

        val parts = split.dexPath.split(java.io.File.pathSeparator)
        assertEquals(3, parts.size)
        // The base APK must come first: the loader searches in order.
        assertEquals(split.sourceDir, parts.first())
        assertEquals(splits, parts.drop(1))
    }
}
