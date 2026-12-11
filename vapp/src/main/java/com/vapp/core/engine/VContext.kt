package com.vapp.core.engine

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.content.res.AssetManager
import android.content.res.Resources
import com.vapp.core.pm.GuestDirs
import com.vapp.core.pm.GuestPackage
import com.vapp.core.pm.GuestResolver
import java.io.File

/**
 * The `Context` a guest sees instead of the host's.
 *
 * Every storage and resource entry point is redirected to the clone slot, which
 * is what makes two clones of the same package fully independent: they share the
 * source APK, and nothing else.
 *
 * SharedPreferences are namespaced per slot rather than rewritten to another
 * file. Same isolation guarantee, without depending on `ContextImpl` internals
 * that move between API levels.
 */
internal class VContext(
    base: Context,
    private val guest: GuestPackage,
    private val guestLoader: ClassLoader,
    private val guestResources: Resources,
) : ContextWrapper(base) {

    override fun getPackageName(): String = guest.packageName

    override fun getClassLoader(): ClassLoader = guestLoader

    override fun getResources(): Resources = guestResources

    override fun getAssets(): AssetManager = guestResources.assets

    override fun getApplicationInfo(): ApplicationInfo =
        GuestResolver.applicationInfo(this, guest, 0) ?: super.getApplicationInfo()

    override fun getApplicationContext(): Context = this

    override fun getFilesDir(): File = GuestDirs.files(guest)

    override fun getCacheDir(): File = GuestDirs.cache(guest)

    override fun getCodeCacheDir(): File = GuestDirs.codeCache(guest)

    override fun getNoBackupFilesDir(): File = GuestDirs.noBackup(guest)

    override fun getDir(name: String, mode: Int): File = GuestDirs.dir(guest, name)

    override fun getDatabasePath(name: String): File = GuestDirs.database(guest, name)

    override fun getObbDir(): File = GuestDirs.obb(guest)

    override fun getExternalFilesDir(type: String?): File = GuestDirs.external(guest, type)

    override fun getExternalCacheDir(): File = GuestDirs.externalCache(guest)

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        super.getSharedPreferences(prefName(name), mode)

    /** Slot-qualified so two clones can never share a preference file. */
    private fun prefName(name: String): String = "vapp_${guest.userId}_${guest.packageName}_$name"
}
