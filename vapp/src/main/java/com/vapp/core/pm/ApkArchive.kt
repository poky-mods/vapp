package com.vapp.core.pm

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build

/**
 * Reads metadata out of a guest APK without installing it anywhere.
 *
 * `getPackageArchiveInfo` leaves `ApplicationInfo.sourceDir` null, which makes
 * every label/icon/resource lookup fall back to the *host* package. Setting
 * sourceDir first is what makes the archive readable as if it were installed.
 */
internal object ApkArchive {

    private const val FLAGS = PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA

    data class Parsed(
        val packageName: String,
        val versionCode: Long,
        val versionName: String?,
        val label: String,
        val targetSdk: Int,
        val minSdk: Int,
        val launchActivity: String?,
        val applicationClass: String?,
    )

    fun parse(context: Context, apkPath: String): Parsed? {
        val pm = context.packageManager
        val info = archiveInfo(pm, apkPath) ?: return null
        val app = info.applicationInfo ?: return null

        return Parsed(
            packageName = info.packageName,
            versionCode = versionCode(info),
            versionName = info.versionName,
            label = label(pm, app),
            targetSdk = app.targetSdkVersion,
            minSdk = app.minSdkVersion,
            launchActivity = launchActivity(info),
            applicationClass = app.className?.takeIf { it.isNotBlank() },
        )
    }

    /** Guest icon, read straight from the archive. */
    fun icon(context: Context, apkPath: String): Drawable? {
        val pm = context.packageManager
        val app = archiveInfo(pm, apkPath)?.applicationInfo ?: return null
        return runCatching { pm.getApplicationIcon(app) }.getOrNull()
    }

    private fun archiveInfo(pm: PackageManager, apkPath: String): PackageInfo? {
        val info = runCatching { pm.getPackageArchiveInfo(apkPath, FLAGS) }.getOrNull() ?: return null
        val app = info.applicationInfo ?: return null
        // Both must be set before any resource-backed lookup.
        app.sourceDir = apkPath
        app.publicSourceDir = apkPath
        return info
    }

    private fun label(pm: PackageManager, app: ApplicationInfo): String =
        runCatching { pm.getApplicationLabel(app).toString() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: app.packageName

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            info.versionCode.toLong()
        }

    /**
     * Best-effort launch activity.
     *
     * `PackageInfo` does not expose intent filters for an uninstalled archive,
     * so exact resolution needs the guest's own parsed manifest. Until the
     * package parser lands, pick the conventional main activity when there is
     * one, else the only activity, else the first enabled one.
     */
    private fun launchActivity(info: PackageInfo): String? {
        val activities = info.activities?.filter { it.enabled } ?: return null
        if (activities.isEmpty()) return null

        return activities.firstOrNull { it.name.endsWith("MainActivity") }?.name
            ?: activities.singleOrNull()?.name
            ?: activities.first().name
    }
}
