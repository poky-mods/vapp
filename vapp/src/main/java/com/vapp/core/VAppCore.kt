package com.vapp.core

import android.content.Context
import android.content.Intent
import android.util.Log
import com.vapp.core.ams.VActivityManagerService
import com.vapp.core.bean.AppInfo
import com.vapp.core.engine.Engine
import com.vapp.core.engine.GuestRuntimes
import com.vapp.core.pm.GuestPackage
import com.vapp.core.pm.GuestResolver
import com.vapp.core.pm.VPackageManagerService

/**
 * Public entry point of the cloner core.
 *
 * Implemented: install / uninstall / slot bookkeeping (persisted under
 * `<files>/vapp`), guest boot (class loader, resources, `Application`) and
 * launch through a stub activity. Still missing: attaching a guest `Activity`
 * to the framework's `ActivityThread` record, which is what would put the
 * guest's own UI on screen. The API does not change as that fills in, which is
 * what keeps the shell stable.
 */
object VAppCore {

    private const val TAG = "VApp.Core"

    /** Semantic version of the core, surfaced in the app shell. */
    const val VERSION: String = "0.1.0"

    @Volatile
    private var appContext: Context? = null

    /** Called once from the Application class. */
    fun install(context: Context) {
        appContext = context.applicationContext
        Engine.install(context)
    }

    /** True once [install] has been called. */
    val isReady: Boolean
        get() = appContext != null

    /** Engine diagnostics for the shell / logs. */
    fun engineStatus(): String {
        val hidden = if (Engine.hiddenApiAvailable) "hidden-api ok" else "hidden-api blocked"
        val installed = appContext?.let { VPackageManagerService.list(it).size } ?: 0
        return "engine $VERSION · $hidden · pool ${Engine.PROCESS_POOL_SIZE} · $installed installed"
    }

    /** Placeholder descriptor so the shell has something to render. */
    fun describe(): String = "VApp core $VERSION (skeleton)"

    // --- catalogue ---------------------------------------------------------

    /**
     * Apps on the device that can be cloned: every launcher entry we can read,
     * minus ourselves. [cloneCount] is filled from the install table so the grid
     * can badge already-cloned apps.
     */
    fun getInstalledApplications(): List<AppInfo> {
        val context = appContext ?: return emptyList()
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)

        return pm.queryIntentActivities(launcherIntent, 0)
            .asSequence()
            .filter { it.activityInfo.packageName != context.packageName }
            .distinctBy { it.activityInfo.packageName }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }
            .mapNotNull { resolve ->
                val pkg = resolve.activityInfo.packageName
                val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
                    ?: return@mapNotNull null
                AppInfo(
                    packageName = pkg,
                    label = pm.getApplicationLabel(info).toString(),
                    icon = runCatching { pm.getApplicationIcon(info) }.getOrNull(),
                    userId = VPackageManagerService.users(context, pkg).firstOrNull() ?: 0,
                    cloneCount = VPackageManagerService.users(context, pkg).size,
                )
            }
            .toList()
    }

    /** Clone slots that already exist inside the container. */
    fun getGuestApps(): List<AppInfo> {
        val context = appContext ?: return emptyList()
        return VPackageManagerService.list(context).map { guest ->
            AppInfo(
                packageName = guest.packageName,
                label = guest.label,
                icon = GuestResolver.icon(context, guest),
                userId = guest.userId,
                cloneCount = VPackageManagerService.users(context, guest.packageName).size,
            )
        }
    }

    // --- install / clone ---------------------------------------------------

    /**
     * Install an APK from disk into [userId]. The guest file is never modified:
     * it is copied into the container and recorded in the install table.
     *
     * Pass [splits] for apps distributed as a split APK set.
     */
    fun installApk(apkPath: String, userId: Int = 0, splits: List<String> = emptyList()): Boolean {
        val context = appContext ?: return false
        return VPackageManagerService.install(context, apkPath, userId, splits) != null
    }

    /**
     * Clone an app that is already on the device. Returns the allocated slot,
     * or null when the app cannot be read or an install fails.
     *
     * Without an explicit [userId] the first free slot is used, which is what
     * the installer screen wants: tap the app again, get a second copy.
     */
    fun clonePackage(packageName: String, userId: Int? = null): Int? {
        val context = appContext ?: return null
        val info = runCatching {
            context.packageManager.getApplicationInfo(packageName, 0)
        }.getOrNull()

        if (info == null) {
            Log.w(TAG, "cannot read application info for $packageName")
            return null
        }

        // Apps installed from Play ship most of their code in splits; cloning
        // only the base APK would produce a clone that dies on first launch.
        val splits = info.splitSourceDirs?.toList().orEmpty()

        val slot = userId ?: VPackageManagerService.nextFreeSlot(context, packageName)
        return VPackageManagerService.install(context, info.sourceDir, slot, splits)?.userId
    }

    /** Remove one clone slot. Returns false when the slot did not exist. */
    fun uninstallPackageAsUser(packageName: String, userId: Int): Boolean {
        val context = appContext ?: return false
        val guest = VPackageManagerService.find(context, packageName, userId)
        val removed = VPackageManagerService.uninstall(context, packageName, userId)
        // Drop the loader/resources/Application of the slot we just deleted.
        if (removed && guest != null) GuestRuntimes.release(guest)
        return removed
    }

    /** Every slot allocated for [packageName]. */
    fun users(packageName: String): List<Int> {
        val context = appContext ?: return emptyList()
        return VPackageManagerService.users(context, packageName)
    }

    /** Installed clone slots, as engine records rather than UI beans. */
    fun guests(): List<GuestPackage> {
        val context = appContext ?: return emptyList()
        return VPackageManagerService.list(context)
    }

    // --- launching ---------------------------------------------------------

    /**
     * Launch an app: a clone when one exists, otherwise the host app itself.
     *
     * A clone is started through a stub activity (the system will not start a
     * guest component directly); the stub resolves the guest and attaches its
     * identity. Host apps keep the ordinary launch path.
     */
    fun launchApk(intent: Intent): Boolean {
        val context = appContext ?: return false
        val target = intent.component?.packageName ?: intent.`package`

        if (target != null) {
            val userId = VPackageManagerService.users(context, target).firstOrNull()
            if (userId != null) {
                return VActivityManagerService.launch(context, target, userId, intent)
            }
        }

        return runCatching {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    /** Start clone [userId] of [packageName], or false when it is not installed. */
    fun launchClone(packageName: String, userId: Int = 0): Boolean {
        val context = appContext ?: return false
        return VActivityManagerService.launch(context, packageName, userId)
    }

    /**
     * Diagnostics for one clone slot: whether the framework built its
     * `LoadedApk` (and therefore whether its activities are launched by the
     * system) or the engine is on the degraded path.
     */
    fun describeRuntime(packageName: String, userId: Int = 0): String? {
        val context = appContext ?: return null
        val guest = VPackageManagerService.find(context, packageName, userId) ?: return null
        return GuestRuntimes.get(guest)?.describe()
    }

    /** Resolve an app's launch intent through the host. */
    fun getLaunchIntent(packageName: String): Intent? {
        val context = appContext ?: return null
        return context.packageManager.getLaunchIntentForPackage(packageName)
    }

    /** True when the package is installed on the device or inside the container. */
    fun isInstalled(packageName: String): Boolean {
        val context = appContext ?: return false
        if (VPackageManagerService.users(context, packageName).isNotEmpty()) return true
        return runCatching {
            context.packageManager.getApplicationInfo(packageName, 0)
            true
        }.getOrDefault(false)
    }
}
