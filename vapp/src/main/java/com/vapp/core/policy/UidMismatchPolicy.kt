package com.vapp.core.policy

/**
 * Classifies `system_server` rejections that are a normal consequence of running
 * a clone, as opposed to a bug.
 *
 * When guest code calls a system service, the call arrives with the *host* uid
 * but the *guest* package name. Several services (JobScheduler, AppWidget,
 * Shortcut, Alarm, Notification) cross-check those two and throw because they
 * disagree — legitimately, from their point of view. The right response is to
 * absorb the call and continue, not to crash the guest.
 *
 * The check is name- and message-based because the exception types live in
 * `android.*` and this file must stay runnable on a plain JVM.
 */
object UidMismatchPolicy {

    private val RECOVERABLE_TYPES = setOf(
        "android.os.RemoteException",
        "java.lang.SecurityException",
        // JobScheduler and friends throw this for "uid N cannot schedule job in
        // <guest pkg>" — a container-caused complaint, not a guest bug.
        "java.lang.IllegalArgumentException",
    )

    /** Phrases system services use when the caller's uid does not own the package. */
    private val RECOVERABLE_MARKERS = listOf(
        "cannot schedule job",
        "does not belong to",
        "package name mismatch",
        "unknown package",
        "not owned by",
        "verifyCallingPackage",
        "uid ",
        "not allowed to start service",
        "Permission Denial",
    )

    /**
     * True when the throwable is a platform complaint about caller identity,
     * i.e. something the container causes and can safely report-and-ignore.
     *
     * Deliberately conservative: an unknown exception type is *not* recoverable,
     * so a genuine `NullPointerException` in guest code is never swallowed.
     */
    fun isRecoverable(typeName: String, message: String?): Boolean {
        if (typeName !in RECOVERABLE_TYPES) return false
        val text = message.orEmpty()
        if (text.isEmpty()) return false
        return RECOVERABLE_MARKERS.any { text.contains(it, ignoreCase = true) }
    }

    fun isRecoverable(throwable: Throwable): Boolean =
        isRecoverable(throwable.javaClass.name, throwable.message)

    /**
     * Services that reject guest-originated work outright and are therefore
     * better answered locally than forwarded.
     */
    val LOCAL_ONLY_SERVICES = setOf("jobscheduler", "appwidget", "shortcut", "alarm")
}
