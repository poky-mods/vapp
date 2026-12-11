package com.vapp.core.engine

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.Resources
import android.os.Looper
import android.util.Log
import com.vapp.core.pm.GuestPackage
import com.vapp.core.pm.GuestResolver

/**
 * What the framework produced for one guest: a real `LoadedApk`, the `Resources`
 * it built, and the guest `Application` it instantiated.
 */
internal class GuestLoadedApk(
    /** The `android.app.LoadedApk` instance, kept as `Any` on purpose. */
    val instance: Any,
    val resources: Resources?,
    val application: Application?,
)

/**
 * Builds a real `android.app.LoadedApk` for a guest and lets the framework do the
 * rest.
 *
 * This replaces an earlier attempt that created the guest `Activity` by hand and
 * called the hidden `Activity.attach(...)` with a hand-built argument list. That
 * approach can never be correct: the framework's own launch path owns window
 * tokens, task records, themes and lifecycle, and anything reconstructing it
 * from the outside only produces a window that is not part of a task.
 *
 * Going through `ActivityThread.getPackageInfoNoCheck` instead means the system
 * builds the `LoadedApk` with its own code, and — once the fields below are
 * pointed at the guest — the *framework* launches guest activities for real.
 *
 * The sequence and why each step is in this order:
 *  1. `getPackageInfoNoCheck` — framework-constructed `LoadedApk`.
 *  2. patch its fields — before anything reads them; `mResources` and
 *     `mApplication` must be null so they are built lazily *from the guest*.
 *  3. `getResources()` — builds an `AssetManager2`-backed `Resources` whose
 *     theme/asset lookup is guest-consistent. Doing this before the guest
 *     `AppComponentFactory` runs matters: apps with native integrity checks read
 *     their own resources during static init.
 *  4. register in `mPackages` — any framework lookup by package name (including
 *     the guest's own `Class.forName` chain) must resolve to this `LoadedApk`
 *     *before* the guest `Application` is created.
 *  5. patch `mBoundApplication` — identity, see [BoundApplicationPatch].
 *  6. `makeApplication` — the framework instantiates the manifest's
 *     `Application` class with the guest loader and a guest-configured context.
 *
 * Must run on the main thread: steps 1, 5 and 6 all touch process-global
 * `ActivityThread` state.
 */
internal object LoadedApkBuilder {

    private const val TAG = "VApp.LoadedApk"

    /** `ApplicationInfo.PRIVATE_FLAG_ISOLATED_SPLIT_LOADING` (1 shl 15). */
    private const val PRIVATE_FLAG_ISOLATED_SPLIT_LOADING = 1 shl 15

    fun build(host: Context, guest: GuestPackage, loader: ClassLoader): GuestLoadedApk? {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Log.w(TAG, "build() must run on the main thread for ${guest.packageName}")
            return null
        }

        val activityThread = Reflect.activityThread() ?: run {
            Log.w(TAG, "ActivityThread.currentActivityThread() unavailable")
            return null
        }

        val appInfo = GuestResolver.applicationInfo(host, guest, 0) ?: run {
            Log.w(TAG, "no ApplicationInfo for ${guest.packageName}")
            return null
        }

        val compatClass = Reflect.forName("android.content.res.CompatibilityInfo")
        val defaultCompat = compatClass?.let { Reflect.staticGet(it, "DEFAULT_COMPATIBILITY_INFO") }

        val loadedApk = createLoadedApk(activityThread, appInfo, defaultCompat, guest) ?: return null

        patchLoadedApk(loadedApk, guest, appInfo, loader)
        val resources = resolveResources(loadedApk, host, appInfo, guest)
        register(activityThread, guest, loadedApk)
        BoundApplicationPatch.apply(activityThread, loadedApk, appInfo, guest)

        val application = makeApplication(activityThread, loadedApk, host, guest)

