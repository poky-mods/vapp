package com.vapp.core.pm

import java.io.File

/**
 * Per-slot directory layout.
 *
 * A clone must never see another clone's files, so every path a guest can ask
 * for is created here once, at runtime start, and handed out by `VContext`.
 * Nothing in the engine ever writes to the host's own data directories.
 */
internal object GuestDirs {

    private val SUBDIRS = listOf(
        "files",
        "cache",
        "code_cache",
        "databases",
        "shared_prefs",
        "no_backup",
        "app_textures",
        "app_webview",
    )

    /** Create the whole layout for [guest] and return its root. */
    fun ensure(guest: GuestPackage): File {
        val root = File(guest.dataDir).apply { mkdirs() }
        SUBDIRS.forEach { File(root, it).mkdirs() }
        File(guest.nativeLibraryDir).mkdirs()
        return root
    }

    fun files(guest: GuestPackage): File = dir(guest, "files")

    fun cache(guest: GuestPackage): File = dir(guest, "cache")

    fun codeCache(guest: GuestPackage): File = dir(guest, "code_cache")

    fun noBackup(guest: GuestPackage): File = dir(guest, "no_backup")

    fun dir(guest: GuestPackage, name: String): File =
        File(guest.dataDir, name).apply { mkdirs() }

    fun database(guest: GuestPackage, name: String): File =
        File(dir(guest, "databases"), name).apply { parentFile?.mkdirs() }

    /** Sandboxed stand-in for `/sdcard/Android/data/<pkg>/...`. */
    fun external(guest: GuestPackage, type: String?): File =
        File(dir(guest, "external"), type ?: "").apply { mkdirs() }

    fun externalCache(guest: GuestPackage): File = dir(guest, "external_cache")

    fun obb(guest: GuestPackage): File = dir(guest, "obb")
}
