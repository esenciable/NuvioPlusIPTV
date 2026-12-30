package com.nuvio.tv.livetv.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** How well the guide covers the channels, worked out at the end of each guide match (see "Guide Health" in Settings). */
data class GuideHealth(
    val at: Long,
    val total: Int,
    val covered: Int,
    val guides: List<GuideLine>,
    /** The groups with the smallest share of channels that have a guide. */
    val groups: List<GroupLine>,
    /** Sports channels with no guide ("name" or "name x12" for a numbered run). */
    val missingSports: List<String>
) {
    data class GuideLine(val name: String, val yours: Boolean, val channels: Int, val withListings: Int, val used: Int)
    data class GroupLine(val name: String, val total: Int, val covered: Int)

    val percent: Int get() = if (total == 0) 0 else (covered * 100) / total

    fun toJson(): String = JSONObject()
        .put("at", at).put("total", total).put("covered", covered)
        .put("guides", JSONArray(guides.map {
            JSONObject().put("n", it.name).put("y", it.yours).put("c", it.channels).put("l", it.withListings).put("u", it.used)
        }))
        .put("groups", JSONArray(groups.map { JSONObject().put("n", it.name).put("t", it.total).put("c", it.covered) }))
        .put("missing", JSONArray(missingSports))
        .toString()

    companion object {
        fun fromJson(raw: String): GuideHealth? = runCatching {
            val o = JSONObject(raw)
            fun <T> arr(key: String, f: (JSONObject) -> T): List<T> =
                o.optJSONArray(key)?.let { a -> (0 until a.length()).map { f(a.getJSONObject(it)) } } ?: emptyList()
            GuideHealth(
                at = o.getLong("at"), total = o.getInt("total"), covered = o.getInt("covered"),
                guides = arr("guides") { GuideLine(it.getString("n"), it.optBoolean("y"), it.optInt("c"), it.optInt("l"), it.optInt("u")) },
                groups = arr("groups") { GroupLine(it.getString("n"), it.optInt("t"), it.optInt("c")) },
                missingSports = o.optJSONArray("missing")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
            )
        }.getOrNull()
    }
}

/** The latest [GuideHealth], kept in a small file so it's there after a restart too. */
object GuideHealthStore {
    private val _state = MutableStateFlow<GuideHealth?>(null)
    val state: StateFlow<GuideHealth?> = _state

    private fun file(filesDir: File) = File(File(filesDir, "livetv"), "guide_health.json")

    fun save(filesDir: File, health: GuideHealth) {
        _state.value = health
        runCatching { file(filesDir).also { it.parentFile?.mkdirs() }.writeText(health.toJson()) }
    }

    /** Reads the saved copy when nothing has been worked out yet this session. */
    fun ensureLoaded(filesDir: File) {
        if (_state.value != null) return
        runCatching { file(filesDir).takeIf { it.exists() }?.readText() }.getOrNull()
            ?.let { GuideHealth.fromJson(it) }?.let { _state.value = it }
    }
}
