package com.vapp.core.engine

import android.content.Context
import android.content.Intent
import android.util.Log
import com.vapp.core.ams.VActivityManagerService
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Replaces `IActivityManager` with a proxy so guest `startActivity` calls are
 * rewritten to a legal stub launch.
 *
 * Only threads carrying a guest identity are rewritten, and only when the intent
 * actually targets a cloned package — the host's own launches pass straight
 * through, which keeps the shell working even if this hook misbehaves.
 */
internal object ActivityManagerHook {

    private const val TAG = "VApp.AmHook"

    @Volatile
    var installed: Boolean = false
        private set

    private const val ACTIVITY_MANAGER = "android.app.ActivityManager"
    private const val IACTIVITY_MANAGER = "android.app.IActivityManager"
    private const val SINGLETON_FIELD = "IActivityManagerSingleton"
    private const val INSTANCE_FIELD = "mInstance"

    fun install(context: Context): Boolean {
        if (installed) return true

        val amClass = Reflect.forName(ACTIVITY_MANAGER) ?: return false
        val iface = Reflect.forName(IACTIVITY_MANAGER) ?: return false

        val current = currentManager(amClass) ?: return false
        val singleton = Reflect.field(amClass, SINGLETON_FIELD)?.let { runCatching { it.get(null) }.getOrNull() }
            ?: return false

        val appContext = context.applicationContext
        val proxy = Proxy.newProxyInstance(iface.classLoader, arrayOf(iface)) { _, method, args ->
            invoke(appContext, current, method, args)
        }

        return runCatching {
            Reflect.field(singleton.javaClass, INSTANCE_FIELD)?.set(singleton, proxy)
            installed = true
            Log.i(TAG, "IActivityManager proxy installed")
            true
        }.getOrElse {
            Log.w(TAG, "could not install IActivityManager proxy", it)
            false
        }
    }

    /** `ActivityManager.getService()` on API 26+; the singleton as a fallback. */
    private fun currentManager(amClass: Class<*>): Any? {
        Reflect.method(amClass, "getService")?.let { getService ->
            runCatching { getService.invoke(null) }.getOrNull()?.let { return it }
        }
        val singleton = Reflect.field(amClass, SINGLETON_FIELD)?.let { runCatching { it.get(null) }.getOrNull() }
            ?: return null
        return Reflect.method(singleton.javaClass, "get")?.let { runCatching { it.invoke(singleton) }.getOrNull() }
    }

    private fun invoke(context: Context, delegate: Any, method: Method, args: Array<out Any?>?): Any? {
        when (method.name) {
            "equals" -> return delegate === args?.firstOrNull()
            "hashCode" -> return System.identityHashCode(delegate)
            "toString" -> return "VApp\$ActivityManagerProxy"
        }

        // Host launches must never be rewritten.
        if (!VClient.isGuest) return proceed(delegate, method, args)

        return when (method.name) {
            "startActivity", "startActivityAsUser", "startActivityAndWait",
            "startActivityWithConfig", "startActivityAsCaller",
            -> remap(context, delegate, method, args)

            else -> proceed(delegate, method, args)
        }
    }

    /**
     * Find the intent among the binder arguments, remap it if it names a cloned
     * package, and forward. The argument list differs per API level, so it is
     * scanned by type instead of position.
     */
    private fun remap(context: Context, delegate: Any, method: Method, args: Array<out Any?>?): Any? {
        if (args == null) return proceed(delegate, method, null)

        val intent = args.firstOrNull { it is Intent } as? Intent
            ?: return proceed(delegate, method, args)

        val caller = args.firstOrNull { it is String } as? String
        val replacement = runCatching {
            VActivityManagerService.remapForHost(context, intent, caller)
        }.getOrElse {
            Log.w(TAG, "remap failed, forwarding original intent", it)
            null
        } ?: return proceed(delegate, method, args)

        // Copy into a mutable array: the binder may still hold the original.
        val forwarded: Array<Any?> = Array(args.size) { args[it] }
        for (index in forwarded.indices) {
            if (forwarded[index] is Intent) forwarded[index] = replacement
        }
        Log.i(TAG, "${method.name} rewritten to ${replacement.component}")
        return proceed(delegate, method, forwarded)
    }

    private fun proceed(delegate: Any, method: Method, args: Array<out Any?>?): Any? = try {
        method.invoke(delegate, *(args ?: emptyArray()))
    } catch (e: InvocationTargetException) {
        throw e.targetException ?: e
    }
}
