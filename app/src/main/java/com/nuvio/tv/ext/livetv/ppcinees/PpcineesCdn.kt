package com.nuvio.tv.ext.livetv.ppcinees

/**
 * La segunda compuerta del CDN (S3): el master entrega sus segmentos RELATIVOS y sin firmar
 * (`0000.ts?sz=…&m8=…`), y toda request de media contesta 403 si no lleva
 * `?wsSecret=<md5>&wsTime=<hex(unix_seconds)>` y `User-Agent: Mozi`.
 *
 * Sólo la app puede arreglar esto: un playlist no puede firmar sus propios segmentos, así que el
 * player reescribe cada URL al abrirla
 * ([com.nuvio.tv.ext.livetv.player.PpcineesCdnDataSourceFactory]) y la reescritura en sí vive
 * ACÁ, como función pura de strings — sin `Uri`, sin Media3: testeable offline.
 *
 * La fórmula es [PpcineesProtocol.cdnToken] y la entrada es sólo el pathname en forma origin: sin
 * scheme, sin host, sin query. Por eso esto no puede ser un URL builder y tiene que parsear.
 *
 * Lista de hosts: el portal sirve su media desde `<subdominio>.j5t2n.com` (capturado:
 * `79d0c.j5t2n.com`, tanto para la media `/vod/…` como para los posters `/img/…`). Una request a
 * cualquier otro host vuelve SIN CAMBIOS — las URLs firmadas de un addon no tienen que ganarse un
 * `wsTime` extra. Si el portal muda su CDN, el dominio va en [CDN_DOMAINS] y en ningún otro lado.
 */
internal object PpcineesCdn {

    /** El único agente que acepta el CDN en una request de media firmada. */
    const val USER_AGENT = PpcineesProtocol.CDN_USER_AGENT

    /** Dominios cuyos hosts son el CDN de media del portal (`*.j5t2n.com`). */
    private val CDN_DOMAINS = listOf("j5t2n.com")

    /** True cuando [url] apunta a un host del CDN, o sea cuando necesita el token. */
    fun isCdnUrl(url: String): Boolean = parse(url)?.let { isCdnHost(it.host) } == true

    /** True para los hosts del CDN y sus subdominios, false para un sufijo parecido. */
    fun isCdnHost(host: String): Boolean {
        val clean = host.trim().lowercase().trimEnd('.')
        if (clean.isEmpty()) return false
        return CDN_DOMAINS.any { domain -> clean == domain || clean.endsWith(".$domain") }
    }

    /**
     * [url] con un par `wsSecret`/`wsTime` fresco, o [url] intacta cuando no es una request al CDN.
     *
     * El par se REEMPLAZA cuando ya hay uno, así que firmar una URL ya firmada (lo que hacen un
     * seek o una reapertura) deja un par, no dos, y el mismo [nowSeconds] da siempre los mismos
     * bytes.
     */
    fun signedUrl(url: String, nowSeconds: Long): String {
        val parts = parse(url) ?: return url
        if (!isCdnHost(parts.host)) return url
        val token = PpcineesProtocol.cdnToken(parts.path, nowSeconds)
        val kept = parts.query
            .split('&')
            .filter { it.isNotEmpty() && !it.startsWith(WS_SECRET) && !it.startsWith(WS_TIME) }
        val query = (kept + token.split('&')).joinToString("&")
        return parts.prefix + parts.path + "?" + query + parts.fragment
    }

    /**
     * Las piezas de una URL absoluta `http(s)`, partidas a mano: `java.net.URI` decodifica y
     * normaliza, y la firma es sobre el path tal como lo lleva la línea de request.
     *
     * [prefix] es todo lo anterior al path (`scheme://authority`) para que la URL reescrita
     * conserve exactamente el host y el puerto que usó el playlist. El path NO se decodifica: la
     * firma es sobre el path percent-encoded que lleva la request.
     */
    private class Parsed(
        val prefix: String,
        val host: String,
        val path: String,
        val query: String,
        val fragment: String,
    )

    private fun parse(url: String): Parsed? {
        val schemeEnd = url.indexOf("://")
        if (schemeEnd <= 0) return null
        val scheme = url.substring(0, schemeEnd).lowercase()
        if (scheme != "http" && scheme != "https") return null

        val authorityStart = schemeEnd + 3
        var authorityEnd = url.length
        for (index in authorityStart until url.length) {
            val char = url[index]
            if (char == '/' || char == '?' || char == '#') {
                authorityEnd = index
                break
            }
        }
        val authority = url.substring(authorityStart, authorityEnd)
        if (authority.isEmpty()) return null

        val hostPort = authority.substringAfterLast('@')
        val host = hostPort.substringBefore(':').lowercase()
        if (host.isEmpty()) return null

        val rest = url.substring(authorityEnd)
        val fragmentIndex = rest.indexOf('#')
        val beforeFragment = if (fragmentIndex >= 0) rest.substring(0, fragmentIndex) else rest
        val fragment = if (fragmentIndex >= 0) rest.substring(fragmentIndex) else ""
        val queryIndex = beforeFragment.indexOf('?')
        val path = (if (queryIndex >= 0) beforeFragment.substring(0, queryIndex) else beforeFragment).ifEmpty { "/" }
        val query = if (queryIndex >= 0) beforeFragment.substring(queryIndex + 1) else ""

        return Parsed(
            prefix = url.substring(0, authorityEnd),
            host = host,
            path = path,
            query = query,
            fragment = fragment,
        )
    }

    private const val WS_SECRET = "wsSecret="
    private const val WS_TIME = "wsTime="
}
