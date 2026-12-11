package com.vapp.core.engine

import android.app.Activity
import android.app.ActivityManager
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import com.vapp.core.ams.StubIntentFactory
import com.vapp.core.ams.VActivityManagerService
import com.vapp.core.policy.RenderState
import com.vapp.core.policy.RenderWatchdogPolicy
import com.vapp.core.policy.StubVariant
import java.lang.ref.WeakReference

/**
 * The framework's `Instrumentation` with one extra responsibility: make a guest
 * activity behave like the guest expects once the framework has created it.
 *
 * `newActivity` is where the class is actually instantiated, so it is the one
 * place that can guarantee a guest class is resolved from the guest loader even
 * when the framework's own choice of loader is ambiguous. The lifecycle
 * overrides then fix the few things the framework cannot know about a guest:
 * which `Application` is current, and what the window should be called in
 * Recents.
 *
 * Everything is delegated to the original instrumentation afterwards — this is a
 * narrow wrapper, not a reimplementation of the launch path.
 */
internal class VInstrumentation private constructor(
    private val base: Instrumentation,
) : Instrumentation() {

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun newActivity(cl: ClassLoader?, className: String?, intent: Intent?): Activity {
        val identity = VClient.current
        val guestLoader = identity?.let { GuestClassLoader.forGuest(it) }
        // Prefer the guest loader: `cl` is sometimes the host's when the
        // framework resolved the class through a package name it still thinks is
        // the host's.
        return base.newActivity(guestLoader ?: cl, className, intent)
    }

    override fun callActivityOnCreate(activity: Activity, icicle: Bundle?) {
        prepare(activity)
        base.callActivityOnCreate(activity, icicle)
    }

    override fun callActivityOnResume(activity: Activity?) {
        base.callActivityOnResume(activity)
        activity ?: return
        if (isHostActivity(activity)) return
        applyOrientation(activity)
        scheduleRenderCheck(activity)
    }

    override fun callActivityOnDestroy(activity: Activity?) {
        try {
            base.callActivityOnDestroy(activity)
        } finally {
            activity ?: return
            if (isHostActivity(activity)) return
            // The guest activity is the real owner of the slot; the stub that
            // carried the launch has already finished.
            slotOf(activity)?.let { VActivityManagerService.release(it.stubIndex) }
        }
    }

    override fun onException(obj: Any?, e: Throwable?): Boolean {
        if (e != null) {
            Log.e("VApp.Instrumentation", "guest lifecycle threw in ${obj?.javaClass?.name}", e)
        }
        return base.onException(obj, e)
    }

    // --- guest fix-ups -----------------------------------------------------

    private fun prepare(activity: Activity) {
        if (isHostActivity(activity)) return

        val runtime = runtimeFor(activity) ?: return

        // Thread context loader: coroutines, ServiceLoader and Kotlin reflection
        // all resolve guest classes through it.
        Thread.currentThread().contextClassLoader = runtime.classLoader
        activity.intent?.setExtrasClassLoader(runtime.classLoader)

        // The framework may still hold the host Application on the activity when
        // the launch was rewritten late. A guest Activity must see its own.
        val application = runtime.application
        if (application != null && activity.application !== application) {
            Reflect.set(activity, "mApplication", application)
        }

        if (application != null) {
            runCatching {
                // Recents would otherwise label the entry as the container.
                activity.setTaskDescription(ActivityManager.TaskDescription(runtime.guest.label))
            }
        }

        Log.i(
            "VApp.Instrumentation",
            "prepared ${activity.javaClass.name} for ${runtime.guest.packageName}#${runtime.guest.userId}",
        )
    }

    /**
     * A stub variant only exists so a guest's declared orientation has somewhere
     * to live; if the framework did not apply it, apply it here.
     */
    private fun applyOrientation(activity: Activity) {
        val variant = slotOf(activity)?.variant ?: return
        val requested = when (variant) {
            StubVariant.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            StubVariant.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> return
        }
        if (activity.requestedOrientation == ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            runCatching { activity.requestedOrientation = requested }
        }
    }

    /**
     * Watch for the "resumed but never drew" case.
     *
     * The first probe is only allowed to report a *splash*; only a second probe,
     * well after startup had time to finish, may call it a stall. Naming the two
     * separately is the difference between a useful report and chasing a
     * rendering bug that does not exist.
     */
    private fun scheduleRenderCheck(activity: Activity) {
        val reference = WeakReference(activity)
        probe(reference, stage = 1, delayMs = RenderWatchdogPolicy.FIRST_PROBE_MS)
    }

    private fun probe(reference: WeakReference<Activity>, stage: Int, delayMs: Long) {
        mainHandler.postDelayed({
            val activity = reference.get() ?: return@postDelayed
            if (activity.isFinishing || activity.isDestroyed) return@postDelayed

            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            val childCount = content?.childCount ?: -1
            val first = if (childCount > 0) content?.getChildAt(0) else null

            when (
                RenderWatchdogPolicy.classify(
                    childCount = childCount,
                    firstChildWidth = first?.width ?: 0,
                    firstChildHeight = first?.height ?: 0,
                    stage = stage,
                )
            ) {
                RenderState.RENDERED -> Log.i(
                    "VApp.Render",
                    "${activity.javaClass.simpleName} rendered (children=$childCount)",
                )

                RenderState.SPLASH -> {
                    Log.i(
                        "VApp.Render",
                        "${activity.javaClass.simpleName} still empty at stage $stage " +
                            (if (RenderWatchdogPolicy.looksLikeSplash(activity.javaClass.name)) "(splash)" else ""),
                    )
                    probe(reference, stage = 2, delayMs = RenderWatchdogPolicy.SECOND_PROBE_MS)
                }

                RenderState.STALLED -> Log.w(
                    "VApp.Render",
                    "${activity.javaClass.simpleName} resumed but never drew a frame: " +
                        "its startup did not complete (children=$childCount)",
                )
            }
        }, delayMs)
    }

    // --- resolution -------------------------------------------------------

    private fun isHostActivity(activity: Activity): Boolean =
        activity.javaClass.name.startsWith(HOST_PACKAGE_PREFIX)

    private fun runtimeFor(activity: Activity): GuestRuntime? {
        val identity = VClient.current
        val packageName = identity?.packageName ?: activity.application?.packageName ?: return null
        if (packageName.startsWith(HOST_PACKAGE_PREFIX)) return null
        return GuestRuntimes.findByPackage(packageName)
    }

    private fun slotOf(activity: Activity): com.vapp.core.ams.ActivitySlot? {
        val component = activity.intent?.component
        if (component != null && component.packageName == StubIntentFactory.STUB_PACKAGE) {
            StubIntentFactory.slotIndex(activity.intent!!)?.let { return VActivityManagerService.slotAt(it) }
        }
        val packageName = VClient.current?.packageName ?: return null
        return VActivityManagerService.activeSlots().firstOrNull { it.packageName == packageName }
    }

    companion object {
        private const val HOST_PACKAGE_PREFIX = "com.vapp.core."

        /**
         * Replace `ActivityThread.mInstrumentation`.
         *
         * Idempotent: installing twice would wrap our own wrapper, and every
         * lifecycle call would then be handled twice.
         */
        fun install(context: Context): Boolean {
            val activityThread = Reflect.activityThread() ?: return false
            val current = Reflect.get(activityThread, "mInstrumentation") as? Instrumentation ?: return false
            if (current is VInstrumentation) return true
            return Reflect.set(activityThread, "mInstrumentation", VInstrumentation(current))
        }
    }
}
