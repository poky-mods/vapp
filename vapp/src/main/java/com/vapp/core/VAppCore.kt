package com.vapp.core

import android.content.Context

/**
 * Public entry point of the cloner core.
 *
 * Skeleton only: this module is where the real work will land (APK inspection,
 * patching, repackaging, signing). Nothing here touches files yet, it just
 * proves that `:app` can consume `:vapp`.
 */
object VAppCore {

    /** Semantic version of the core, surfaced in the app shell. */
    const val VERSION: String = "0.1.0"

    @Volatile
    private var appContext: Context? = null

    /** Called once from the Application class. */
    fun install(context: Context) {
        appContext = context.applicationContext
    }

    /** True once [install] has been called. */
    val isReady: Boolean
        get() = appContext != null

    /** Placeholder descriptor so the shell has something to render. */
    fun describe(): String = "VApp core $VERSION (skeleton)"
}
