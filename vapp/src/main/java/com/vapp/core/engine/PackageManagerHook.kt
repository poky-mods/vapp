package com.vapp.core.engine

import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.vapp.core.pm.GuestPackage
import com.vapp.core.pm.GuestResolver
import com.vapp.core.pm.VPackageManagerService
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Replaces the per-process `IPackageManager` binder with a dynamic proxy.
 *
 * Inside a guest process every `getPackageInfo` / `getApplicationInfo` must
 * resolve to the *guest* manifest while the host keeps seeing its own packages,
 * so unknown calls are delegated untouched: an unsupported call degrades to
 * stock behaviour instead of throwing.
 */
internal object PackageManagerHook {

    private const val TAG = "VApp.PmHook"

    private const val ACTIVITY_THREAD = "android.app.ActivityThread"
    private const val IPACKAGE_MANAGER = "android.content.pm.IPackageManager"
    private const val FIELD = "sPackageManager"

    @Volatile
    var installed: Boolean = false
        private set

    fun install(context: Context): Boolean {
        if (installed) return true

        val threadClass = Reflect.forName(ACTIVITY_THREAD) ?: return false
        val iface = Reflect.forName(IPACKAGE_MANAGER) ?: return false
        val field = Reflect.field(threadClass, FIELD) ?: return false
        val delegate = runCatching { field.get(null) }.getOrNull() ?: return false

        val appContext = context.applicationContext
        val proxy = Proxy.newProxyInstance(iface.classLoader, arrayOf(iface)) { _, method, args ->
            invoke(appContext, delegate, method, args)
        }

        return runCatching {
            field.set(null, proxy)
            installed = true
            Log.i(TAG, "IPackageManager proxy installed")
            true
        }.getOrElse {
            Log.w(TAG, "could not install IPackageManager proxy", it)
            false
        }
    }

    private fun invoke(context: Context, delegate: Any, method: Method, args: Array<out Any?>?): Any? {
        when (method.name) {
            "equals" -> return delegate === args?.firstOrNull()
            "hashCode" -> return System.identityHashCode(delegate)
            "toString" -> return "VApp\$PackageManagerProxy"
        }

        // Host threads carry no guest identity: nothing to rewrite.
        val guest = VClient.current ?: return proceed(delegate, method, args)
        val slot = VPackageManagerService.find(context, guest.packageName, guest.userId)
            ?: return proceed(delegate, method, args)

        return try {
            when (method.name) {
                "getPackageInfo" -> GuestResolver.packageInfo(context, slot, args.intAt(1))

                "getApplicationInfo" -> GuestResolver.applicationInfo(context, slot, args.intAt(1))

                "getActivityInfo" -> activityInfo(context, slot, args, args.intAt(1))

                "getPackageUid" -> android.os.Process.myUid()
                "getPackageGids" -> intArrayOf()

                else -> null
            } ?: proceed(delegate, method, args)
        } catch (t: Throwable) {
            Log.w(TAG, "guest resolve failed for ${method.name}, delegating", t)
            proceed(delegate, method, args)
        }
    }

    private fun activityInfo(
        context: Context,
        slot: GuestPackage,
        args: Array<out Any?>?,
        flags: Int,
    ): Any? {
        val name = args?.getOrNull(0) as? ComponentName ?: return null
        val info = GuestResolver.packageInfo(context, slot, flags) ?: return null
        return info.activities?.firstOrNull { it.name == name.className && it.enabled }
    }

    /** Binder arguments are positional and vary by API; read defensively. */
    private fun Array<out Any?>?.intAt(index: Int): Int = (this?.getOrNull(index) as? Int) ?: 0

    /** Delegate one binder call, unwrapping the reflective wrapper. */
    private fun proceed(delegate: Any, method: Method, args: Array<out Any?>?): Any? = try {
        method.invoke(delegate, *(args ?: emptyArray()))
    } catch (e: InvocationTargetException) {
        // Callers expect the binder's own exception type, not the wrapper.
        throw e.targetException ?: e
    }
}
