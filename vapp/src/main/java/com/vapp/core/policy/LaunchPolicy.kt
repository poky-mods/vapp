package com.vapp.core.policy

/**
 * Which stub activity class a guest launch needs.
 *
 * The host APK can only start components it declares, so every guest activity is
 * launched through a stub. A stub is a fixed class declaration, so it cannot be
 * given a launch mode or an orientation at runtime — the properties a guest
 * activity gets from its manifest have to be expressed by *picking a different
 * stub class*. Each pool slot therefore ships one stub per variant.
 *
 * This file is deliberately free of Android imports: it is the piece of the
 * launch path that can be unit-tested on a plain JVM, so the mapping is proven
 * in CI instead of by hand on a device.
 */
enum class StubVariant(
    /** Appended to `StubActivityP<slot>` to form the class name. */
    val suffix: String,
) {
    DEFAULT(""),
    SINGLE_TOP("SingleTop"),
    SINGLE_TASK("SingleTask"),
    PORTRAIT("Portrait"),
    LANDSCAPE("Landscape"),
}

object LaunchPolicy {

    // android.content.pm.ActivityInfo.LAUNCH_* — redeclared so this file stays
    // JVM-pure. Values are part of the platform's stable parcel ABI.
    const val LAUNCH_MULTIPLE = 0
    const val LAUNCH_SINGLE_TOP = 1
    const val LAUNCH_SINGLE_TASK = 2
    const val LAUNCH_SINGLE_INSTANCE = 3

    /** android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED */
    const val ORIENTATION_UNSPECIFIED = -1

    /** `SCREEN_ORIENTATION_LANDSCAPE`, `SENSOR_LANDSCAPE`, `REVERSE_LANDSCAPE`, `USER_LANDSCAPE`. */
    private val LANDSCAPE_CODES = setOf(0, 6, 8, 11)

    /** `SCREEN_ORIENTATION_PORTRAIT`, `SENSOR_PORTRAIT`, `REVERSE_PORTRAIT`, `USER_PORTRAIT`. */
    private val PORTRAIT_CODES = setOf(1, 7, 9, 12)

    /**
     * Pick the stub variant for a guest activity.
     *
     * Precedence is launch mode first, orientation second, and it is a real
     * limitation rather than a preference: one stub class cannot carry both
     * properties. Orientation is therefore only an *optimisation* — the stub
     * also calls `setRequestedOrientation` from the guest's `ActivityInfo` on
     * resume, so a `singleTask` activity that is also portrait still ends up
     * portrait even though it lands on the `SingleTask` stub.
     *
     * `singleInstance` maps to `singleTask`: the difference is task isolation
     * inside the *host*, and a stub can never own its own task.
     */
    fun variantFor(launchMode: Int, orientation: Int): StubVariant = when {
        launchMode == LAUNCH_SINGLE_TASK || launchMode == LAUNCH_SINGLE_INSTANCE -> StubVariant.SINGLE_TASK
        launchMode == LAUNCH_SINGLE_TOP -> StubVariant.SINGLE_TOP
        orientation in LANDSCAPE_CODES -> StubVariant.LANDSCAPE
        orientation in PORTRAIT_CODES -> StubVariant.PORTRAIT
        else -> StubVariant.DEFAULT
    }

    /** True when the guest asked to end up in its own task. */
    fun wantsNewTask(activityFlags: Int): Boolean =
        activityFlags and (FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_NEW_DOCUMENT) != 0

    /** True when the guest expects `onNewIntent` instead of a second instance. */
    fun prefersSingleInstance(launchMode: Int): Boolean =
        launchMode == LAUNCH_SINGLE_TOP || launchMode == LAUNCH_SINGLE_TASK

    /** android.content.Intent.FLAG_ACTIVITY_NEW_TASK */
    const val FLAG_ACTIVITY_NEW_TASK = 0x10000000

    /** android.content.Intent.FLAG_ACTIVITY_NEW_DOCUMENT */
    const val FLAG_ACTIVITY_NEW_DOCUMENT = 0x00080000

    /** The declared stub class name for a pool slot and variant. */
    fun stubClassName(prefix: String, slot: Int, variant: StubVariant): String =
        "$prefix$slot${variant.suffix}"
}
