package com.vapp.core.pm

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File

/**
 * The cloner core: what the container has installed, per clone slot.
 *
 * Installing copies the guest APK into the container's own storage and records
 * the slot in [InstallTable]; the guest APK itself is never modified, which is
 * what separates cloning from repackaging. All entries are keyed by
 * (packageName, userId) so the same app can be installed several times with
 * completely separate data.
 */
internal object VPackageManagerService {

    private const val TAG = "VApp.VPM"

    private val lock = Any()

    @Volatile
    private var cache: MutableMap<String, GuestPackage>? = null

    private fun table(context: Context): MutableMap<String, GuestPackage> {
        cache?.let { return it }
        val loaded = InstallTable.load(context)
        cache = loaded
        return loaded
    }

    /**
     * Install [apkPath] into [userId], together with [splits] when the app is
     * distributed as a split APK set. Idempotent for an already-used slot.
     */
    fun install(
        context: Context,
        apkPath: String,
        userId: Int = 0,
        splits: List<String> = emptyList(),
    ): GuestPackage? {
        val source = File(apkPath)
        if (!source.isFile) {
            Log.w(TAG, "install source missing: $apkPath")
            return null
        }

        val parsed = ApkArchive.parse(context, apkPath)
        if (parsed == null) {
            Log.w(TAG, "not a readable APK: $apkPath")
            return null
        }

        synchronized(lock) {
            val current = table(context)
            val key = GuestPackage.keyOf(parsed.packageName, userId)
            current[key]?.let { return it }

            val apk = VPaths.apk(context, parsed.packageName)
            apk.parentFile?.mkdirs()
            if (!copy(source, apk)) {
                Log.e(TAG, "failed to copy guest apk for ${parsed.packageName}")
                return null
            }

            val dataDir = VPaths.dataDir(context, userId, parsed.packageName).apply { mkdirs() }
            val nativeDir = VPaths.nativeDir(context, userId, parsed.packageName).apply { mkdirs() }

            // Splits carry code and resources for Play-distributed apps; without
            // them the guest starts and immediately throws NoClassDefFoundError.
            val splitDirs = copySplits(context, parsed.packageName, splits)

            // A truncated copy must fail here, not at launch time.
            if (ApkArchive.parse(context, apk.absolutePath) == null) {
                Log.e(TAG, "copied apk is unreadable, aborting install")
                apk.delete()
                dataDir.deleteRecursively()
                return null
            }

            val guest = GuestPackage(
                packageName = parsed.packageName,
                userId = userId,
                versionCode = parsed.versionCode,
                versionName = parsed.versionName,
                label = parsed.label,
                sourceDir = apk.absolutePath,
                dataDir = dataDir.absolutePath,
                nativeLibraryDir = nativeDir.absolutePath,
                targetSdk = parsed.targetSdk,
                minSdk = parsed.minSdk,
                launchActivity = parsed.launchActivity,
                applicationClass = parsed.applicationClass,
                splitDirs = splitDirs,
            )

            current[key] = guest
            InstallTable.save(context, current)
            Log.i(TAG, "installed ${guest.packageName} as user ${guest.userId}")
            return guest
        }
    }

    /** Remove one slot. The shared APK goes away with the last slot using it. */
    fun uninstall(context: Context, packageName: String, userId: Int): Boolean = synchronized(lock) {
        val current = table(context)
        val key = GuestPackage.keyOf(packageName, userId)
        val removed = current.remove(key) ?: return false

        InstallTable.save(context, current)
        File(removed.dataDir).deleteRecursively()

        val stillUsed = current.keys.any { it.substringBeforeLast(':') == packageName }
        if (!stillUsed) {
            File(removed.sourceDir).parentFile?.deleteRecursively()
        }
        Log.i(TAG, "uninstalled $packageName (user $userId)")
        true
    }

    fun list(context: Context, userId: Int = 0): List<GuestPackage> = synchronized(lock) {
        table(context).values.filter { it.userId == userId }.sortedBy { it.label.lowercase() }
    }

    fun find(context: Context, packageName: String, userId: Int = 0): GuestPackage? = synchronized(lock) {
        table(context)[GuestPackage.keyOf(packageName, userId)]
    }

    fun users(context: Context, packageName: String): List<Int> = synchronized(lock) {
        table(context).values
            .filter { it.packageName == packageName }
            .map { it.userId }
            .sorted()
    }

    /** First unused slot for a fresh clone. */
    fun nextFreeSlot(context: Context, packageName: String): Int {
        val used = users(context, packageName).toSet()
        return generateSequence(0) { it + 1 }.first { it !in used }
    }

    /** Launch intent for a slot, resolved against the recorded launch activity. */
    fun launchIntent(context: Context, packageName: String, userId: Int = 0): Intent? {
        val guest = find(context, packageName, userId) ?: return null
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setPackage(packageName)
        guest.launchActivity?.let { intent.setComponent(ComponentName(packageName, it)) }
        return intent
    }

    /** Drop the in-memory table (used by tests and by a container reset). */
    fun invalidate() {
        synchronized(lock) { cache = null }
    }

    /** Drop the in-memory table, delete every slot and the shared APKs. */
    fun reset(context: Context): Boolean = synchronized(lock) {
        cache = mutableMapOf()
        val ok = InstallTable.save(context, emptyMap())
        VPaths.root(context).deleteRecursively()
        ok
    }

    /**
     * Copy the split APKs next to the base APK. A split that cannot be read is
     * skipped rather than failing the whole install: a clone with a missing
     * optional split still launches, while one with a missing base does not.
     */
    private fun copySplits(context: Context, packageName: String, splits: List<String>): List<String> {
        if (splits.isEmpty()) return emptyList()

        val dir = VPaths.appDir(context, packageName).apply { mkdirs() }
        val copies = mutableListOf<String>()

        splits.forEachIndexed { index, path ->
            val source = File(path)
            if (!source.isFile) {
                Log.w(TAG, "split $path missing, skipping")
                return@forEachIndexed
            }
            // Name by index, not by the original config name: two splits can
            // share a config suffix and would overwrite each other.
            val target = File(dir, "split_$index.apk")
            if (copy(source, target)) {
                copies += target.absolutePath
            } else {
                Log.w(TAG, "split $path could not be copied, skipping")
            }
        }

        Log.i(TAG, "copied ${copies.size}/${splits.size} splits for $packageName")
        return copies
    }

    private fun copy(source: File, target: File): Boolean = try {
        source.inputStream().use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        true
    } catch (t: Throwable) {
        Log.e(TAG, "apk copy failed", t)
        target.delete()
        false
    }
}
