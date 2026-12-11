package com.vapp.core.policy

/**
 * Maps between a guest's view of shared storage and its per-slot sandbox.
 *
 * Without this, every clone of a package sees the *same* `/sdcard` and therefore
 * the same save files, downloads and caches — which is precisely the thing two
 * clones are supposed to keep apart. The mapping is a prefix substitution:
 *
 *     /sdcard/save.dat                     (what the guest asks for)
 *     <slot>/external/save.dat             (where it actually lives)
 *
 * Pure and JVM-tested because it is easy to get subtly wrong: a naive
 * `path.contains("/sdcard")` also rewrites `/data/data/x/sdcard_backup`, and a
 * prefix replace that runs twice produces `<slot>/external/external/...`.
 */
object StoragePathPolicy {

    /**
     * Paths that mean "shared storage" to an app. Ordered longest-first so
     * `/storage/emulated/0` is matched before the shorter `/storage/emulated`
     * style entries cannot shadow it.
     */
    val EXTERNAL_ROOTS = listOf(
        "/storage/emulated/0",
        "/storage/self/primary",
        "/mnt/sdcard",
        "/sdcard",
    )

    fun isExternalPath(path: String): Boolean =
        rootOf(path) != null

    /** The matching external root for [path], or null when it is not external. */
    private fun rootOf(path: String): String? {
        val candidate = EXTERNAL_ROOTS.firstOrNull { root ->
            path == root || path.startsWith("$root/")
        } ?: return null
        return candidate
    }

    /**
     * Guest path -> sandbox path.
     *
     * Returns [path] unchanged when it is not an external path, or when it is
     * already inside [sandboxRoot] — the second condition is what makes applying
     * the rewrite twice harmless.
     */
    fun toSandbox(path: String, sandboxRoot: String): String {
        if (sandboxRoot.isBlank()) return path
        val normalizedRoot = sandboxRoot.trimEnd('/')
        if (path == normalizedRoot || path.startsWith("$normalizedRoot/")) return path

        val root = rootOf(path) ?: return path
        val remainder = path.removePrefix(root)
        return normalizedRoot + remainder
    }

    /**
     * Sandbox path -> guest path.
     *
     * Used when a path crosses back into guest code (for example from a file
     * the framework resolved internally): the guest must see `/sdcard/...`, not
     * the container's private directory.
     */
    fun toGuest(path: String, sandboxRoot: String): String {
        if (sandboxRoot.isBlank()) return path
        val normalizedRoot = sandboxRoot.trimEnd('/')
        if (path != normalizedRoot && !path.startsWith("$normalizedRoot/")) return path

        val remainder = path.removePrefix(normalizedRoot)
        return EXTERNAL_ROOTS.first() + remainder
    }

    /** True when [path] is inside [sandboxRoot]. */
    fun isInside(path: String, sandboxRoot: String): Boolean {
        if (sandboxRoot.isBlank()) return false
        val normalizedRoot = sandboxRoot.trimEnd('/')
        return path == normalizedRoot || path.startsWith("$normalizedRoot/")
    }
}
