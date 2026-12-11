package com.vapp.core.ams

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.util.Log
import com.vapp.core.engine.Engine
import com.vapp.core.pm.GuestPackage
import com.vapp.core.pm.GuestResolver
import com.vapp.core.pm.VPackageManagerService
import com.vapp.core.policy.LaunchPolicy
import com.vapp.core.policy.StubVariant

/**
 * Activity subsystem: turns a guest launch into a host-legal stub launch.
 *
 * The flow is deliberately indirect, because the host can only start components
 * it declares:
 *
 *  1. this service reserves a free slot and resolves the guest `ActivityInfo`;
 *  2. it builds a *stub* intent carrying the target intent and info as extras;
 *  3. the system starts the stub, the stub boots the guest and re-launches;
 *  4. `ActivityThreadHook` rewrites the pending launch record to the guest, so
 *     the framework instantiates the guest's own activity.
 *
 * Nothing here touches the guest APK; this file only decides *which* stub and
 * *which* target.
 */
internal object VActivityManagerService {

    private const val TAG = "VApp.VAMS"

    /** Must match `Engine.PROCESS_POOL_SIZE` and the manifest's `:vpN` pool. */
    const val STUB_COUNT = Engine.PROCESS_POOL_SIZE

    private val lock = Any()

    /** stubIndex -> reserved slot. */
    private val slots = HashMap<Int, ActivitySlot>()

    // --- launch ------------------------------------------------------------

    /**
     * Start [packageName]'s clone [userId] through a stub.
     *
     * Returns false when the clone is unknown, has no launchable activity, or no
     * stub is free — so the caller can show a real failure instead of a dead tap.
     */
    fun launch(context: Context, packageName: String, userId: Int, intent: Intent? = null): Boolean {
        val guest = VPackageManagerService.find(context, packageName, userId) ?: run {
            Log.w(TAG, "no clone for $packageName (user $userId)")
            return false
        }

        val className = resolveActivityName(guest, intent) ?: run {
            Log.w(TAG, "$packageName has no launchable activity")
            return false
        }

        val info = activityInfoOf(context, guest, className)
        val variant = LaunchPolicy.variantFor(
            info?.launchMode ?: LaunchPolicy.LAUNCH_MULTIPLE,
            info?.screenOrientation ?: LaunchPolicy.ORIENTATION_UNSPECIFIED,
        )

        val slot = reserve(guest, className, intent, variant) ?: run {
            Log.w(TAG, "no free stub for $packageName")
            return false
        }

        val target = intent?.takeIf { it.component?.className == className }
            ?: Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setComponent(ComponentName(guest.packageName, className))

        val stubIntent = StubIntentFactory
            .build(context, slot, target, info ?: fallbackInfo(context, guest, className), variant)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        return runCatching {
            context.startActivity(stubIntent)
            Log.i(TAG, "slot ${slot.stubIndex} -> ${guest.packageName} $className ($variant)")
            true
        }.getOrElse {
            Log.e(TAG, "stub launch failed", it)
            release(slot.stubIndex)
            false
        }
    }

    /** The activity to open: an explicit component, else the recorded launcher. */
    private fun resolveActivityName(guest: GuestPackage, intent: Intent?): String? {
        val explicit = intent?.component
        if (explicit != null && explicit.packageName == guest.packageName) return explicit.className
        return guest.launchActivity
    }

    /**
     * The guest's own `ActivityInfo`, read from the APK archive.
     *
     * This is where launch mode, orientation, theme and `configChanges` come
     * from: the host stub must reproduce the guest's declared behaviour, and the
     * framework reads those properties off the info the unwrapper installs.
     */
    private fun activityInfoOf(context: Context, guest: GuestPackage, className: String): ActivityInfo? {
        val archive = runCatching {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageArchiveInfo(guest.sourceDir, PackageManager.GET_ACTIVITIES)
        }.getOrNull() ?: return null

        val info = archive.activities?.firstOrNull { it.name == className } ?: return null
        val appInfo = GuestResolver.applicationInfo(context, guest, 0) ?: info.applicationInfo
        return ActivityInfo(info).apply {
            packageName = guest.packageName
            name = className
            applicationInfo = appInfo
        }
    }

    /** Minimal info when the archive cannot be read: enough to resolve the class. */
    private fun fallbackInfo(context: Context, guest: GuestPackage, className: String): ActivityInfo =
        ActivityInfo().apply {
            packageName = guest.packageName
            name = className
            exported = true
            applicationInfo = GuestResolver.applicationInfo(context, guest, 0)
                ?: ApplicationInfo().apply { packageName = guest.packageName; sourceDir = guest.sourceDir }
        }

    // --- slots -------------------------------------------------------------

    fun reserve(
        guest: GuestPackage,
        guestActivity: String?,
        intent: Intent?,
        variant: StubVariant = StubVariant.DEFAULT,
    ): ActivitySlot? = synchronized(lock) {
        val index = (0 until STUB_COUNT).firstOrNull { it !in slots } ?: return null
        val slot = ActivitySlot(
            stubIndex = index,
            packageName = guest.packageName,
            userId = guest.userId,
            guestActivity = guestActivity,
            guestIntent = intent ?: Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(guest.packageName),
            caller = guest.packageName,
            variant = variant,
        )
        slots[index] = slot
        slot
    }

    fun release(stubIndex: Int): ActivitySlot? = synchronized(lock) { slots.remove(stubIndex) }

    fun slotAt(stubIndex: Int): ActivitySlot? = synchronized(lock) { slots[stubIndex] }

    /** Which slot a running stub class stands for, if any. */
    fun slotForStub(stubClassName: String): ActivitySlot? =
        stubIndex(stubClassName)?.let { slotAt(it) }

    /**
     * `...engine.StubActivityP2SingleTask` -> 2
     *
     * The variants share the `StubActivityP` prefix, so the index is the leading
     * digits after it — not the whole suffix, which contains the variant name.
     */
    fun stubIndex(className: String): Int? {
        val afterPrefix = className.substringAfterLast(StubIntentFactory.STUB_PREFIX, "")
        val digits = afterPrefix.takeWhile { it.isDigit() }
        if (digits.isEmpty()) return null
        return digits.toIntOrNull()?.takeIf { it in 0 until STUB_COUNT }
    }

    fun activeSlots(): List<ActivitySlot> = synchronized(lock) { slots.values.toList() }

    fun clear() = synchronized(lock) { slots.clear() }

    /**
     * Remap an intent issued by guest code so the *host* can start it.
     *
     * Only components naming a cloned package are rewritten; anything else is an
     * ordinary app launch and is left to the real `ActivityManager`.
     */
    fun remapForHost(context: Context, intent: Intent, caller: String?): Intent? {
        val target = intent.component?.packageName ?: intent.`package` ?: return null
        val userIds = VPackageManagerService.users(context, target)
        if (userIds.isEmpty()) return null

        val guest = VPackageManagerService.find(context, target, userIds.first()) ?: return null
        val className = intent.component?.className ?: guest.launchActivity ?: return null
        val info = activityInfoOf(context, guest, className)
        val variant = LaunchPolicy.variantFor(
            info?.launchMode ?: LaunchPolicy.LAUNCH_MULTIPLE,
            info?.screenOrientation ?: LaunchPolicy.ORIENTATION_UNSPECIFIED,
        )

        val slot = reserve(guest, className, intent, variant) ?: return null
        val stub = StubIntentFactory
            .build(context, slot, intent, info ?: fallbackInfo(context, guest, className), variant)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        Log.i(TAG, "remapped ${intent.component} -> ${stub.component} (caller $caller)")
        return stub
    }
}
