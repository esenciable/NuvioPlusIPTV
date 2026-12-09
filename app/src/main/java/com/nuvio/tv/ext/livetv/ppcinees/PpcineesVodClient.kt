package com.nuvio.tv.ext.livetv.ppcinees

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Las tres llamadas del portal (S2), sobre el protocolo recuperado: `init` acuña el token anónimo y
 * publica la base a usar, `search/result` encuentra un `vod_id` por título y `vod/info_new` convierte
 * ese id en el m3u8 reproducible.
 *
 * Escrito como `MagisVodClient`: el transporte es una lambda ([send]), así que todo el cable es
 * testeable sin socket, y cada fallo es una respuesta `null` en vez de una excepción — una fuente
 * que no puede resolver es un grupo vacío, nunca un crash de la pantalla de streams.
 *
 * Nada acá loguea un cuerpo, un token ni una firma: las líneas llevan el path y si funcionó, que es
 * lo que distingue "el portal nos rechazó" de "el CDN rechazó la media".
 */
internal class PpcineesVodClient(
    /** El transporte: un POST, cuerpo de form adentro, cuerpo crudo (todavía cifrado) afuera. */
    private val send: suspend (url: String, headers: Map<String, String>, body: String) -> String = ::ppcineesPost,
    /** El sobre: base64 + AES-128-CBC sobre el JSON de la respuesta. Inyectable para leer texto plano en tests. */
    private val decrypt: (String) -> String = PpcineesEnvelope::decrypt,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val deviceId: () -> String = { PpcineesDevice.deviceId() },
) {

    private var token: String = ""
    private var baseUrl: String = PpcineesProtocol.BASE_URL
    private var initialization: Initialization = Initialization.PENDING

    /**
     * `POST /api/public/init` con `invited_by=&is_install=0`: guarda el `token` que llevan todas las
     * llamadas siguientes como header y, cuando la respuesta publica `sys_conf.api_url2`, mueve la
     * base ahí.
     *
     * Se intenta UNA vez por cliente: un portal que no contesta nada no tiene que ser martillado
     * por cada búsqueda de la sesión, y el proceso siguiente (o el próximo `PpcineesVodClient`)
     * reintenta.
     */
    suspend fun initialize(): Boolean {
        when (initialization) {
            Initialization.READY -> return true
            // A failed handshake is not retried: the anonymous token is required by every call, so
            // asking again in the same session only costs time against a portal that just said no.
            Initialization.FAILED -> return false
            Initialization.PENDING -> Unit
        }
        val result = request(INIT_PATH, INIT_BODY)?.let(::resultObject)
        if (result == null) {
            initialization = Initialization.FAILED
            return false
        }
        token = result.child("user_info")?.text("token").orEmpty()
        val published = result.child("sys_conf")?.text("api_url2").orEmpty().trimEnd('/')
        if (published.startsWith("http://") || published.startsWith("https://")) baseUrl = published
        initialization = Initialization.READY
        PpcineesLog.debug(
            "api: init ok token=${token.isNotEmpty()} base=${baseUrl.substringAfter("://").substringBefore('/')}",
        )
        return true
    }

    /**
     * `POST /api/search/result` con **sólo** `kw` y `pn=1` — un `type_pid` acá hace que el portal
     * conteste cero ítems (S2) — y el ítem que eligen las reglas exactas de título/año de
     * [ppcineesSelectItem].
     *
     * `null` cuando la búsqueda falla, cuando la respuesta viene vacía y cuando nada es ese título.
     */
    suspend fun search(title: String, year: Int? = null): PpcineesVodItem? {
        val keyword = title.trim()
        if (keyword.isEmpty()) return null
        val item = ppcineesSelectItem(searchAll(keyword), listOf(keyword), year)
        PpcineesLog.debug("api: search \"$keyword\" ($year) -> ${item?.id ?: "sin candidato"}")
        return item
    }

    /**
     * TODOS los candidatos que `search/result` contesta para [title], en el orden del portal.
     *
     * Una serie se publica como una entrada por temporada (`"<Serie> - Temporada N"`), así que el
     * llamador necesita la lista completa para quedarse con la temporada pedida
     * ([ppcineesSelectSeasonItem]); la película usa [search], que elige de esta misma lista.
     *
     * Vacía cuando la búsqueda falla: un portal caído y un título que no existe son el mismo
     * "no hay nada que reproducir" para el llamador.
     */
    suspend fun searchAll(title: String): List<PpcineesVodItem> {
        val keyword = title.trim()
        if (keyword.isEmpty()) return emptyList()
        if (!ensureInitialized()) return emptyList()
        val body = "kw=${formEncode(keyword)}&pn=1"
        val json = request(SEARCH_PATH, body)
            // The portal can publish an api_url2 whose search endpoint is broken while the baked
            // base serves every call (surfclick.vd7au6.com answered `error1` to search, dic 2026):
            // one retry against the baked base, without moving the published base — init and
            // info_new still work there and every later search does not pay the round trip twice.
            ?: bakedBaseRequest(SEARCH_PATH, body)
            ?: return emptyList()
        return PpcineesParser.parseSearch(json)
    }

    /**
     * `POST /api/vod/info_new` para [vodId], firmado con [PpcineesProtocol.vodSign] sobre el MISMO
     * `cur_time` que lleva el cuerpo (una firma acuñada para otro milisegundo es `system err-or`).
     *
     * [deviceId] es parámetro porque la firma es sobre el id de la instalación; el default es el de
     * esta instalación.
     */
    suspend fun resolve(vodId: String, deviceId: String = this.deviceId()): PpcineesVodInfo? {
        val id = vodId.trim()
        if (id.isEmpty()) return null
        if (!ensureInitialized()) return null
        val curTime = nowMs().toString()
        val body = buildString {
            append("vod_id=").append(formEncode(id))
            append("&cur_time=").append(curTime)
            append("&audio_type=0")
            append("&sign=").append(PpcineesProtocol.vodSign(deviceId, id, curTime))
        }
        val json = request(INFO_PATH, body, curTime) ?: return null
        val info = PpcineesParser.parseInfo(json)
        PpcineesLog.debug("api: resolve $id -> ${info?.sources?.size ?: 0} fuente(s)")
        return info
    }

    private suspend fun ensureInitialized(): Boolean = when (initialization) {
        Initialization.READY -> true
        Initialization.FAILED -> false
        Initialization.PENDING -> initialize()
    }

    /**
     * La misma request contra el base horneado del protocolo, sin cambiar [baseUrl]: para el
     * reintento de búsqueda cuando el base publicado contesta mal. `null` si el base horneado ES
     * el base publicado (nada que reintentar).
     */
    private suspend fun bakedBaseRequest(path: String, body: String, curTime: String = nowMs().toString()): String? {
        if (baseUrl == PpcineesProtocol.BASE_URL) return null
        return requestOn(PpcineesProtocol.BASE_URL, path, body, curTime)
    }

    /**
     * Un POST firmado. [curTime] es el valor que viaja TANTO como header `cur_time` como, cuando el
     * llamador firma un cuerpo, dentro de ese cuerpo — una sola lectura de reloj por llamada.
     */
    private suspend fun request(path: String, body: String, curTime: String = nowMs().toString()): String? =
        requestOn(baseUrl, path, body, curTime)

    private suspend fun requestOn(host: String, path: String, body: String, curTime: String): String? {
        val headers = PpcineesProtocol.headers(deviceId(), curTime, token)
        val url = host + path
        return try {
            val plain = decrypt(send(url, headers, body))
            // The body and the token never reach the log: only the path and whether it answered.
            if (plain.isBlank()) {
                PpcineesLog.warn("api: POST $path empty")
                null
            } else {
                plain
            }
        } catch (error: Throwable) {
            if (error is CancellationException) currentCoroutineContext().ensureActive()
            PpcineesLog.warn("api: POST $path failed ${error::class.simpleName}: ${error.message?.take(80)}")
            null
        }
    }

    private enum class Initialization { PENDING, READY, FAILED }

    private companion object {
        const val INIT_PATH = "/api/public/init"
        const val SEARCH_PATH = "/api/search/result"
        const val INFO_PATH = "/api/vod/info_new"

        /** El cuerpo de referencia del handshake, verbatim. */
        const val INIT_BODY = "invited_by=&is_install=0"
    }
}

