package com.vapp.core.pm

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.drawable.Drawable
import com.vapp.core.engine.HiddenApi

/**
 * Builds framework metadata for a guest slot out of its sandboxed APK.
 *
 * The host's package manager knows nothing about a slot, so every query a guest
 * makes about itself has to be answered from here. The archive is parsed with
 * `sourceDir` already pointing at the sandbox copy, so resource-backed fields
 * (label, icon, theme) resolve against the guest, never the host.
 */
internal object GuestResolver {

    /** Parsed archive per slot; a slot's APK never changes after install. */
    private val archives = HashMap<String, PackageInfo>()

    fun packageInfo(context: Context, guest: GuestPackage, flags: Int): PackageInfo? {
        val source = synchronized(archives) { archives[guest.key] }
            ?: parse(context, guest)?.also { synchronized(archives) { archives[guest.key] = it } }
            ?: return null

        applyPaths(guest, source.applicationInfo ?: return null)
        return source
    }

    fun applicationInfo(context: Context, guest: GuestPackage, flags: Int): ApplicationInfo? =
        packageInfo(context, guest, flags)?.applicationInfo

    /** Guest icon, loaded from the archive rather than the host package. */
    fun icon(context: Context, guest: GuestPackage): Drawable? {
        val app = applicationInfo(context, guest, 0) ?: return null
        return runCatching { context.packageManager.getApplicationIcon(app) }.getOrNull()
    }

    private fun parse(context: Context, guest: GuestPackage): PackageInfo? {
        val info = runCatching {
            context.packageManager.getPackageArchiveInfo(guest.sourceDir, 0)
        }.getOrNull() ?: return null

        // Both paths must be set before any resource-backed lookup.
        val app = info.applicationInfo ?: return null
        app.sourceDir = guest.sourceDir
        app.publicSourceDir = guest.sourceDir
        return info
    }

    /**
     * Point every path field at the sandbox. Called on each query because the
     * framework copies and mutates PackageInfo instances freely.
     */
    private fun applyPaths(guest: GuestPackage, app: ApplicationInfo) {
        app.packageName = guest.packageName
        app.sourceDir = guest.sourceDir
        app.publicSourceDir = guest.sourceDir
        app.dataDir = guest.dataDir
        app.nativeLibraryDir = guest.nativeLibraryDir

        // Splits must be visible to the framework too, not only to the loader:
        // resource lookups that live in a config split resolve through these.
        if (guest.splitDirs.isEmpty()) {
            app.splitSourceDirs = null
            app.splitPublicSourceDirs = null
        } else {
            val splits = guest.splitDirs.toTypedArray()
            app.splitSourceDirs = splits
            app.splitPublicSourceDirs = splits
        }

        // The guest must see its own targetSdk, not the container's 28 —
        // this is what keeps behaviour switches correct inside the sandbox.
        if (guest.targetSdk > 0) app.targetSdkVersion = guest.targetSdk
        if (guest.minSdk > 0) app.minSdkVersion = guest.minSdk

        app.enabled = true
        @Suppress("DEPRECATION")
        run { app.uid = android.os.Process.myUid() }

        // Both protected-storage roots are hidden fields (API 29+), so they are
        // written reflectively: whichever storage the guest process runs on, its
        // paths must stay inside the slot's sandbox. Absent on older platforms,
        // where [HiddenApi.setFieldQuietly] is simply a no-op.
        HiddenApi.setFieldQuietly(app, "credentialProtectedDataDir", guest.dataDir)
        HiddenApi.setFieldQuietly(app, "deviceProtectedDataDir", guest.dataDir)
    }

    fun invalidate() {
        synchronized(archives) { archives.clear() }
    }
}
