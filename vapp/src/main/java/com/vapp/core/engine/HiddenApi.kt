package com.vapp.core.engine

import android.os.Build
import android.util.Log
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Hidden-API access bootstrap.
 *
 * The engine must reach framework internals (`ActivityThread`, `LoadedApk`,
 * `ContextImpl`, `VMRuntime`). On API 28+ those are blocklisted, and a host
 * targeting SDK 35 has no leniency: any reflective hit throws
 * `NoSuchMethodException` / `NoSuchFieldException` instead of returning a value.
 *
 * We therefore exempt the whole `L` namespace once, through `VMRuntime`'s own
 * interface, then restore the process-wide flags. Written in-house on purpose:
 * no `free_reflection` dependency.
 */
internal object HiddenApi {

    private const val TAG = "VApp.HiddenApi"

    @Volatile
    private var applied = false

    /** True once the exemption has been installed (always true below API 28). */
    val isApplied: Boolean
        get() = applied || Build.VERSION.SDK_INT < Build.VERSION_CODES.P

    /**
     * Install the exemption. Safe to call more than once; returns true when
     * hidden APIs are reachable afterwards.
     */
    fun install(): Boolean {
        if (applied) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            applied = true
            return true
        }

        val ok = runCatching { exemptAll() }.getOrElse { error ->
            Log.w(TAG, "hidden API exemption failed: ${error.message}")
            false
        }

        applied = true
        if (!ok) Log.w(TAG, "running without hidden API exemption; engine hooks may fail")
        return ok
    }

    private fun exemptAll(): Boolean {
        val vmRuntimeClass = Class.forName("dalvik.system.VMRuntime")
        val runtime = vmRuntimeClass.getDeclaredMethod("getRuntime").invoke(null)
        val setExemptions = vmRuntimeClass.getDeclaredMethod(
            "setHiddenApiExemptions",
            Array<String>::class.java,
        )

        // The flags field gates setHiddenApiExemptions; it is checked once, so
        // clearing it is enough and avoids relying on a specific boot state.
        clearHiddenApiFlags(runtime, vmRuntimeClass)

        // "L" is the meta-prefix: it exempts every signature in the runtime.
        setExemptions.isAccessible = true
        setExemptions.invoke(runtime, arrayOf("L"))
        return true
    }

    /**
     * Zero out `hiddenApiExemptions` / `hiddenApiPolicy` bookkeeping fields that
     * the runtime inspects before honouring `setHiddenApiExemptions`.
     */
    private fun clearHiddenApiFlags(runtime: Any, vmRuntimeClass: Class<*>) {
        for (fieldName in listOf("hiddenApiExemptions", "hiddenApiPolicy")) {
            // Plain try/catch rather than a lambda: `continue` is not allowed
            // inside a lambda body.
            val field: Field = try {
                vmRuntimeClass.getDeclaredField(fieldName)
            } catch (missing: NoSuchFieldException) {
                continue
            }
            field.isAccessible = true
            when (field.type) {
                Int::class.javaPrimitiveType -> field.setInt(runtime, -1)
                Array<String>::class.java -> field.set(runtime, emptyArray<String>())
                else -> Unit
            }
        }
    }

    /** Invoke a method that may be hidden, without surfacing reflection errors. */
    fun invokeQuietly(target: Any?, method: String, vararg args: Any?): Any? =
        runCatching {
            val found: Method = target!!.javaClass.methods.firstOrNull { it.name == method } ?: return@runCatching null
            found.isAccessible = true
            found.invoke(target, *args)
        }.getOrNull()

    /**
     * Set a field that may be hidden, without surfacing reflection errors.
     * Searches the whole class hierarchy because hidden fields are frequently
     * declared on a superclass. Returns true when the value was written.
     */
    fun setFieldQuietly(target: Any, name: String, value: Any?): Boolean {
        var type: Class<*>? = target.javaClass
        while (type != null) {
            val field: Field? = runCatching { type.getDeclaredField(name) }.getOrNull()
            if (field != null) {
                return runCatching {
                    field.isAccessible = true
                    field.set(target, value)
                    true
                }.getOrDefault(false)
            }
            type = type.superclass
        }
        return false
    }
}
