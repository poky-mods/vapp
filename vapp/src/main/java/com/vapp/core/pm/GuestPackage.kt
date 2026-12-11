package com.vapp.core.pm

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
) {
    val key: String get() = keyOf(packageName, userId)

    companion object {
        fun keyOf(packageName: String, userId: Int): String = "$packageName:$userId"
    }
}
