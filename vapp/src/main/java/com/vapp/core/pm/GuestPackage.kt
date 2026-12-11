package com.vapp.core.pm

import java.io.File

/**
 * One installed clone slot.
 *
 * A *slot* is (package, userId): installing the same APK twice produces two
 * independent slots that share nothing but the source APK. This is the unit the
 * whole engine keys on — the install table, the process pool and the guest data
 * directories are all addressed by [userId].
 */
data class GuestPackage(
    val packageName: String,
    val userId: Int,
    val versionCode: Long,
    val versionName: String?,
    val label: String,
    /** Sandboxed copy of the guest APK (`base.apk`). */
    val sourceDir: String,
    /** Per-slot private data directory. */
    val dataDir: String,
    /** Per-slot native library directory (populated when the guest is unpacked). */
    val nativeLibraryDir: String,
    val targetSdk: Int,
    val minSdk: Int,
    val launchActivity: String?,
    /** The guest's own `Application` class; null when it relies on the default. */
    val applicationClass: String? = null,
    /**
     * Sandboxed copies of the app's split APKs, in the order they were found.
     * Play-distributed apps put code and resources in these, so a clone that
     * only has `base.apk` will crash on first launch.
     */
    val splitDirs: List<String> = emptyList(),
) {
    val key: String get() = keyOf(packageName, userId)

    /** Everything the guest's `DexClassLoader` must be given, base APK first. */
    val dexPath: String
        get() = (listOf(sourceDir) + splitDirs).joinToString(File.pathSeparator)

    companion object {
        fun keyOf(packageName: String, userId: Int): String = "$packageName:$userId"
    }
}
