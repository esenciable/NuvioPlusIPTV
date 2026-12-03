package com.nuvio.tv.ext.livetv.ppcinees

import com.nuvio.tv.ext.livetv.magis.magisFoldDiacritics

/**
 * TMDB → `vod_id`: cuál ítem de una respuesta `kw` es el título que el usuario eligió.
 *
 * El buscador del portal es difuso a propósito. Pedir "Obsesión" contesta "Prohibida Obsesión -
 * Temporada 1" (del MISMO año que la película) antes que la película, y pedir "Camino hacia el
 * terror" contesta también las secuelas. Cualquier puntaje de parecido reproduce el bug: la
 * entrada equivocada comparte el título completo, así que la única evidencia que distingue al
 * título que el usuario eligió es la EXACTITUD. Las reglas son toda la decisión, y el orden importa:
 *
 *  1. TÍTULO EXACTO: el nombre del candidato, normalizado (minúsculas, sin acentos ni puntuación),
 *     tiene que ser IGUAL al pedido — o igual después de quitarle su sufijo " - Temporada N", que
 *     no convierte una entrada de temporada en otra película. No hay "parecido" ni cobertura de
 *     tokens.
 *  2. AÑO EXACTO: cuando el candidato trae `vod_year` Y el pedido lo conoce, tienen que ser el
 *     MISMO año. Un año no verificable (sin `vod_year`, o TMDB sin fecha) no rechaza — la compuerta
 *     sólo dispara con evidencia — y tampoco se tolera ±1.
 *  3. PRIORIDAD: [ppcineesSelectItem] recibe los títulos en orden de prioridad (localizado primero,
 *     original después), así que el localizado le gana al original; entre iguales gana el candidato
 *     que además confirma el año. El orden del portal no decide nada.
 *
 * `null` cuando nada pasa: mejor nada que otra película.
 *
 * La normalización es la del módulo (`magis/MagisVodSelection.kt`: [magisFoldDiacritics] pliega los
 * acentos latinos), así que las dos fuentes nativas coinciden en qué significa "el mismo título".
 */

/** Forma de comparación insensible a acentos y puntuación: `Amélie (2001)` → `amelie 2001`. */
internal fun ppcineesNormalizedTitle(value: String): String =
    NON_ALPHANUMERIC.replace(magisFoldDiacritics(value.lowercase()), " ").trim()

/**
 * El título sin su sufijo de temporada, normalizado: `"Tulsa King - Temporada 4"` → `"tulsa king"`.
 *
 * Es la forma en que el portal publica una temporada como una entrada propia, así que la MISMA
 * serie y su temporada comparan igual que el título pedido.
 */
internal fun ppcineesBaseTitle(value: String): String =
    ppcineesNormalizedTitle(SEASON_SUFFIX.replace(value, " "))

/** La temporada que anuncia el nombre de una entrada, o `null` cuando el nombre no anuncia ninguna. */
internal fun ppcineesSeasonOfName(value: String): Int? =
    SEASON_SUFFIX.find(value)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }

/**
 * El mejor ítem corroborado de [items] para [titles] (en orden de prioridad), o `null` cuando
 * ninguno es exactamente ese título.
 */
internal fun ppcineesSelectItem(
    items: List<PpcineesVodItem>,
    titles: List<String>,
    year: Int?,
): PpcineesVodItem? =
    ppcineesRank(items, titles) { item ->
        val itemYear = ppcineesYearOf(item)
        // The gate only fires on evidence: an unknown year on either side never rejects.
        if (year != null && itemYear != null && itemYear != year) return@ppcineesRank null
        itemYear != null && itemYear == year
    }?.item

/**
 * La entrada `"<Serie> - Temporada <season>"` de [items], o `null` cuando el portal no la lista.
 *
 * La temporada tiene que salir del NOMBRE de la entrada: es la única forma de corroborarla contra
 * el pedido. Una entrada que no anuncia temporada sólo se acepta para la temporada 1 cuando su
 * `vod_year` es el año que el lookup publica para la serie (el del primer aire, que es el de la
 * temporada 1); para cualquier otra temporada no hay con qué comparar y adivinar es reproducir otra
 * temporada, así que contesta `null`.
 */
