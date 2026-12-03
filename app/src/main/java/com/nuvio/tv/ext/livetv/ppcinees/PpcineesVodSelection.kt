package com.nuvio.tv.ext.livetv.ppcinees

import com.nuvio.tv.ext.livetv.magis.magisFoldDiacritics
import com.nuvio.tv.ext.livetv.magis.magisTokens
import kotlin.math.abs

/**
 * TMDB → `vod_id` (S5): cuál ítem de una respuesta `kw` es el título que el usuario eligió.
 *
 * El buscador del portal es difuso a propósito. Pedir "Camino hacia el terror" contesta la película
 * y las dos secuelas, y las tres CUBREN el título pedido completo (sus nombres contienen todos los
 * tokens), así que un score de cobertura solo felizmente reproduciría "parte 3". Las reglas de
 * abajo son toda la decisión, y el orden importa:
 *
 *  1. COBERTURA del título pedido desde [titles] (localizado y original) tiene que llegar a
 *     [PCCINEES_MIN_COVERAGE] — un candidato único y débil se rechaza, y el llamador pasa al
 *     siguiente título.
 *  2. Compuerta de AÑO: cuando tanto el pedido como el candidato traen año, pueden diferir a lo
 *     sumo [PCCINEES_MAX_YEAR_DRIFT] (corrimiento de fecha de estreno entre TMDB y el portal). Un
 *     año NO VERIFICABLE (sin `vod_year`) nunca rechaza — la compuerta sólo dispara con evidencia.
 *  3. Entre los sobrevivientes un título EXACTO normalizado le gana a uno más largo ("Camino hacia
 *     el terror" sobre "Camino hacia el terror 2: Final mortal"), después la cobertura, después el
 *     año exacto.
 *
 * `null` cuando nada pasa: mejor nada que otra película.
 *
 * La normalización es la del módulo (`magis/MagisVodSelection.kt`: [magisFoldDiacritics] pliega los
 * acentos latinos, [magisTokens] se queda con las corridas alfanuméricas), así que las dos fuentes
 * nativas coinciden en qué significa "el mismo título".
 */
internal const val PCCINEES_MIN_COVERAGE = 0.6

/** Cuántos años puede correrse el `vod_year` del portal respecto del año de estreno de TMDB. */
internal const val PCCINEES_MAX_YEAR_DRIFT = 1

/** Forma de comparación insensible a acentos y puntuación: `Amélie (2001)` → `amelie 2001`. */
internal fun ppcineesNormalizedTitle(value: String): String =
    NON_ALPHANUMERIC.replace(magisFoldDiacritics(value.lowercase()), " ").trim()

/** El mejor ítem corroborado de [items] para [titles], o `null` cuando ninguno está suficientemente cerca. */
internal fun ppcineesSelectItem(
    items: List<PpcineesVodItem>,
    titles: List<String>,
    year: Int?,
): PpcineesVodItem? {
    if (items.isEmpty()) return null
    val wanted = titles.map { it.trim() }.filter { it.isNotEmpty() }
    if (wanted.isEmpty()) return null
    val wantedTokens = wanted.map { magisTokens(it) }.filter { it.isNotEmpty() }
    // A title with no token of 3+ characters ("x 12") carries no evidence at all.
    if (wantedTokens.isEmpty()) return null
    val wantedNames = wanted.map { ppcineesNormalizedTitle(it) }.toSet()

    return items
        .mapNotNull { item -> scored(item, wantedTokens, wantedNames, year) }
        .maxWithOrNull(compareBy { it.second })
        ?.first
}

/** [item] con su score, o `null` cuando el ítem no pasa una compuerta. Los scores más altos ganan. */
private fun scored(
    item: PpcineesVodItem,
    wantedTokens: List<Set<String>>,
    wantedNames: Set<String>,
    year: Int?,
): Pair<PpcineesVodItem, Double>? {
    val itemTokens = magisTokens(item.name)
    val coverage = wantedTokens.maxOfOrNull { wanted ->
        wanted.count { itemTokens.contains(it) }.toDouble() / wanted.size
    } ?: 0.0
    if (coverage < PCCINEES_MIN_COVERAGE) return null

    val itemYear = item.year.trim().take(4).toIntOrNull()
    if (year != null && itemYear != null && abs(itemYear - year) > PCCINEES_MAX_YEAR_DRIFT) return null

    val exactName = if (ppcineesNormalizedTitle(item.name) in wantedNames) EXACT_NAME else 0.0
    val exactYear = if (year != null && itemYear == year) EXACT_YEAR else 0.0
    return item to (exactName + coverage + exactYear)
}

/** Pesos que mantienen legible el orden de las reglas: nombre, después cobertura, después año. */
private const val EXACT_NAME = 1000.0
private const val EXACT_YEAR = 10.0

private val NON_ALPHANUMERIC = Regex("[^a-z0-9]+")
