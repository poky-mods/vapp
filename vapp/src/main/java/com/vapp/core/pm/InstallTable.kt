package com.vapp.core.pm

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persistent record of every installed clone slot.
 *
 * Stored as one JSON file under the engine root. Writes go through a temp file
 * and a rename so an interrupted install cannot leave a half-written table —
 * this table is the single source of truth for what the container owns.
 */
internal object InstallTable {

    private const val TAG = "VApp.InstallTable"
    private const val FILE_NAME = "packages.json"

    fun load(context: Context): MutableMap<String, GuestPackage> {
        val file = tableFile(context)
        if (!file.exists()) return mutableMapOf()

        val result = mutableMapOf<String, GuestPackage>()
        try {
            val array = JSONArray(file.readText())
            for (index in 0 until array.length()) {
                val guest = fromJson(array.getJSONObject(index))
                result[guest.key] = guest
            }
        } catch (t: Throwable) {
            Log.w(TAG, "install table unreadable, starting empty", t)
        }
        return result
    }

    /** Persist [packages]; true when the table reached disk. */
    fun save(context: Context, packages: Map<String, GuestPackage>): Boolean {
        val file = tableFile(context)
        file.parentFile?.mkdirs()

        val array = JSONArray()
        packages.values.sortedBy { it.key }.forEach { array.put(toJson(it)) }

        val temp = File(file.parentFile, "$FILE_NAME.tmp")
        return try {
            temp.writeText(array.toString())
            if (!temp.renameTo(file)) {
                // Rename can fail across some filesystems; fall back to a copy.
                file.writeText(array.toString())
                temp.delete()
            }
            true
        } catch (t: Throwable) {
            Log.e(TAG, "failed to persist install table", t)
            temp.delete()
            false
        }
    }

    private fun tableFile(context: Context) = File(VPaths.root(context), FILE_NAME)

    private fun toJson(guest: GuestPackage): JSONObject = JSONObject().apply {
        put("packageName", guest.packageName)
        put("userId", guest.userId)
        put("versionCode", guest.versionCode)
        put("versionName", guest.versionName ?: JSONObject.NULL)
        put("label", guest.label)
        put("sourceDir", guest.sourceDir)
        put("dataDir", guest.dataDir)
        put("nativeLibraryDir", guest.nativeLibraryDir)
        put("targetSdk", guest.targetSdk)
        put("minSdk", guest.minSdk)
        put("launchActivity", guest.launchActivity ?: JSONObject.NULL)
        put("applicationClass", guest.applicationClass ?: JSONObject.NULL)
        put("splitDirs", JSONArray(guest.splitDirs))
    }

    private fun fromJson(json: JSONObject): GuestPackage = GuestPackage(
        packageName = json.getString("packageName"),
        userId = json.getInt("userId"),
        versionCode = json.optLong("versionCode"),
        versionName = json.optString("versionName").takeIf { it.isNotEmpty() && it != "null" },
        label = json.optString("label"),
        sourceDir = json.getString("sourceDir"),
        dataDir = json.getString("dataDir"),
        nativeLibraryDir = json.getString("nativeLibraryDir"),
        targetSdk = json.optInt("targetSdk"),
        minSdk = json.optInt("minSdk"),
        launchActivity = json.optString("launchActivity").takeIf { it.isNotEmpty() && it != "null" },
        // Absent in tables written before Stage 7; the guest then uses the default.
        applicationClass = json.optString("applicationClass").takeIf { it.isNotEmpty() && it != "null" },
        splitDirs = json.optJSONArray("splitDirs")?.let { array ->
            (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotEmpty) }
        } ?: emptyList(),
    )
}