internal fun ppcineesSelectSeasonItem(
    items: List<PpcineesVodItem>,
    titles: List<String>,
    season: Int,
    seriesYear: Int?,
): PpcineesVodItem? {
    if (season <= 0) return null
    return ppcineesRank(items, titles) { item ->
        if (ppcineesSeasonOf(item, season, seriesYear) != season) return@ppcineesRank null
        val itemYear = ppcineesYearOf(item)
        seriesYear != null && itemYear == seriesYear
    }?.item
}

/**
 * El número de episodio que anuncia una entrada de `vod_collection`: su `title` (el portal lo
 * publica como el número en texto: `"7"`) o, cuando el título no es un número, `collection`.
 */
internal fun ppcineesEpisodeOf(entry: PpcineesVodEntry): Int? =
    entry.title.trim().toIntOrNull()?.takeIf { it > 0 } ?: entry.collection?.takeIf { it > 0 }

/**
 * La entrada de `vod_collection` cuyo número es [episode], o `null` — nunca otro episodio.
 *
 * Un episodio que la temporada no tiene NO se aproxima: devolver el primero es exactamente el bug
 * que este flujo no puede permitirse.
 */
internal fun ppcineesSelectEpisode(entries: List<PpcineesVodEntry>, episode: Int): PpcineesVodEntry? {
    if (episode <= 0) return null
    return entries.firstOrNull { ppcineesEpisodeOf(it) == episode }
}

/** [item] con la prioridad del título que lo nombró y si además confirma el año. */
private data class PpcineesRanked(
    val item: PpcineesVodItem,
    val priority: Int,
    val confirmsYear: Boolean,
)

/**
 * El ranking compartido por la película y la temporada: [confirm] devuelve si el ítem corrobora el
 * año (`true`/`false`), o `null` cuando el ítem no es un candidato (título distinto, año que no
 * cierra, temporada que no es la pedida). Gana la prioridad de título y después el año confirmado;
 * el orden del portal queda como último desempate.
 */
private inline fun ppcineesRank(
    items: List<PpcineesVodItem>,
    titles: List<String>,
    confirm: (PpcineesVodItem) -> Boolean?,
): PpcineesRanked? {
    if (items.isEmpty()) return null
    val wanted = titles.map(::ppcineesBaseTitle).filter { it.isNotEmpty() }.distinct()
    if (wanted.isEmpty()) return null
    return items
        .mapNotNull { item ->
            val priority = wanted.indexOf(ppcineesBaseTitle(item.name))
            if (priority < 0) return@mapNotNull null
            val confirmsYear = confirm(item) ?: return@mapNotNull null
            PpcineesRanked(item, priority, confirmsYear)
        }
        .minWithOrNull(compareBy({ it.priority }, { !it.confirmsYear }))
}

/** La temporada de [item]: la que anuncia su nombre, o la 1 corroborada por el año del primer aire. */
private fun ppcineesSeasonOf(item: PpcineesVodItem, season: Int, seriesYear: Int?): Int? {
    ppcineesSeasonOfName(item.name)?.let { return it }
    if (season != 1 || seriesYear == null) return null
    return 1.takeIf { ppcineesYearOf(item) == seriesYear }
}

/** El `vod_year` del ítem como año, o `null` cuando el portal no lo trae. */
private fun ppcineesYearOf(item: PpcineesVodItem): Int? =
    item.year.trim().take(4).toIntOrNull()?.takeIf { it > 0 }

/**
 * El sufijo de temporada que el portal agrega al nombre de una serie: `" - Temporada 4"`.
 *
 * Se aplica sobre el nombre CRUDO (antes de normalizar) porque la puntuación y las mayúsculas son
 * parte de cómo lo publica el portal; la normalización viene después, en [ppcineesBaseTitle].
 */
private val SEASON_SUFFIX = Regex("""(?i)\s*(?:[-–—:]\s*)?temporada\s+(\d{1,3})\s*$""")

private val NON_ALPHANUMERIC = Regex("[^a-z0-9]+")
