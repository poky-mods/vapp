package com.vapp.core.engine

import java.util.concurrent.ConcurrentHashMap

/**
 * Registry of guest class loaders, keyed by clone identity.
 *
 * Stage 4 only provides the registry and the lookup path used by
 * [HackAppComponentFactory]. Building the real loader (dex expansion of the
 * guest APK) lands with the guest environment work; until then lookups return
 * null and components fall back to the host loader.
 */
internal object GuestClassLoader {

    private val loaders = ConcurrentHashMap<String, ClassLoader>()

    fun key(identity: VClient.Identity): String =
        "${identity.packageName}:${identity.userId}"

    fun register(identity: VClient.Identity, loader: ClassLoader) {
        loaders[key(identity)] = loader
    }

    fun unregister(identity: VClient.Identity) {
        loaders.remove(key(identity))
    }

    fun forGuest(identity: VClient.Identity): ClassLoader? = loaders[key(identity)]

    fun clear() = loaders.clear()
}
