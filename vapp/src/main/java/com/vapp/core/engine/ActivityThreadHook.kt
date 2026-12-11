package com.vapp.core.engine

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Handler
import android.os.Message
import android.util.Log
import com.vapp.core.ams.StubIntentFactory
import com.vapp.core.ams.VActivityManagerService
import com.vapp.core.pm.VPackageManagerService

/**
 * Makes the activity the framework is about to launch be the *guest's* activity.
 *
 * A launch arrives as a message on `ActivityThread.mH`. By the time it arrives,
 * `ActivityTaskManager` has already accepted the stub — which is all the stub was
 * ever for. This hook replaces, inside the pending launch record:
 *
 *  - the intent, with the guest intent carried in the stub extras;
 *  - the `ActivityInfo`, with the guest's own, so the framework resolves the
 *    class from the guest `LoadedApk` and applies the guest's theme, launch mode
 *    and orientation.
 *
 * After that the framework performs a completely ordinary launch of a
 * completely ordinary activity — one that happens to live in a guest APK.
 *
 * Three message shapes are handled, because they are three different launch
 * kinds rather than three API levels:
 *  - `EXECUTE_TRANSACTION` (100/159 depending on version) — `LaunchActivityItem`
 *    and friends inside a `ClientTransaction`, used since Android 9;
 *  - `LAUNCH_ACTIVITY` (legacy) — a bare `ActivityClientRecord`;
 *  - `NewIntentItem` — re-delivery to an existing instance. The framework casts
 *    each element of `mIntents` to `ReferrerIntent`, so a plain `Intent` there
 *    throws `ClassCastException`; it is re-wrapped, not just replaced.
 */
internal object ActivityThreadHook {

    private const val TAG = "VApp.ActivityThread"

    private const val LAUNCH_ACTIVITY = 100
    private const val EXECUTE_TRANSACTION = 159

    private const val LAUNCH_ACTIVITY_ITEM = "android.app.servertransaction.LaunchActivityItem"
    private const val NEW_INTENT_ITEM = "android.app.servertransaction.NewIntentItem"
    private const val ACTIVITY_RESULT_ITEM = "android.app.servertransaction.ActivityResultItem"

    fun install(context: Context): Boolean {
        val activityThread = Reflect.activityThread() ?: return false
        val handler = Reflect.get(activityThread, "mH") as? Handler ?: return false

        val previous = Reflect.get(handler, "mCallback") as? Handler.Callback

        val callback = Handler.Callback { message ->
            // A failed unwrap must never break the launch that the framework is
            // already committed to: log it and let the original message through.
            runCatching {
                when (message.what) {
                    EXECUTE_TRANSACTION -> unwrapClientTransaction(context, message)
                    LAUNCH_ACTIVITY -> unwrapLegacyLaunch(context, message)
                }
            }.onFailure { Log.w(TAG, "unwrap failed for message ${message.what}", it) }

            previous?.handleMessage(message) ?: false
        }

        val installed = Reflect.set(handler, "mCallback", callback)
        if (installed) Log.i(TAG, "activity launch hook installed (chained=${previous != null})")
        return installed
    }

    // --- ClientTransaction ------------------------------------------------

    private fun unwrapClientTransaction(context: Context, message: Message) {
        val transaction = message.obj ?: return

        val items = ArrayList<Any>()
        (Reflect.get(transaction, "mActivityCallbacks") as? List<*>)?.filterNotNull()?.let(items::addAll)
        (Reflect.get(transaction, "mTransactionItems") as? List<*>)?.filterNotNull()?.let(items::addAll)
        if (items.isEmpty()) return

        for (item in items) {
            when (item.javaClass.name) {
                LAUNCH_ACTIVITY_ITEM -> unwrapLaunchItem(context, item)
                NEW_INTENT_ITEM -> unwrapNewIntentItem(item)
                ACTIVITY_RESULT_ITEM -> fixResultClassLoader(item)
            }
        }
    }

    private fun unwrapLaunchItem(context: Context, item: Any) {
        val stubIntent = Reflect.get(item, "mIntent") as? Intent ?: return
        // Without this the extras unparcel with the wrong loader and every guest
        // Parcelable inside them fails.
        stubIntent.setExtrasClassLoader(ActivityThreadHook::class.java.classLoader)

        val loader = resolveGuestLoader(context, stubIntent)
        val target = StubIntentFactory.targetIntent(stubIntent, loader) ?: return
        val info = StubIntentFactory.targetInfo(stubIntent, loader)

        // Data merged onto the outer stub intent (PendingIntent.fillIn) belongs to
        // the guest intent; dropping it loses the PendingIntent's payload.
        if (target.data == null && stubIntent.data != null) {
            target.setDataAndType(stubIntent.data, stubIntent.type)
        }
        if (loader != null) target.setExtrasClassLoader(loader)

        // Replace the *whole* info, not just its class name: the framework reads
        // theme, launchMode, screenOrientation, softInputMode and the
        // ApplicationInfo (hence sourceDir and dataDir) from it.
        val resolved = info?.let { patchInfo(it, target, loader) }

        Reflect.set(item, "mIntent", target)
        if (resolved != null) Reflect.set(item, "mInfo", resolved)

        Log.i(
            TAG,
            "launch unwrapped -> ${target.component?.className} " +
                "(info=${resolved != null}, loader=${loader != null})",
        )
    }

