package com.nuvio.tv.livetv.data

import android.content.Context
import com.nuvio.tv.livetv.record.RecordingStorage
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One saved setting: its name, its kind ([LiveTvBackupFormat] lists them) and its value. */
internal data class BackupEntry(val key: String, val type: String, val value: Any)

/**
 * The backup file: every saved Live TV and Sports setting (playlists, guides, favourites,
 * groups, follows, switches), as plain JSON. Kept apart from the storage code so it can be
 * tested on its own. Nuvio's own profiles and accounts are not in it; those sync through the
 * Nuvio account.
 */
internal object LiveTvBackupFormat {
    const val NAME = "nuvio-fusion-backup"
    const val VERSION = 1

    /** s = text, b = on/off, i = number, l = long number, f/d = decimal, ss = list of text. */
    fun encode(stores: Map<String, List<BackupEntry>>, savedAt: Long, app: String): String {
        val root = JSONObject().put("format", NAME).put("version", VERSION).put("savedAt", savedAt).put("app", app)
        val all = JSONObject()
        for ((store, entries) in stores) {
            val arr = JSONArray()
            for (e in entries) {
                val o = JSONObject().put("k", e.key).put("t", e.type)
                if (e.type == "ss") o.put("v", JSONArray((e.value as Set<*>).map { it.toString() })) else o.put("v", e.value)
                arr.put(o)
            }
            all.put(store, arr)
        }
        return root.put("stores", all).toString()
    }

    /** The settings in a backup, or null when [raw] is not one of ours (or is from a newer app). */
    fun decode(raw: String): Map<String, List<BackupEntry>>? {
        return try {
            val root = JSONObject(raw)
            if (root.optString("format") != NAME || root.optInt("version", 0) !in 1..VERSION) return null
            val all = root.getJSONObject("stores")
            val out = LinkedHashMap<String, List<BackupEntry>>()
            for (store in all.keys()) {
                val arr = all.getJSONArray(store)
                val entries = ArrayList<BackupEntry>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val type = o.getString("t")
                    val value: Any = when (type) {
                        "s" -> o.getString("v")
                        "b" -> o.getBoolean("v")
                        "i" -> o.getInt("v")
                        "l" -> o.getLong("v")
                        "f" -> o.getDouble("v").toFloat()
                        "d" -> o.getDouble("v")
                        "ss" -> o.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                        else -> continue
                    }
                    entries += BackupEntry(o.getString("k"), type, value)
                }
                out[store] = entries
            }
            out
        } catch (e: Exception) {
            null
        }
    }

    /** The file names to delete so only the newest [keep] remain (names sort oldest first). */
    fun oldestToDelete(names: List<String>, keep: Int): List<String> =
        names.sorted().let { if (it.size <= keep) emptyList() else it.take(it.size - keep) }

    fun fileName(at: Long): String =
        "fusion-backup-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(at)) + ".json"
}

/** Where backups are written and found: on this device, and on every USB drive that is plugged in. */
object LiveTvBackupFiles {
    class Found(val file: File, val where: String, val savedAt: Long)

    private const val KEEP = 5

    private fun folders(context: Context): List<Pair<String, File>> =
        RecordingStorage.choices(context).map { it.label to File(it.dir.parentFile ?: it.dir, "backups") }

    /** Writes [json] to every place; returns the names of the places that worked. */
    fun write(context: Context, json: String, now: Long = System.currentTimeMillis()): List<String> {
        val name = LiveTvBackupFormat.fileName(now)
        val done = ArrayList<String>()
        for ((label, dir) in folders(context)) {
            val ok = runCatching {
                dir.mkdirs()
                File(dir, name).writeText(json)
                val old = LiveTvBackupFormat.oldestToDelete(
                    dir.listFiles { f -> f.name.startsWith("fusion-backup-") && f.name.endsWith(".json") }.orEmpty().map { it.name }, KEEP
                )
                old.forEach { File(dir, it).delete() }
            }.isSuccess
            if (ok) done += label
        }
        return done
    }

    /** Every backup found, newest first. */
    fun list(context: Context): List<Found> = folders(context).flatMap { (label, dir) ->
        dir.listFiles { f -> f.isFile && f.name.startsWith("fusion-backup-") && f.name.endsWith(".json") }.orEmpty()
            .map { Found(it, label, it.lastModified()) }
    }.sortedByDescending { it.savedAt }

    fun read(found: Found): String? = runCatching { found.file.readText() }.getOrNull()
}
