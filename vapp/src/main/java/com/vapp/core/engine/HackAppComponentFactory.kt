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
 */
class HackAppComponentFactory : AppComponentFactory() {

    override fun instantiateApplication(cl: ClassLoader, className: String): Application {
        val loader = guestLoader()
        if (loader != null) {
            return loader.loadClass(className).getDeclaredConstructor().newInstance() as Application
        }
        return super.instantiateApplication(cl, className)
    }

    @Suppress("NewApi")
    override fun instantiateActivityCompat(
        cl: ClassLoader,
        className: String,
        intent: Intent?,
    ): Activity {
        val loader = guestLoader()
        if (loader != null) {
            return loader.loadClass(className).getDeclaredConstructor().newInstance() as Activity
        }
        return super.instantiateActivityCompat(cl, className, intent)
    }

    @Suppress("NewApi")
    override fun instantiateServiceCompat(
        cl: ClassLoader,
        className: String,
        intent: Intent?,
    ): Service {
        val loader = guestLoader()
        if (loader != null) {
            return loader.loadClass(className).getDeclaredConstructor().newInstance() as Service
        }
        return super.instantiateServiceCompat(cl, className, intent)
    }

    @Suppress("NewApi")
    override fun instantiateReceiverCompat(
        cl: ClassLoader,
        className: String,
        intent: Intent?,
    ): BroadcastReceiver {
        val loader = guestLoader()
        if (loader != null) {
            return loader.loadClass(className).getDeclaredConstructor().newInstance() as BroadcastReceiver
        }
        return super.instantiateReceiverCompat(cl, className, intent)
    }

    @Suppress("NewApi")
    override fun instantiateProviderCompat(cl: ClassLoader, className: String): ContentProvider {
        val loader = guestLoader()
        if (loader != null) {
            return loader.loadClass(className).getDeclaredConstructor().newInstance() as ContentProvider
        }
        return super.instantiateProviderCompat(cl, className)
    }

    private fun guestLoader(): ClassLoader? {
        val identity = VClient.current ?: return null
        return GuestClassLoader.forGuest(identity)
    }
}
