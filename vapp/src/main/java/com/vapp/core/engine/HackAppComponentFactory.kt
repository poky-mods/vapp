package com.vapp.core.engine

import android.app.Activity
import android.app.AppComponentFactory
import android.app.Application
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentProvider
import android.content.Intent

/**
 * Manifest-level `android:appComponentFactory` hook.
 *
 * Every framework component instance is created through this factory, which
 * gives the engine a single interception point for all four component kinds.
 * When the creating thread carries a guest identity (see [VClient]) the class is
 * resolved against that guest's class loader instead of the host's.
 *
 * Only the *public* `instantiate*` methods are overridden on purpose. The
 * `instantiate*Compat` variants are `@hide`, so they are absent from the
 * compile-time SDK; the framework's own `Compat` methods delegate to these
 * public ones, which makes them the supported interception point anyway.
 *
 * `androidx.core` also ships an app component factory (its manifest declares
 * one), which is replaced by this class through `tools:replace` in the app
 * manifest. Its `CompatWrapped` post-processing is not reproduced here; none of
 * the AndroidX artefacts in this project rely on it.
 */
class HackAppComponentFactory : AppComponentFactory() {

    override fun instantiateApplication(cl: ClassLoader, className: String): Application {
        val loader = guestLoader()
        if (loader != null) {
            return loader.loadClass(className).getDeclaredConstructor().newInstance() as Application
        }
        return super.instantiateApplication(cl, className)
    }

    override fun instantiateActivity(
        cl: ClassLoader,
        className: String,
        intent: Intent?,
    ): Activity {
        val loader = guestLoader()
        if (loader != null) {
            return loader.loadClass(className).getDeclaredConstructor().newInstance() as Activity
        }
        return super.instantiateActivity(cl, className, intent)
    }

    override fun instantiateService(
        cl: ClassLoader,
        className: String,
        intent: Intent?,
    ): Service {
        val loader = guestLoader()
        if (loader != null) {
            return loader.loadClass(className).getDeclaredConstructor().newInstance() as Service
        }
        return super.instantiateService(cl, className, intent)
    }

    override fun instantiateReceiver(
        cl: ClassLoader,
        className: String,
        intent: Intent?,
    ): BroadcastReceiver {
        val loader = guestLoader()
        if (loader != null) {
            return loader.loadClass(className).getDeclaredConstructor().newInstance() as BroadcastReceiver
        }
        return super.instantiateReceiver(cl, className, intent)
    }

    override fun instantiateProvider(cl: ClassLoader, className: String): ContentProvider {
        val loader = guestLoader()
        if (loader != null) {
            return loader.loadClass(className).getDeclaredConstructor().newInstance() as ContentProvider
        }
        return super.instantiateProvider(cl, className)
    }

    private fun guestLoader(): ClassLoader? {
        val identity = VClient.current ?: return null
        return GuestClassLoader.forGuest(identity)
    }
}
