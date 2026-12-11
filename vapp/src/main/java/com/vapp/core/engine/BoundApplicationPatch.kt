package com.vapp.core.engine

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import com.vapp.core.pm.GuestPackage

/**
 * Makes the *process* report the guest's identity instead of the container's.
 *
 * `ActivityThread.mBoundApplication` is what the framework consults for
 * `currentPackageName()`, `currentProcessName()`, and `Application.getProcessName()`.
 * Guest code — SDKs, analytics, licence checks — reads all three and behaves
 * differently (or refuses to start) when they disagree with the package it was
 * loaded as. Rewriting `mBoundApplication` is what makes them agree.
 *
 * `/proc/self/cmdline` is rewritten too via `Process.setArgV0`, because some
 * native startup code reads the process name directly from procfs rather than
 * from `ActivityThread`.
 *
 * Must run on the main thread, before the guest `Application` is created.
 */
internal object BoundApplicationPatch {

    private const val TAG = "VApp.Identity"

    fun apply(activityThread: Any, loadedApk: Any, appInfo: ApplicationInfo, guest: GuestPackage): Boolean {
        val processName = appInfo.processName?.takeIf { it.isNotBlank() } ?: guest.packageName

        val boundApplication = Reflect.get(activityThread, "mBoundApplication")
        val boundPatched = if (boundApplication == null) {
            false
        } else {
            val appInfoSet = Reflect.set(boundApplication, "appInfo", appInfo)
            val processSet = Reflect.set(boundApplication, "processName", processName)
            // `info` holds the LoadedApk; a mismatch sends the framework back to
            // the host's package on the next activity start.
            val infoSet = Reflect.set(boundApplication, "info", loadedApk)
            appInfoSet || processSet || infoSet
        }

        val argV0 = setProcessName(processName)

        Log.i(
            TAG,
            "identity -> pkg=${guest.packageName} proc=$processName " +
                "(boundApplication=${boundApplication != null}, patched=$boundPatched, argV0=$argV0)",
        )
        return boundPatched || argV0
    }

    /**
     * `android.os.Process.setArgV0`, not `java.lang.Process`.
     *
     * Kept non-fatal: it needs no permission to our own process on normal
     * builds, but a hardened ROM can refuse it, and a wrong process name is a
     * nuisance rather than a reason to abandon the launch.
     */
    private fun setProcessName(name: String): Boolean {
        val processClass = Reflect.forName("android.os.Process") ?: return false
        val setArgV0 = Reflect.method(processClass, "setArgV0", String::class.java) ?: return false
        return runCatching {
            setArgV0.invoke(null, name)
            true
        }.getOrDefault(false)
    }

    /** The identity the current process is presenting, for diagnostics. */
    fun describe(context: Context): String {
        val thread = Reflect.activityThread()
        val pkg = Reflect.invoke(thread, Reflect.method(thread?.javaClass ?: return "no thread", "currentPackageName"))
        val proc = Reflect.invoke(thread, Reflect.method(thread.javaClass, "currentProcessName"))
        return "host=${context.packageName} currentPackage=$pkg currentProcess=$proc"
    }
}
