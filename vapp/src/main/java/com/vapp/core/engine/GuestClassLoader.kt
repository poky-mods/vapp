package com.vapp.core.engine

import java.util.concurrent.ConcurrentHashMap

/**
 * Registry of guest class loaders, keyed by clone identity.
 *
 * `GuestRuntimes` registers a slot's loader when it boots the guest, and
 * [HackAppComponentFactory] consults this registry so a component instantiated
 * on a guest thread is resolved from the guest APK rather than the host.
 * Lookups return null for slots that have not booted yet.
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
