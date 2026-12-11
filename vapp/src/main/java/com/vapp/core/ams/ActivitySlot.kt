package com.vapp.core.ams

import android.content.Intent
import com.vapp.core.policy.StubVariant

/**
 * One reserved stub activity: which guest component the stub is standing in for.
 *
 * The system can only start components declared in the host APK, so a guest
 * activity is always launched *through* a stub. The slot is the mapping between
 * the two and lives until the guest activity is destroyed.
 */
data class ActivitySlot(
    /** 0-based slot index; unique while the slot is reserved. */
    val stubIndex: Int,
    val packageName: String,
    val userId: Int,
    /** Guest activity class name (may be null when the launch is unresolved). */
    val guestActivity: String?,
    /** Intent as the guest asked for it, with guest extras untouched. */
    val guestIntent: Intent,
    /** Calling package, for `startActivity` attribution. */
    val caller: String?,
    /**
     * Which stub flavour this launch needs. Derived from the guest's declared
     * launch mode and orientation, because a stub expresses those through its
     * class declaration (see `LaunchPolicy`).
     */
    val variant: StubVariant = StubVariant.DEFAULT,
) {
    val key: String get() = "$packageName:$userId"
}
