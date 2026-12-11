package com.vapp.core.ams

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import com.vapp.core.engine.Engine
import com.vapp.core.pm.GuestPackage
import com.vapp.core.pm.VPackageManagerService

/**
 * Activity subsystem: turns a guest launch into a host-legal stub launch.
 *
 * The mapping is one-way on purpose. The system starts `StubActivityN`; the stub
 * asks this service which guest component it represents, attaches that guest's
 * identity (see `VClient`) and, once the guest environment exists, hands control
 * to the real activity. Nothing here touches the guest APK.
 */
internal object VActivityManagerService {

    private const val TAG = "VApp.VAMS"

    /** Must match the number of `StubActivityN` classes and the manifest pool. */
    const val STUB_COUNT = Engine.PROCESS_POOL_SIZE

    private const val EXTRA_SLOT = "vapp.intent.extra.SLOT"

    private val lock = Any()

    /** stubIndex -> reserved slot. */
    private val slots = HashMap<Int, ActivitySlot>()

    // --- launch ------------------------------------------------------------

    /**
     * Start [guestActivity] of [packageName] in clone [userId] through a stub.
     *
     * Returns false when no free stub exists or the package has no launchable
     * activity, so the caller can surface a real failure instead of a dead tap.
     */
    fun launch(
        context: Context,
        packageName: String,
        userId: Int,
        intent: Intent? = null,
    ): Boolean {
        val guest = VPackageManagerService.find(context, packageName, userId)
        if (guest == null) {
            Log.w(TAG, "no clone for $packageName (user $userId)")
            return false
        }

        val activity = resolveActivity(guest, intent)
        if (activity == null) {
            Log.w(TAG, "$packageName has no launchable activity")
            return false
        }

        val slot = reserve(guest, activity, intent) ?: run {
            Log.w(TAG, "no free stub activity for $packageName")
            return false
        }

        val hostIntent = Intent()
            .setComponent(ComponentName(context.packageName, stubClassOf(slot.stubIndex).name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_SLOT, slot.stubIndex)

        return runCatching {
            context.startActivity(hostIntent)
            true
        }.getOrElse {
            Log.e(TAG, "stub launch failed", it)
            release(slot.stubIndex)
            false
        }
    }

    /**
     * The guest activity to open: an explicit component if the caller gave one,
     * else the recorded launcher activity, else whatever the guest's own
     * `getLaunchIntentForPackage` would resolve to.
     */
    private fun resolveActivity(guest: GuestPackage, intent: Intent?): String? {
        val explicit = intent?.component
        if (explicit != null && explicit.packageName == guest.packageName) {
            return explicit.className
        }
        if (guest.launchActivity != null) return guest.launchActivity
        return null
    }

    // --- slots -------------------------------------------------------------

    fun reserve(guest: GuestPackage, guestActivity: String?, intent: Intent?): ActivitySlot? =
        synchronized(lock) {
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
            )
            slots[index] = slot
            Log.i(TAG, "slot $index -> ${slot.packageName} (user ${slot.userId}) ${slot.guestActivity}")
            slot
        }

    fun release(stubIndex: Int): ActivitySlot? = synchronized(lock) { slots.remove(stubIndex) }

    fun slotAt(stubIndex: Int): ActivitySlot? = synchronized(lock) { slots[stubIndex] }

    /** Which slot a running stub class stands for. */
    fun slotForStub(stubClassName: String): ActivitySlot? {
        val index = stubIndex(stubClassName) ?: return null
        return slotAt(index)
    }

    /** `com.vapp.core.engine.StubActivity3` -> 3 */
    fun stubIndex(className: String): Int? {
        val suffix = className.substringAfterLast("StubActivity", "")
        return suffix.toIntOrNull()?.takeIf { it in 0 until STUB_COUNT }
    }

    fun stubClassOf(index: Int): Class<*> =
        Class.forName("com.vapp.core.engine.StubActivity$index")

    fun activeSlots(): List<ActivitySlot> = synchronized(lock) { slots.values.toList() }

    fun clear() = synchronized(lock) { slots.clear() }

    /**
     * Remap an intent issued by guest code so the *host* can start it.
     *
     * Any component naming the guest is rewritten to a free stub; intents aimed
     * at other packages are left alone (they are ordinary app launches).
     */
    fun remapForHost(context: Context, intent: Intent, caller: String?): Intent? {
        val target = intent.component?.packageName ?: intent.`package` ?: return null
        val userIds = VPackageManagerService.users(context, target)
        if (userIds.isEmpty()) return null

        val slot = reserve(
            guest = VPackageManagerService.find(context, target, userIds.first()) ?: return null,
            guestActivity = intent.component?.className,
            intent = intent,
        ) ?: return null

        Log.i(TAG, "remapped ${intent.component} -> stub ${slot.stubIndex} (caller $caller)")
        return Intent()
            .setComponent(ComponentName(context.packageName, stubClassOf(slot.stubIndex).name))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_SLOT, slot.stubIndex)
    }
}
