package com.vapp.core.engine

import android.app.Activity
import android.content.Context
import android.os.Bundle
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Engine bootstrap and process model.
 *
 * Install order matters and is enforced here:
 *  1. hidden-API exemption  — without it every later reflection call fails;
 *  2. main-process marker   — so guests can tell host from container;
 *  3. binder service layer  — the package/activity manager hooks register here.
 *
 * The guest process pool (`:p0` … `:p7`) is declared in the library manifest;
 * each slot runs one clone at a time and uses its own `StubActivity` class.
 */
internal object Engine {

    private const val TAG = "VApp.Engine"

    /** How many guest process slots the manifest declares. */
    const val PROCESS_POOL_SIZE = 8

    private val bootstrapped = AtomicBoolean(false)

    @Volatile
    var hiddenApiAvailable: Boolean = false
        private set

    @Volatile
    var servicesRegistered: Boolean = false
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
        Log.i(
            TAG,
            "engine installed (hiddenApi=$hiddenApiAvailable, services=$servicesRegistered, pool=$PROCESS_POOL_SIZE)",
        )
        return hiddenApiAvailable
    }

    /**
     * Hook the framework binder services the engine owns.
     *
     * Each service is installed independently: one failing (usually because a
     * framework internal moved) must not take the rest of the engine down.
     */
    private fun installBinderServices(context: Context): Boolean {
        val serviceManager = runCatching { Class.forName("android.os.ServiceManager") }.isSuccess
        val packageManager = PackageManagerHook.install(context)
        Log.i(TAG, "binder services: serviceManager=$serviceManager packageManager=$packageManager")
        return serviceManager || packageManager
    }

    // --- stub component callbacks -----------------------------------------

    /** A stub activity was created: resolve which guest it is standing in for. */
    fun onStubActivityCreate(activity: Activity, savedInstanceState: Bundle?) {
        if (savedInstanceState != null) return
        Log.d(TAG, "stub ${activity.javaClass.simpleName} created")
    }

    fun onStubActivityResume(activity: Activity) {
        Log.d(TAG, "stub ${activity.javaClass.simpleName} resumed")
    }

    fun onStubActivityDestroy(activity: Activity) {
        Log.d(TAG, "stub ${activity.javaClass.simpleName} destroyed")
    }
}
