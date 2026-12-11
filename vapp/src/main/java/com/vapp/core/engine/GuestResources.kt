package com.vapp.core.engine

import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.util.Log
import com.vapp.core.pm.GuestPackage

/**
 * Builds the guest's [Resources] out of its sandboxed APK.
 *
 * The host's `AssetManager` knows only the host APK, so a fresh manager is
 * created and the guest APK is added to it. The resulting `Resources` resolves
 * the guest's own layouts, strings, themes and drawables — without this, any
 * `findViewById` on an inflated guest layout would look up host ids and either
 * crash or silently return null.
 */
internal object GuestResources {

    private const val TAG = "VApp.Resources"

    fun build(host: Context, guest: GuestPackage): Resources? = runCatching {
        val assets = AssetManager::class.java.getDeclaredConstructor()
            .apply { isAccessible = true }
            .newInstance()

        val addAssetPath = Reflect.method(AssetManager::class.java, "addAssetPath", String::class.java)
            ?: run {
                Log.w(TAG, "AssetManager.addAssetPath missing on this platform")
                return null
            }

        val cookie = addAssetPath.invoke(assets, guest.sourceDir) as? Int ?: 0
        if (cookie == 0) {
            Log.w(TAG, "addAssetPath rejected ${guest.sourceDir}")
            return null
        }

        // Share the host's metrics and configuration so the guest sees the real
        // screen instead of a default 320dpi configuration.
        val hostResources = host.resources
        Resources(assets, hostResources.displayMetrics, hostResources.configuration)
    }.getOrElse {
        Log.w(TAG, "failed to build resources for ${guest.packageName}", it)
        null
    }
}
