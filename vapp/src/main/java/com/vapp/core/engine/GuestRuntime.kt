package com.vapp.core.engine

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.util.Log
import com.vapp.core.pm.GuestDirs
import com.vapp.core.pm.GuestPackage
import dalvik.system.DexClassLoader
import java.util.concurrent.ConcurrentHashMap

/**
 * Everything one clone needs to look like an installed app: its class loader, its
 * `LoadedApk`, its resources, its context and its `Application`.
 *
 * [loadedApk] is the important one. With a real `LoadedApk` registered in
 * `ActivityThread.mPackages`, the framework itself launches guest activities —
 * correct window token, task, theme and lifecycle, for free. Everything else here
 * is either an input to building it or a fallback for when it cannot be built.
 *
 * Built lazily on first use and cached per slot, because building a loader for a
 * large APK is expensive and a guest expects the *same* `Application` for its
 * whole lifetime.
 */
internal class GuestRuntime(
    val guest: GuestPackage,
    val identity: VClient.Identity,
    val classLoader: ClassLoader,
    val resources: Resources,
    val context: Context,
    val application: Application?,
    /** The framework's `android.app.LoadedApk`, or null on the degraded path. */
    val loadedApk: Any?,
) {
    val key: String get() = GuestPackage.keyOf(guest.packageName, guest.userId)

    /** True when the framework, not the fallback wrapper, is driving this guest. */
    val isFrameworkBacked: Boolean get() = loadedApk != null

    fun describe(): String = buildString {
        append(guest.packageName).append('#').append(guest.userId)
        append(" framework=").append(isFrameworkBacked)
        append(" app=").append(application?.javaClass?.name ?: "none")
        append(" dex=").append(guest.splitDirs.size + 1).append(" apk(s)")
    }
}

internal object GuestRuntimes {

    private const val TAG = "VApp.GuestRuntime"

    private val runtimes = ConcurrentHashMap<String, GuestRuntime>()
    private val lock = Any()

    fun getOrCreate(host: Context, guest: GuestPackage): GuestRuntime? {
        val key = GuestPackage.keyOf(guest.packageName, guest.userId)
        runtimes[key]?.let { return it }

        synchronized(lock) {
            runtimes[key]?.let { return it }
            val runtime = build(host, guest) ?: return null
            runtimes[key] = runtime
            GuestClassLoader.register(runtime.identity, runtime.classLoader)
            return runtime
        }
    }

    fun get(guest: GuestPackage): GuestRuntime? =
        runtimes[GuestPackage.keyOf(guest.packageName, guest.userId)]

    /** The runtime for a package, whatever its clone slot is. */
    fun findByPackage(packageName: String): GuestRuntime? =
        runtimes.values.firstOrNull { it.guest.packageName == packageName }

    fun all(): List<GuestRuntime> = runtimes.values.toList()

    /** Drop a runtime when its last slot goes away. */
    fun release(guest: GuestPackage) {
        val key = GuestPackage.keyOf(guest.packageName, guest.userId)
        synchronized(lock) {
            runtimes.remove(key)?.let { GuestClassLoader.unregister(it.identity) }
        }
    }

    fun clear() {
        synchronized(lock) {
            runtimes.values.forEach { GuestClassLoader.unregister(it.identity) }
            runtimes.clear()
        }
    }

    private fun build(host: Context, guest: GuestPackage): GuestRuntime? {
        GuestDirs.ensure(guest)

        val loader = createLoader(guest, host.classLoader) ?: run {
            Log.w(TAG, "no class loader for ${guest.packageName}")
            return null
        }

        val identity = VClient.Identity(guest.packageName, guest.userId, guest.packageName)

        // Preferred path: let the framework build the LoadedApk and the Application.
        // When that works, the guest's own Activities are launched by the system.
        val framework = runCatching { LoadedApkBuilder.build(host, guest, loader) }
            .onFailure { Log.w(TAG, "LoadedApk bootstrap failed for ${guest.packageName}", it) }
            .getOrNull()

        val resources = framework?.resources ?: GuestResources.build(host, guest) ?: run {
            Log.w(TAG, "no guest resources for ${guest.packageName}")
            return null
        }

        // The guest's context comes from the framework when possible: it points
        // at the slot's data dir by construction, so no path rewriting is needed.
        val context = framework?.application?.baseContext
            ?: VContext(host, guest, loader, resources)

        val application = framework?.application ?: createApplication(context, guest, loader)

        val runtime = GuestRuntime(
            guest = guest,
            identity = identity,
            classLoader = loader,
            resources = resources,
            context = context,
            application = application,
            loadedApk = framework?.instance,
        )

        Log.i(TAG, "runtime ready: ${runtime.describe()}")
        return runtime
    }

    /**
     * Degraded path only: a guest `Application` built by hand.
     *
     * Used when the framework refuses to produce a `LoadedApk` (for example a ROM
     * that removed `getPackageInfoNoCheck`). The guest can still run, but its
     * activities cannot be launched by the framework.
     */
    private fun createApplication(
        context: Context,
        guest: GuestPackage,
        loader: ClassLoader,
    ): Application? {
        val className = guest.applicationClass ?: return null
        return runCatching {
            val clazz = Class.forName(className, true, loader)
            val application = clazz.getDeclaredConstructor().newInstance() as Application

            Reflect.method(
                ContextWrapper::class.java,
                "attachBaseContext",
                Context::class.java,
            )?.invoke(application, context)

            application.onCreate()
            application
        }.onFailure {
            Log.w(TAG, "guest application $className failed to start", it)
        }.getOrNull()
    }

    /**
     * minSdk is 26, so the platform ignores `optimizedDirectory` and always uses
     * its own oat directory — passing null is the supported form.
     *
     * [GuestPackage.dexPath] puts the base APK first and every split after it,
     * which is the order the framework uses for an installed app.
     */
    private fun createLoader(guest: GuestPackage, parent: ClassLoader): DexClassLoader? =
        runCatching {
            DexClassLoader(guest.dexPath, null, guest.nativeLibraryDir, parent)
        }.getOrElse {
            Log.w(TAG, "DexClassLoader failed for ${guest.dexPath}", it)
            null
        }
}
