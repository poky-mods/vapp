package com.vapp.core.engine

import android.content.Context
import android.util.Log
import com.vapp.core.pm.VPaths
import com.vapp.core.policy.StoragePathPolicy
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Keeps each clone's view of shared storage separate.
 *
 * Redirecting `Context.getExternalFilesDir` is not enough: a guest that builds a
 * path by hand — `/sdcard/Game/save.dat`, which is extremely common — reaches the
 * real filesystem directly. Two clones would then share save files.
 *
 * The lever that covers those calls is `libcore.io.Libcore.os`, the single bridge
 * every `java.io`/`File` path operation funnels through. Proxying it means a path
 * is rewritten once, at the syscall boundary, no matter which API produced it.
 *
 * Rewriting happens only on guest threads ([VClient.isGuest]) and only for paths
 * that are genuinely external — see [StoragePathPolicy] for why that distinction
 * is not a simple `contains`.
 */
internal object StorageIsolation {

    private const val TAG = "VApp.Storage"

    @Volatile
    var installed: Boolean = false
        private set

    /**
     * `Os` methods whose first path argument is rewritten.
     *
     * Deliberately a whitelist: proxying every method would mean rewriting
     * arguments of calls whose semantics are not about a single path (for
     * example socket addresses), and a wrong rewrite there is much worse than a
     * missed one.
     */
    private val PATH_METHODS = setOf(
        "access", "chmod", "chown", "lchown", "link", "lstat", "mkdir", "open",
        "readlink", "realpath", "remove", "rename", "stat", "statvfs", "symlink",
        "unlink", "utimes", "list", "lstat64", "stat64",
    )

    fun install(context: Context): Boolean {
        if (installed) return true

        val libcore = Reflect.forName("libcore.io.Libcore") ?: return false
        val current = Reflect.staticGet(libcore, "os") ?: return false

        val osInterface = Reflect.forName("libcore.io.Os")
            ?: current.javaClass.interfaces.firstOrNull { it.name == "libcore.io.Os" }
            ?: return false

        val appContext = context.applicationContext
        val proxy = Proxy.newProxyInstance(osInterface.classLoader, arrayOf(osInterface)) { _, method, args ->
            handle(appContext, current, method, args)
        }

        val ok = Reflect.setStaticField(libcore, "os", proxy)
        installed = ok
        if (ok) {
            Log.i(TAG, "libcore.os proxy installed (external storage is per-slot)")
        } else {
            Log.w(TAG, "libcore.os is not replaceable on this ROM; storage is not isolated")
        }
        return ok
    }

    private fun handle(context: Context, delegate: Any, method: Method, args: Array<out Any?>?): Any? {
        when (method.name) {
            "equals" -> return delegate === args?.firstOrNull()
            "hashCode" -> return System.identityHashCode(delegate)
            "toString" -> return "VApp\$OsProxy"
        }

        if (!VClient.isGuest || method.name !in PATH_METHODS) {
            return proceed(delegate, method, args)
        }

        val root = sandboxRoot(context) ?: return proceed(delegate, method, args)
        if (args.isNullOrEmpty()) return proceed(delegate, method, args)

        var rewritten: Array<Any?>? = null
        for (index in args.indices) {
            val value = args[index] as? String ?: continue
            val mapped = StoragePathPolicy.toSandbox(value, root)
            if (mapped == value) continue
            if (rewritten == null) rewritten = Array(args.size) { args[it] }
            rewritten[index] = mapped
        }

        return proceed(delegate, method, rewritten ?: args)
    }

    /**
     * The slot's external sandbox root: `<data>/<user>/<pkg>/external`.
     *
     * Null when no guest is running on this thread, which is what makes host code
     * (the app grid, the installer) see the real filesystem.
     */
    private fun sandboxRoot(context: Context): String? {
        val identity = VClient.current ?: return null
        return runCatching {
            File(VPaths.dataDir(context, identity.userId, identity.packageName), "external")
                .apply { mkdirs() }
                .absolutePath
        }.getOrNull()
    }

    private fun proceed(delegate: Any, method: Method, args: Array<out Any?>?): Any? = try {
        method.invoke(delegate, *(args ?: emptyArray()))
    } catch (e: InvocationTargetException) {
        throw e.targetException ?: e
    }
}
