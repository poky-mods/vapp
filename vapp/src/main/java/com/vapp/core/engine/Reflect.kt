package com.vapp.core.engine

import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Minimal reflection helper for the engine hooks.
 *
 * Everything the engine touches in the framework is reached through this class,
 * so the hidden surface stays in one place and a framework change breaks a
 * single file instead of the whole subsystem. All lookups are null-safe: the
 * caller decides whether a missing member is fatal or merely degraded.
 */
internal object Reflect {

    /** Walk up the hierarchy to find [name] and make it accessible. */
    fun field(clazz: Class<*>, name: String): Field? {
        var current: Class<*>? = clazz
        while (current != null) {
            try {
                return current.getDeclaredField(name).also { it.isAccessible = true }
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return null
    }

    /**
     * Walk up the hierarchy for [name] with the exact [params].
     *
     * The hierarchy walk matters: most framework members the engine needs are
     * declared on a superclass (`Activity.mResources`, `LoadedApk.mClassLoader`),
     * and `getDeclaredMethod` alone would miss every one of them.
     */
    fun method(clazz: Class<*>, name: String, vararg params: Class<*>): Method? {
        var current: Class<*>? = clazz
        while (current != null) {
            try {
                return current.getDeclaredMethod(name, *params).also { it.isAccessible = true }
            } catch (_: NoSuchMethodException) {
                current = current.superclass
            }
        }
        return null
    }

    /**
     * Find a method by name and arity only.
     *
     * Needed where the parameter types are framework classes the engine has no
     * compile-time reference to (the `LoadedApk`/`ActivityClientRecord` surface),
     * or where the signature gained parameters between API levels.
     */
    fun methodByName(clazz: Class<*>, name: String, argCount: Int? = null): Method? {
        var current: Class<*>? = clazz
        while (current != null) {
            val match = current.declaredMethods.firstOrNull {
                it.name == name && (argCount == null || it.parameterTypes.size == argCount)
            }
            if (match != null) {
                match.isAccessible = true
                return match
            }
            current = current.superclass
        }
        return null
    }

    /** `ActivityThread.currentActivityThread()` — the per-process app singleton. */
    fun activityThread(): Any? {
        val clazz = forName("android.app.ActivityThread") ?: return null
        val current = method(clazz, "currentActivityThread") ?: return null
        return runCatching { current.invoke(null) }.getOrNull()
    }

    fun forName(name: String): Class<*>? = try {
        Class.forName(name)
    } catch (_: Throwable) {
        null
    }

    fun get(target: Any, name: String): Any? {
        val f = field(target.javaClass, name) ?: return null
        return runCatching { f.get(target) }.getOrNull()
    }

    fun set(target: Any?, name: String, value: Any?): Boolean {
        if (target == null) return false
        val f = field(target.javaClass, name) ?: return false
        return runCatching {
            f.set(target, value)
            true
        }.getOrDefault(false)
    }

    fun staticGet(clazz: Class<*>, name: String): Any? {
        val f = field(clazz, name) ?: return null
        return runCatching { f.get(null) }.getOrNull()
    }

    /**
     * Set a static field.
     *
     * Used for `libcore.io.Libcore.os`, which is declared `static final`. ART
     * permits replacing a static final *reference* by reflection (it is not a
     * compile-time constant inlined into callers); if a ROM refuses, this
     * returns false and the caller degrades.
     */
    fun setStaticField(clazz: Class<*>, name: String, value: Any?): Boolean {
        val f = field(clazz, name) ?: return false
        return runCatching {
            f.set(null, value)
            true
        }.getOrDefault(false)
    }

    fun invoke(target: Any?, method: Method?, vararg args: Any?): Any? {
        if (method == null) return null
        return runCatching {
            method.isAccessible = true
            method.invoke(target, *args)
        }.getOrNull()
    }

    fun newInstance(clazz: Class<*>): Any? = runCatching {
        clazz.getDeclaredConstructor().also { it.isAccessible = true }.newInstance()
    }.getOrNull()
}