        Log.i(
            TAG,
            "LoadedApk ready for ${guest.packageName}#${guest.userId} " +
                "(resources=${resources != null}, application=${application?.javaClass?.name ?: "none"})",
        )
        return GuestLoadedApk(loadedApk, resources, application)
    }

    /**
     * Hand `getPackageInfoNoCheck` a *base-only* copy of the info.
     *
     * Without this, `LoadedApk`'s constructor builds a `SplitDependencyLoader`
     * for the full split set and then we immediately replace `mApplicationInfo`
     * with a differently-shaped one — the loader and the info then disagree about
     * which splits exist. Apps that genuinely use `isolatedSplits` keep their
     * split metadata, because for those the loader *is* the point.
     */
    private fun createLoadedApk(
        activityThread: Any,
        appInfo: ApplicationInfo,
        defaultCompat: Any?,
        guest: GuestPackage,
    ): Any? {
        val threadClass = activityThread.javaClass
        val getInfoNoCheck = Reflect.method(threadClass, "getPackageInfoNoCheck", ApplicationInfo::class.java)
            ?: Reflect.methodByName(threadClass, "getPackageInfoNoCheck", 2)
            ?: run {
                Log.w(TAG, "ActivityThread.getPackageInfoNoCheck not found")
                return null
            }

        val isolatedSplits = runCatching {
            ((Reflect.get(appInfo, "privateFlags") as? Int) ?: 0) and PRIVATE_FLAG_ISOLATED_SPLIT_LOADING != 0
        }.getOrDefault(false)

        val baseOnly = ApplicationInfo(appInfo).apply {
            // The guest's own factory is installed by VInstrumentation once the
            // app is running; leaving it here makes LoadedApk try to instantiate
            // it before resources exist.
            appComponentFactory = null
            if (!isolatedSplits) {
                splitSourceDirs = null
                splitPublicSourceDirs = null
                splitNames = null
                runCatching {
                    val flags = (Reflect.get(this, "privateFlags") as? Int) ?: 0
                    Reflect.set(this, "privateFlags", flags and PRIVATE_FLAG_ISOLATED_SPLIT_LOADING.inv())
                    Reflect.set(this, "splitDependencies", null)
                }
            }
        }

        val args = if (getInfoNoCheck.parameterCount >= 2) {
            arrayOf<Any?>(baseOnly, defaultCompat)
        } else {
            arrayOf<Any?>(baseOnly)
        }

        val loaded = Reflect.invoke(null, getInfoNoCheck, *args)
        if (loaded == null) Log.w(TAG, "getPackageInfoNoCheck returned null for ${guest.packageName}")
        return loaded
    }

    /**
     * Point every field the framework reads at the guest.
     *
     * `mResources` and `mApplication` are cleared last and deliberately: a
     * `LoadedApk` that still holds the host's instances would hand the guest the
     * host's theme and package name.
     */
    private fun patchLoadedApk(loadedApk: Any, guest: GuestPackage, appInfo: ApplicationInfo, loader: ClassLoader) {
        Reflect.set(loadedApk, "mApplicationInfo", appInfo)
        Reflect.set(loadedApk, "mPackageName", guest.packageName)
        Reflect.set(loadedApk, "mAppDir", appInfo.sourceDir)
        Reflect.set(loadedApk, "mResDir", appInfo.sourceDir)

        if (guest.splitDirs.isNotEmpty()) {
            val splitPaths = guest.splitDirs.toTypedArray()
            Reflect.set(loadedApk, "mSplitAppDirs", splitPaths)
            Reflect.set(loadedApk, "mSplitResDirs", splitPaths)
            Reflect.set(loadedApk, "mSplitNames", appInfo.splitNames)
        }

        Reflect.set(loadedApk, "mLibDir", appInfo.nativeLibraryDir)
        Reflect.set(loadedApk, "mDataDir", guest.dataDir)
        Reflect.set(loadedApk, "mDataDirFile", java.io.File(guest.dataDir))

        Reflect.set(loadedApk, "mClassLoader", loader)
        Reflect.set(loadedApk, "mDefaultClassLoader", loader)
        Reflect.set(loadedApk, "mBaseClassLoader", hostBootClassLoader())

        Reflect.set(loadedApk, "mResources", null)
        Reflect.set(loadedApk, "mApplication", null)
        Reflect.set(loadedApk, "mSecurityViolation", false)
        Reflect.set(loadedApk, "mIncludeCode", true)
        // The guest is not an installed package, so it must not try to register
        // itself with the host's PackageManager.
        Reflect.set(loadedApk, "mRegisterPackage", false)
    }

    /**
     * Let the framework build the `Resources` from the patched `LoadedApk`.
     *
     * Preferred over constructing `Resources` by hand because the framework sets
     * up `AssetManager2` + the theme overlay path consistently. The fallbacks
     * exist for large split sets where the asset manager rejects one split.
     */
    private fun resolveResources(
        loadedApk: Any,
        host: Context,
        appInfo: ApplicationInfo,
        guest: GuestPackage,
    ): Resources? {
        val getResources = Reflect.methodByName(loadedApk.javaClass, "getResources", 0)

        Reflect.invoke(loadedApk, getResources)?.let { return it as? Resources }

        if (guest.splitDirs.size > 4) {
            Reflect.set(loadedApk, "mSplitResDirs", null)
            Reflect.invoke(loadedApk, getResources)?.let { return it as? Resources }
        }

        return runCatching { host.packageManager.getResourcesForApplication(appInfo) }
            .onFailure { Log.w(TAG, "no resources for ${guest.packageName}", it) }
            .getOrNull()
    }

    /**
     * Register the guest `LoadedApk` under the guest package name.
     *
     * Removal first: `getPackageInfoNoCheck` caches by package name, so a stale
     * entry from a previous slot would otherwise be handed back.
     */
    @Suppress("UNCHECKED_CAST")
    private fun register(activityThread: Any, guest: GuestPackage, loadedApk: Any) {
        val packages = Reflect.get(activityThread, "mPackages") as? MutableMap<String, Any?>
        val resourcePackages = Reflect.get(activityThread, "mResourcePackages") as? MutableMap<String, Any?>

        packages?.remove(guest.packageName)
        resourcePackages?.remove(guest.packageName)

        val reference = runCatching { java.lang.ref.WeakReference(loadedApk) }.getOrDefault(null)
        packages?.put(guest.packageName, reference)
        resourcePackages?.put(guest.packageName, reference)
    }

    /**
     * Instantiate the guest `Application` through the framework.
     *
     * `makeApplicationInner` is the current name; `makeApplication` is the older
     * public one. Both do the same work: resolve the class from the guest loader,
     * build a context configured from the `LoadedApk` we just patched, and attach
     * it. That context is what makes the guest's `getFilesDir()` point into its
     * own slot without any wrapper — a much stronger guarantee than rewriting
     * paths afterwards.
     */
    private fun makeApplication(
        activityThread: Any,
        loadedApk: Any,
        host: Context,
        guest: GuestPackage,
    ): Application? {
        val loadedApkClass = loadedApk.javaClass
        val makeApp = Reflect.method(
            loadedApkClass,
            "makeApplicationInner",
            Boolean::class.javaPrimitiveType!!,
            android.app.Instrumentation::class.java,
        ) ?: Reflect.method(
            loadedApkClass,
            "makeApplication",
            Boolean::class.javaPrimitiveType!!,
            android.app.Instrumentation::class.java,
        ) ?: run {
            Log.w(TAG, "makeApplication not found")
            return null
        }

        val application = runCatching {
            Reflect.invoke(loadedApk, makeApp, false, null) as? Application
        }.getOrElse {
            Log.w(TAG, "makeApplication failed for ${guest.packageName}", it)
            return null
        } ?: return null

        Reflect.set(activityThread, "mInitialApplication", application)

        val instrumentation = Reflect.get(activityThread, "mInstrumentation") as? android.app.Instrumentation
        runCatching {
            if (instrumentation != null) {
                instrumentation.callApplicationOnCreate(application)
            } else {
                application.onCreate()
            }
        }.onFailure {
            // A guest that throws in Application.onCreate has failed to start,
            // but killing the whole process would take unrelated clones with it.
            Log.w(TAG, "guest Application.onCreate failed for ${guest.packageName}", it)
        }

        return application
    }

    private fun hostBootClassLoader(): ClassLoader? =
        Reflect.forName("java.lang.Object")?.classLoader ?: ClassLoader.getSystemClassLoader()
}
