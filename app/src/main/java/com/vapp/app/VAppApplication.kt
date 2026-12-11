package com.vapp.app

import android.app.Application
import com.vapp.core.VAppCore

/**
 * Process-wide entry point. Kept intentionally thin: anything that looks like
 * cloner logic belongs in the `vapp` library module, not here.
 */
class VAppApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        VAppCore.install(this)
    }
}
