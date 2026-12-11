package com.vapp.core.engine

import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Minimal reflection helper for the engine hooks.
 *
 * Everything the engine touches in the framework is reached through this class
 * so the hidden surface stays in one place, and so a framework change breaks a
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

    fun method(clazz: Class<*>, name: String, vararg params: Class<*>): Method? = try {
        clazz.getDeclaredMethod(name, *params).also { it.isAccessible = true }
    } catch (_: NoSuchMethodException) {
        null
    }

    /** `ActivityThread.currentActivityThread()` — the per-process app singleton. */
    fun activityThread(): Any? {
        val clazz = forName("android.app.ActivityThread") ?: return null
        val current = method(clazz, "currentActivityThread") ?: return null
        return try {
            current.invoke(null)
        } catch (_: Throwable) {
            null
        }
    }

    fun forName(name: String): Class<*>? = try {
        Class.forName(name)
    } catch (_: Throwable) {
        null
    }
}