    /**
     * Re-point the `ActivityInfo` at the guest.
     *
     * The `ApplicationInfo` must carry the guest's `sourceDir` and `dataDir`: the
     * framework resolves the activity class through it, so a wrong `sourceDir`
     * means looking for the guest class inside the host APK.
     */
    private fun patchInfo(info: ActivityInfo, target: Intent, loader: ClassLoader?): ActivityInfo {
        val packageName = target.component?.packageName ?: return info
        val context = Engine.context ?: return info
        val runtime = runtimeFor(context, packageName) ?: return info

        val appInfo = runtime.application?.applicationInfo ?: info.applicationInfo
        appInfo.sourceDir = runtime.guest.sourceDir
        appInfo.dataDir = runtime.guest.dataDir
        appInfo.nativeLibraryDir = runtime.guest.nativeLibraryDir

        info.packageName = packageName
        info.applicationInfo = appInfo
        // The class name comes from the target intent, which by now is the guest's
        // own component — a guest activity name is never rewritten here.
        target.component?.className?.let { if (loader != null) info.name = it }
        return info
    }

    // --- NewIntentItem / ActivityResultItem -------------------------------

    private fun unwrapNewIntentItem(item: Any) {
        @Suppress("UNCHECKED_CAST")
        val intents = Reflect.get(item, "mIntents") as? MutableList<Any?> ?: return

        for (index in intents.indices) {
            val original = intents[index] ?: continue
            val stub = original as? Intent ?: continue
            stub.setExtrasClassLoader(ActivityThreadHook::class.java.classLoader)

            val target = StubIntentFactory.targetIntent(stub, null) ?: continue
            if (target.data == null && stub.data != null) {
                target.setDataAndType(stub.data, stub.type)
            }
            // `ActivityThread.deliverNewIntents` casts every element to
            // ReferrerIntent. Handing it a plain Intent is a ClassCastException on
            // every single-top re-launch.
            intents[index] = asReferrerIntent(target, original) ?: target
        }
    }

    private fun asReferrerIntent(target: Intent, original: Any): Any? {
        val referrerClass = Reflect.forName("com.android.internal.content.ReferrerIntent") ?: return null
        if (referrerClass.isInstance(target)) return target

        val referrer = if (referrerClass.isInstance(original)) {
            Reflect.get(original, "mReferrer") as? String
        } else {
            VClient.current?.packageName
        }

        return runCatching {
            referrerClass.getConstructor(Intent::class.java, String::class.java).newInstance(target, referrer)
        }.getOrNull()
    }

    private fun fixResultClassLoader(item: Any) {
        val loader = GuestClassLoader.forGuest(VClient.current ?: return) ?: return
        val results = Reflect.get(item, "mResultInfoList") as? List<*> ?: return
        for (result in results) {
            val data = Reflect.get(result ?: continue, "mData") as? Intent ?: continue
            data.setExtrasClassLoader(loader)
        }
    }

    // --- legacy -----------------------------------------------------------

    private fun unwrapLegacyLaunch(context: Context, message: Message) {
        val record = message.obj ?: return
        val stubIntent = Reflect.get(record, "intent") as? Intent ?: return
        stubIntent.setExtrasClassLoader(ActivityThreadHook::class.java.classLoader)

        val loader = resolveGuestLoader(context, stubIntent)
        val target = StubIntentFactory.targetIntent(stubIntent, loader) ?: return
        if (loader != null) target.setExtrasClassLoader(loader)

        Reflect.set(record, "intent", target)
        val info = StubIntentFactory.targetInfo(stubIntent, loader)
        if (info != null) Reflect.set(record, "activityInfo", patchInfo(info, target, loader))
    }

    // --- helpers ----------------------------------------------------------

    /**
     * The loader the target intent's extras must be read with.
     *
     * Resolved from the reserved slot rather than from the intent's package name,
     * because the same package can be installed as several clones and only the
     * slot knows which one this launch belongs to.
     */
    private fun resolveGuestLoader(context: Context, stubIntent: Intent): ClassLoader? {
        val slotIndex = StubIntentFactory.slotIndex(stubIntent) ?: return null
        val slot = VActivityManagerService.slotAt(slotIndex) ?: return null
        val guest = VPackageManagerService.find(context, slot.packageName, slot.userId) ?: return null
        return GuestRuntimes.get(guest)?.classLoader
            ?: GuestClassLoader.forGuest(VClient.Identity(slot.packageName, slot.userId, slot.packageName))
    }

    private fun runtimeFor(context: Context, packageName: String): GuestRuntime? {
        val slot = VActivityManagerService.activeSlots()
            .firstOrNull { it.packageName == packageName } ?: return null
        val guest = VPackageManagerService.find(context, slot.packageName, slot.userId) ?: return null
        return GuestRuntimes.get(guest)
    }
}
