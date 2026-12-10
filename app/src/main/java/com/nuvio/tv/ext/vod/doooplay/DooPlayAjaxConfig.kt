package com.nuvio.tv.ext.vod.doooplay

/**
 * The DooPlay theme's runtime AJAX config, decoded from the base64 data-script LiteSpeed inlines
 * in every page — the nonce is NOT visible to a plain text search of the HTML (the verified
 * Python port note: `var dtGonza={...}` inside `src="data:text/javascript;base64,…"`.
 */
data class DooPlayAjaxConfig(
    /** The search endpoint, e.g. `https://cinemitas.org/wp-json/dooplay/search/`. */
    val api: String,

    /** The per-load nonce the endpoint demands alongside `keyword`. */
    val nonce: String,
)
