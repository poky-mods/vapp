package com.vapp.core.pm

import android.content.Context
import java.io.File

/**
 * Canonical on-disk layout of the container. Every subsystem resolves paths
 * through here so a slot's locations never drift between components.
 *
 *   <files>/vapp/packages.json          install table
 *   <files>/vapp/app/<pkg>/base.apk     sandboxed guest APK (shared by slots)
 *   <files>/vapp/data/<userId>/<pkg>/   per-slot private data
 *   <files>/vapp/data/<userId>/<pkg>/lib  per-slot native libs
 */
internal object VPaths {

    private const val ROOT = "vapp"

    fun root(context: Context): File = File(context.filesDir, ROOT)

    fun appDir(context: Context, packageName: String): File = File(root(context), "app/$packageName")

    fun apk(context: Context, packageName: String): File = File(appDir(context, packageName), "base.apk")

    fun dataDir(context: Context, userId: Int, packageName: String): File =
        File(root(context), "data/$userId/$packageName")

    fun nativeDir(context: Context, userId: Int, packageName: String): File =
        File(dataDir(context, userId, packageName), "lib")
}
