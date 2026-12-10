package com.nuvio.tv.ext.vod.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * The HTTP edge every esencialvod catalog fetches through: ONE seam the parsers test against —
 * the parsers are pure String-in/model-out functions, and only this layer touches the network.
 *
 * The answer is the exact response shape the scraping contract needs: status code + body, with
 * [finalUrl] after redirects (the DooPlay sites redirect `www?`/trailing-slash variants, and the
 * follow-up calls must reuse the host that actually served the page).
 */
interface EsencialVodHttp {

    /** Fetches [url] and answers its body, or throws on transport failure (caller maps to NetworkError). */
    suspend fun get(url: String, headers: Map<String, String> = emptyMap()): EsencialVodHttpResponse

    /**
     * Form-POSTs [formBody] (already encoded `a=1&b=2`) and answers the response, or throws on
     * transport failure. The DooPlay player endpoint (`doo_player_ajax`) needs it.
     *
     * Default: NOT supported — an edge that only GETs throws; its caller maps the throw to its
     * own typed failure. Only the production edge below implements it, so the existing read-only
     * fakes keep compiling untouched.
     */
    suspend fun post(
        url: String,
        formBody: String,
        headers: Map<String, String> = emptyMap(),
    ): EsencialVodHttpResponse = throw UnsupportedOperationException("this edge cannot POST")
}

data class EsencialVodHttpResponse(
    val code: Int,
    val body: String,
    /** The URL after following redirects; same as [get]'s url when no redirect happened. */
    val finalUrl: String = "",
)

/** The production edge: one shared OkHttpClient per instance, browser-ish default headers. */
class EsencialVodHttpOkHttp(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) : EsencialVodHttp {

    override suspend fun get(url: String, headers: Map<String, String>): EsencialVodHttpResponse =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", DEFAULT_USER_AGENT)
                .header("Accept", DEFAULT_ACCEPT)
                .apply {
                    for ((name, value) in headers) header(name, value)
                }
                .build()
            client.newCall(request).execute().use { response ->
                EsencialVodHttpResponse(
                    code = response.code,
                    body = response.body?.string().orEmpty(),
                    finalUrl = response.request.url.toString(),
                )
            }
        }

    override suspend fun post(
        url: String,
        formBody: String,
        headers: Map<String, String>,
    ): EsencialVodHttpResponse =
        withContext(Dispatchers.IO) {
            val body = formBody.toRequestBody("application/x-www-form-urlencoded".toMediaType())
            val request = Request.Builder()
                .url(url)
                .post(body)
                .header("User-Agent", DEFAULT_USER_AGENT)
                .apply {
                    for ((name, value) in headers) header(name, value)
                }
                .build()
            client.newCall(request).execute().use { response ->
                EsencialVodHttpResponse(
                    code = response.code,
                    body = response.body?.string().orEmpty(),
                    finalUrl = response.request.url.toString(),
                )
            }
        }

    private companion object {
        /** A normal desktop browser UA: the DooPlay WAFs reject the default OkHttp UA outright. */
        const val DEFAULT_USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64; rv:124.0) Gecko/20100101 Firefox/124.0"
        const val DEFAULT_ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
    }
}
