package com.vapp.core.policy

/**
 * Verdict on whether a guest activity actually drew anything.
 *
 * A single probe shortly after `onResume` is not enough to call an activity
 * blank: a game's splash or key-import screen is legitimately an empty content
 * view for a while, and reporting that as a failure sends the reader after a
 * rendering bug that does not exist. So the first probe may only say
 * "not drawn *yet*"; only a second probe, well after the app had time to finish
 * starting, may declare a stall — and a stall is then described as a startup
 * that never completed, which is what it is.
 */
enum class RenderState {
    /** A child with a non-zero size exists — it drew something. */
    RENDERED,

    /** Empty, but it may still be starting; probe again later. */
    SPLASH,

    /** Empty long after startup finished: the app is stuck. */
    STALLED,
}

object RenderWatchdogPolicy {

    /** First probe: early enough to be useful, late enough to allow a first frame. */
    const val FIRST_PROBE_MS = 1_500L

    /** Second probe: the stall verdict is only allowed from here on. */
    const val SECOND_PROBE_MS = 6_500L

    /**
     * Class-name markers of a legitimate pre-main screen. A match only buys the
     * activity a *delay* — it never prevents the stall verdict forever, so a
     * splash that genuinely hangs is still reported.
     */
    val SPLASH_MARKERS = listOf(
        "Splash", "Loading", "Startup", "Boot", "Init", "Warmup", "Preload",
        "Intro", "KeyImport", "UnityPlayerActivity", "Vungle", "AppLovin",
    )

    fun looksLikeSplash(activityClass: String): Boolean =
        SPLASH_MARKERS.any { activityClass.contains(it, ignoreCase = true) }

    /**
     * @param childCount children of `android.R.id.content`
     * @param stage 1 for the first probe, 2 for the deciding one
     */
    fun classify(
        childCount: Int,
        firstChildWidth: Int,
        firstChildHeight: Int,
        stage: Int,
    ): RenderState {
        if (childCount > 0 && (firstChildWidth > 0 || firstChildHeight > 0)) {
            return RenderState.RENDERED
        }
        return if (stage <= 1) RenderState.SPLASH else RenderState.STALLED
    }

    /**
     * A stall verdict is worthless if the device is thrashing — the probe was
     * starved, not the app. The caller should re-probe instead of reporting.
     */
    fun shouldDeferVerdict(stage: Int, cpuContended: Boolean): Boolean =
        stage > 1 && cpuContended
}
