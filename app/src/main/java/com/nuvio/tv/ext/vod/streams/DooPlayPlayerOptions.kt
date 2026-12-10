package com.nuvio.tv.ext.vod.streams

import com.nuvio.tv.ext.vod.doooplay.DooPlayParsers

/**
 * One `li.dooplay_player_option` of a DooPlay detail/episode page: the handle the theme's own
 * admin-ajax endpoint needs to hand back the embed URL of that player (`data-post` + `data-nume`
 * + `data-type`), plus the language label the page shows for it.
 */
data class DooPlayPlayerOption(
    val post: String,
    val nume: String,
    val type: String,
    val label: String,
)

/**
 * The `li.dooplay_player_option` regex port of the verified cinemitas flow
 * (`plugins/esencial-providers/dist/cinemitas-v5.js`, `cineOptions`): every player `<li>` the
 * theme renders, minus the ones without a complete data triple and minus the `trailer` pseudo
 * option. Pure String-in/list-out — the JVM tests pin it with real markup.
 */
object DooPlayPlayerOptions {

    /** Label the ported flow answers when the `<li>` carries no readable text. */
    internal const val DEFAULT_LABEL = "Latino"

    private val OPTION = Regex("<li[^>]*class=['\"]dooplay_player_option['\"]([^>]*)>([\\s\\S]*?)</li>")

    /**
     * Every playable option of [html], in page order. An option the page renders without its
     * `data-post`/`data-nume`/`data-type` triple cannot be resolved at all, so it is skipped —
     * the same guard `cineOptions` keeps.
     */
    fun parse(html: String): List<DooPlayPlayerOption> =
        OPTION.findAll(html).mapNotNull { match ->
            val attrs = match.groupValues[1]
            val post = attr(attrs, "data-post") ?: return@mapNotNull null
            val nume = attr(attrs, "data-nume") ?: return@mapNotNull null
            val type = attr(attrs, "data-type") ?: return@mapNotNull null
            if (nume == "trailer") return@mapNotNull null
            DooPlayPlayerOption(
                post = post,
                nume = nume,
                type = type,
                label = DooPlayParsers.clean(match.groupValues[2]).ifEmpty { DEFAULT_LABEL },
            )
        }.toList()

    private fun attr(attrs: String, name: String): String? =
        Regex("$name=['\"]([^'\"]*)['\"]").find(attrs)?.groupValues?.get(1)
}
