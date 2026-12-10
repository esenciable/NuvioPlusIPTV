package com.nuvio.tv.ext.vod.domain

/**
 * Result of a call to one esencialvod catalog source. The same three-way failure contract the
 * Magis portal client keeps ([com.nuvio.tv.ext.livetv.magis.MagisResult]), adapted to HTML
 * scraping: a site that answered and said "404" is a different failure from a site that didn't
 * answer, and both are different from a site whose HTML the parser doesn't understand anymore
 * (the last one is the only one that means the port itself needs fixing).
 */
sealed class EsencialVodResult<out T> {
    data class Ok<out T>(val data: T) : EsencialVodResult<T>()

    /** The site answered with a non-success HTTP status (404, 403 WAF, 5xx). */
    data class HttpError(val code: Int) : EsencialVodResult<Nothing>()

    /** The site didn't answer (timeout, DNS, TLS, or a body no parser can touch). */
    data class NetworkError(val cause: Throwable) : EsencialVodResult<Nothing>()

    /** The site answered 200 but the HTML stopped matching what the parser expects. */
    data class ParseError(val reason: String) : EsencialVodResult<Nothing>()

    /** The data if it was [Ok], `null` if not. */
    fun getOrNull(): T? = if (this is Ok<T>) data else null

    /** Maps the data while keeping the error as-is. */
    inline fun <R> map(transform: (T) -> R): EsencialVodResult<R> = when (this) {
        is Ok<T> -> Ok(transform(data))
        is HttpError -> this
        is NetworkError -> this
        is ParseError -> this
    }
}
