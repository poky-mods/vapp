package com.vapp.core.engine

import android.app.Activity
import android.content.Context
import android.util.Log
import com.vapp.core.ams.ActivitySlot
import com.vapp.core.pm.VPackageManagerService
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Engine bootstrap and process model.
 *
 * Install order matters and is enforced here:
 *  1. hidden-API exemption — without it every later reflection call fails;
 *  2. `ActivityThread` launch hook — so a stub launch can be rewritten to the
 *     guest activity before the framework acts on it;
 *  3. binder services — package and activity manager proxies;
 *  4. instrumentation — the last one, because it reads the state the others set.
 *
 * Each step is independent: a framework internal that moved must degrade one
 * capability, not take the engine down.
 *
 * The guest process pool (`:vp0` … `:vp3`) and its stub components are declared
 * in the library manifest; `tools/check_project.py` keeps that list and
 * [PROCESS_POOL_SIZE] in step.
 */
internal object Engine {

    private const val TAG = "VApp.Engine"

    /** How many guest process slots the manifest declares. */
    const val PROCESS_POOL_SIZE = 4

    private val bootstrapped = AtomicBoolean(false)

    @Volatile
    var hiddenApiAvailable: Boolean = false
        private set

    @Volatile
    var servicesRegistered: Boolean = false
        private set

    @Volatile
    var instrumentationInstalled: Boolean = false
        private set

    @Volatile
    var storageIsolated: Boolean = false
        private set

    @Volatile
    private var hostContext: Context? = null

    val context: Context?
        get() = hostContext

    /** Idempotent. Returns true when the engine is up. */
    fun install(context: Context): Boolean {
        if (!bootstrapped.compareAndSet(false, true)) return hiddenApiAvailable

        hostContext = context.applicationContext
        VClient.markMainProcess(context.packageName)

        hiddenApiAvailable = HiddenApi.install()
        if (!hiddenApiAvailable) {
            Log.w(TAG, "engine started degraded: hidden APIs unavailable")
        }

        servicesRegistered = installBinderServices(context)
        instrumentationInstalled = VInstrumentation.install(context)
        storageIsolated = StorageIsolation.install(context)

        Log.i(
            TAG,
            "engine installed (hiddenApi=$hiddenApiAvailable, services=$servicesRegistered, " +
                "instrumentation=$instrumentationInstalled, storage=$storageIsolated, " +
                "pool=$PROCESS_POOL_SIZE)",
        )
        return hiddenApiAvailable
    }

    private fun installBinderServices(context: Context): Boolean {
        // The launch hook must be in place before any stub can be started: it is
        // what turns a stub launch into the guest activity.
        val activityThread = ActivityThreadHook.install(context)
        val packageManager = PackageManagerHook.install(context)
        val activityManager = ActivityManagerHook.install(context)

        Log.i(
            TAG,
            "hooks: activityThread=$activityThread packageManager=$packageManager " +
                "activityManager=$activityManager",
        )
        return activityThread || packageManager || activityManager
    }

    // --- slot callbacks ----------------------------------------------------

    /**
     * Boot the guest environment reserved for [slot].
     *
     * Called from the stub on the main thread; `LoadedApkBuilder` requires that.
     * A null result means the guest cannot run in this slot at all, and the stub
     * reports it rather than showing an empty window.
     */
    fun runtimeForSlot(slot: ActivitySlot): GuestRuntime? {
        val host = hostContext ?: return null
        val guest = VPackageManagerService.find(host, slot.packageName, slot.userId) ?: return null
        return GuestRuntimes.getOrCreate(host, guest)
    }

    fun onStubActivityResume(activity: Activity) {
        Log.d(TAG, "${activity.javaClass.simpleName} resumed")
    }
}
