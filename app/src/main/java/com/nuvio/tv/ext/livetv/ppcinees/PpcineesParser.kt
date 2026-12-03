package com.nuvio.tv.ext.livetv.ppcinees

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Un ítem de un `search/result`: los cuatro campos que el catálogo necesita para reconocer un título. */
internal data class PpcineesVodItem(
    val id: String,
    val name: String,
    val year: String,
    val pic: String,
)

/**
 * Una entrada reproducible de un `info_new`. [isP2p] es una pista: la URL del CDN reproduce de
 * las dos formas.
 *
 * [title] y [collection] son cómo el portal numera una entrada de `vod_collection`: para un
 * episodio de serie, `title` es su número en texto (`"7"`) y `collection` es el mismo número como
 * entero. Para una película la colección tiene una sola entrada y el número no significa nada, así
 * que elegir el episodio es trabajo de la capa de mapeo y nunca del parser.
 *
 * Se llama `Entry` y no `Source` porque `PpcineesVodSource` es la fuente nativa que el pipeline de
 * streams inyecta ([com.nuvio.tv.ext.livetv.domain.NativeVodSource]); dos "Source" en el mismo
 * paquete se leerían como el mismo concepto.
 */
internal data class PpcineesVodEntry(
    val url: String,
    val isP2p: Boolean,
    val title: String = "",
    val collection: Int? = null,
)

/** La respuesta de `info_new` para un `vod_id`. */
internal data class PpcineesVodInfo(
    val name: String,
    val sources: List<PpcineesVodEntry>,
)

/**
 * Las dos formas de payload que el cliente lee, directo del JSON DESCIFRADO.
 *
 * `search/result` contesta `result[]` (`id`, `vod_name`, `vod_year`, `vod_pic`) y `vod/info_new`
 * contesta un objeto `result` cuyas entradas reproducibles viven bajo `vod_collection[]`
 * (`vod_url`, `is_p2p`). El portal es indulgente de formas que importan: una clave puede faltar, un
 * int puede llegar como string, `is_p2p` es un int donde 1 significa p2p y el número de episodio
 * viaja como texto en `title` y como entero en `collection`. Todo acá lo tolera y
 * devuelve "nada" en vez de lanzar, así que una respuesta malformada nunca rompe una búsqueda.
 *
 * El orden se preserva: elegir el ítem correcto por nombre y año es trabajo de la capa de mapeo,
 * no del parser.
 */
internal object PpcineesParser {

    /** `result[]` como ítems. Una respuesta sin `result` (un código de error) no da ítems. */
    fun parseSearch(json: String): List<PpcineesVodItem> {
        val result = resultOf(json) as? JsonArray ?: return emptyList()
        return result.mapNotNull { element -> (element as? JsonObject)?.let(::itemOf) }
    }

    /** La respuesta de `info_new`, o `null` cuando el cuerpo no es un objeto `result`. */
    fun parseInfo(json: String): PpcineesVodInfo? {
        val result = resultOf(json) as? JsonObject ?: return null
        val collections = result["vod_collection"] as? JsonArray
        return PpcineesVodInfo(
            name = result.text("vod_name"),
            // An entry the portal lists but does not serve (no `vod_url`) is dropped here: handing
            // back an empty url would turn it into an opaque player error further down.
            sources = collections.orEmpty().mapNotNull { element -> (element as? JsonObject)?.let(::entryOf) },
        )
    }

    /**
     * UNA entrada de `vod_collection` como source, o `null` cuando no trae url.
     *
     * También es la forma que usa un llamador para re-parsear una entrada que ya tiene.
     */
    fun parseEntry(json: String): PpcineesVodEntry? =
        (elementOf(json) as? JsonObject)?.let(::entryOf)

    private fun entryOf(entry: JsonObject): PpcineesVodEntry? {
        val url = entry.text("vod_url")
        if (url.isBlank()) return null
        return PpcineesVodEntry(
            url = url,
            isP2p = entry.int("is_p2p") == 1,
            // The episode number travels as text in `title` and as an int in `collection`; the
            // selection reads `title` first and only falls back to `collection`.
            title = entry.text("title"),
            collection = entry.int("collection"),
        )
    }

    private fun itemOf(entry: JsonObject): PpcineesVodItem =
        PpcineesVodItem(
            id = entry.text("id"),
            name = entry.text("vod_name"),
            year = entry.text("vod_year"),
            pic = entry.text("vod_pic"),
        )

    /** El miembro `result` de un sobre, o `null` cuando el cuerpo no es el JSON de este protocolo. */
    private fun resultOf(json: String): JsonElement? = (elementOf(json) as? JsonObject)?.get("result")

    private fun elementOf(json: String): JsonElement? =
        runCatching { Json.parseToJsonElement(json) }.getOrNull()

    /** Un miembro como texto, sea cual sea la forma primitiva en que llegó: ausente o null es "". */
    private fun JsonObject.text(key: String): String =
        ((this[key] as? JsonPrimitive)?.contentOrNull ?: "").trim()

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.toIntOrNull()
}
