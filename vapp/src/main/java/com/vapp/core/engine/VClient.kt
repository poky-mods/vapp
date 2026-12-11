package com.vapp.core.engine

/**
 * Identity of the guest that the *current thread* is serving.
 *
 * A single process can host more than one clone, and guest code calls framework
 * methods from arbitrary threads, so the identity lives in a thread-local and is
 * re-applied whenever a guest entry point is entered (activity, service,
 * provider, receiver).
 */
internal object VClient {

    /** One guest instance: which package runs, and under which clone slot. */
    data class Identity(
        val packageName: String,
        val userId: Int,
        val processName: String,
    )

    private val identity = ThreadLocal<Identity?>()

    @Volatile
    var isMainProcess: Boolean = false
        private set

    @Volatile
    var hostPackageName: String? = null
        private set

    /** Current guest identity, or null when the calling thread is host code. */
    val current: Identity?
        get() = identity.get()

    /** True when the calling thread is executing guest code. */
    val isGuest: Boolean
        get() = identity.get() != null

    fun attach(identity: Identity) {
        this.identity.set(identity)
    }

    fun detach() {
        identity.remove()
    }

    fun markMainProcess(hostPackage: String) {
        hostPackageName = hostPackage
        isMainProcess = true
    }

    /** Run [block] with [identity] attached, restoring the previous one after. */
    inline fun <T> withIdentity(identity: Identity, block: () -> T): T {
        val previous = current
        attach(identity)
        return try {
            block()
        } finally {
            if (previous != null) attach(previous) else detach()
        }
    }
}