/** El objeto `result` de una respuesta, o `null` cuando el cuerpo no es el JSON de este protocolo. */
private fun resultObject(plain: String): JsonObject? =
    runCatching { (Json.parseToJsonElement(plain) as? JsonObject)?.get("result") as? JsonObject }.getOrNull()

private fun JsonObject.child(key: String): JsonObject? = this[key] as? JsonObject

private fun JsonObject.text(key: String): String =
    ((this[key] as? JsonPrimitive)?.contentOrNull ?: "").trim()

/**
 * Codificación `application/x-www-form-urlencoded` de un valor: espacios como `+` (la convención
 * del form que manda la referencia) y todo lo demás percent-encoded como UTF-8, así el portal
 * recibe `kw=Camino+hacia+el+terror&pn=1` y un título con acento viaja como sus bytes UTF-8.
 */
private fun formEncode(value: String): String = URLEncoder.encode(value, "UTF-8")

private val ppcineesFormType = "application/x-www-form-urlencoded".toMediaType()

/** Un cliente por proceso: el pool de conexiones es lo que hace barata la llamada siguiente. */
private val ppcineesHttpClient: OkHttpClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
}

/**
 * El transporte OkHttp. El `Content-Type` del mapa de headers se reemplaza (no se agrega) para que
 * la request lleve el tipo de form exactamente una vez; el resto de los headers del protocolo
 * viajan como vinieron.
 *
 * El cuerpo va como `ByteArray`: `String.toRequestBody` le pega `; charset=utf-8` al media type y
 * el portal compara el header textual del protocolo.
 */
private suspend fun ppcineesPost(url: String, headers: Map<String, String>, body: String): String =
    withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .post(body.toByteArray(Charsets.UTF_8).toRequestBody(ppcineesFormType))
        headers.forEach { (name, value) ->
            if (!name.equals("Content-Type", ignoreCase = true)) builder.header(name, value)
        }
        ppcineesHttpClient.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code} from ${url.substringBefore('?')}")
            }
            response.body.string()
        }
    }
