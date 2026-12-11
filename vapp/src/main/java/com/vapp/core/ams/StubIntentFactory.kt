package com.vapp.core.ams

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import com.vapp.core.policy.LaunchPolicy
import com.vapp.core.policy.StubVariant

/**
 * Builds the *host-legal* intent that gets a guest activity launched.
 *
 * The system only starts components declared in the host APK, so a guest activity
 * is never started directly. Instead the host starts a stub, and the stub intent
 * carries the real target as extras:
 *
 *  - `EXTRA_TARGET_INTENT` — the guest's own intent, extras untouched;
 *  - `EXTRA_TARGET_INFO`   — the guest `ActivityInfo`, which is what tells the
 *    framework which class to instantiate and which manifest properties (theme,
 *    launch mode, orientation, softInputMode) apply.
 *
 * [com.vapp.core.engine.ActivityThreadHook] swaps these back into the pending
 * launch record before the framework acts on it, so the activity that ends up on
 * screen is the guest's own — the stub itself is only a carrier.
 *
 * Both extras are read back with the guest's class loader, so a guest intent
 * carrying its own `Parcelable` extras unparcels correctly.
 */
internal object StubIntentFactory {

    const val EXTRA_TARGET_INTENT = "vapp.intent.extra.TARGET_INTENT"
    const val EXTRA_TARGET_INFO = "vapp.intent.extra.TARGET_INFO"
    const val EXTRA_SLOT = "vapp.intent.extra.SLOT"
    const val EXTRA_GUEST_PACKAGE = "vapp.intent.extra.GUEST_PACKAGE"

    /**
     * Set on the stub intent a stub re-creates for itself.
     *
     * Without it a stub whose launch is never unwrapped would relaunch forever;
     * with it the retry happens exactly once and a still-unwrapped launch is
     * reported as the failure it is.
     */
    const val EXTRA_TRAMPOLINE_ATTEMPTED = "vapp.intent.extra.TRAMPOLINE_ATTEMPTED"

    /** Class-name prefix shared with [com.vapp.core.engine.StubActivities]. */
    const val STUB_PREFIX = "StubActivityP"

    /** Package the stub classes live in (the library's runtime package). */
    const val STUB_PACKAGE = "com.vapp.core.engine"

    fun stubClassName(slot: Int, variant: StubVariant): String =
        LaunchPolicy.stubClassName(STUB_PREFIX, slot, variant)

    fun stubComponent(slot: Int, variant: StubVariant): ComponentName =
        ComponentName(STUB_PACKAGE, stubClassName(slot, variant))

    /**
     * Wrap [target] for the host.
     *
     * `SINGLE_TOP`/`CLEAR_TOP` are stripped from the *outer* stub intent only.
     * They must not collapse the stub launch into a re-delivery of the previous
     * stub, because a second launch of a different guest activity has to produce
     * a new launch record for the unwrapper to rewrite. The guest's own flags
     * survive inside `EXTRA_TARGET_INTENT`, so the guest still gets the
     * single-top behaviour it asked for.
     */
    fun build(
        context: Context,
        slot: ActivitySlot,
        target: Intent,
        targetInfo: ActivityInfo,
        variant: StubVariant,
    ): Intent {
        var outerFlags = target.flags
        if (slot.guestActivity != null && targetInfo.name != slot.guestActivity) {
            outerFlags = outerFlags and (Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).inv()
        }

        return Intent().apply {
            component = stubComponent(slot.stubIndex, variant)
            flags = outerFlags
            putExtra(EXTRA_TARGET_INTENT, target)
            putExtra(EXTRA_TARGET_INFO, targetInfo)
            putExtra(EXTRA_SLOT, slot.stubIndex)
            putExtra(EXTRA_GUEST_PACKAGE, slot.packageName)
        }
    }

    /** True when [intent] is one of ours and still needs unwrapping. */
    fun isStubIntent(intent: Intent?): Boolean {
        val component = intent?.component ?: return false
        if (component.packageName != STUB_PACKAGE) return false
        if (!component.className.startsWith("$STUB_PACKAGE.$STUB_PREFIX")) return false
        return intent.hasExtra(EXTRA_TARGET_INTENT)
    }

    fun targetIntent(stub: Intent, loader: ClassLoader?): Intent? = runCatching {
        stub.setExtrasClassLoader(loader ?: StubIntentFactory::class.java.classLoader)
        @Suppress("DEPRECATION")
        stub.getParcelableExtra<Intent>(EXTRA_TARGET_INTENT)
    }.getOrNull()

    fun targetInfo(stub: Intent, loader: ClassLoader?): ActivityInfo? = runCatching {
        stub.setExtrasClassLoader(loader ?: StubIntentFactory::class.java.classLoader)
        @Suppress("DEPRECATION")
        stub.getParcelableExtra<ActivityInfo>(EXTRA_TARGET_INFO)
    }.getOrNull()

    fun slotIndex(stub: Intent): Int? =
        stub.getIntExtra(EXTRA_SLOT, -1).takeIf { it >= 0 }
}
