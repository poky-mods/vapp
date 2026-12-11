package com.vapp.core.ams

import android.content.Intent

/**
 * One reserved stub activity: which guest component the stub is standing in for.
 *
 * The system can only start components declared in the host APK, so a guest
 * activity is always launched *through* a stub. The slot is the mapping between
 * the two and lives until the stub is destroyed.
 */
data class ActivitySlot(
    /** 0-based index into `StubActivity0..7`; unique while the slot is reserved. */
    val stubIndex: Int,
    val packageName: String,
    val userId: Int,
    /** Guest activity class name (may be null when the launch is unresolved). */
    val guestActivity: String?,
    /** Intent as the guest asked for it, with guest extras untouched. */
    val guestIntent: Intent,
    /** Calling package, for `startActivity` attribution. */
    val caller: String?,
) {
    val key: String get() = "$packageName:$userId"
}
