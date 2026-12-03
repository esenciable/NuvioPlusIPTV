package com.nuvio.tv.ext.livetv.ppcinees

import java.security.MessageDigest

/**
 * Todo lo fijo del servicio PPCinees / DramaGo (`com.movievn.cinevi`): la base, las tres claves
 * que firman una request, la clave AES del sobre de las respuestas y el juego de headers.
 *
 * Los valores son constantes de protocolo, no secretos del usuario: se recuperaron de la imagen en
 * runtime y viven acá — al lado del cliente que las necesita, nunca en una línea de log, nunca en
 * un `.pem`, `.key` o `.cert`. Nada en este paquete las imprime.
 *
 * Verificado contra la infraestructura real (`odd/scratch/ppcinees-frida/ALGORITHM.md` y
 * `NOTES.md`); los mismos vectores viajan desde `apps/nuvio-mobile` y
 * [com.nuvio.tv.ext.livetv.ppcinees.PpcineesProtocolTest] fija uno por fórmula.
 */
internal object PpcineesProtocol {

    /** El host que la app lleva hardcodeado. `/api/public/init` puede publicar otro en `sys_conf.api_url2`. */
    const val BASE_URL = "https://movievn.z3azky.com"

    /**
     * Sal de la firma `sign` que lleva cada llamada:
     * `MD5(salt + device_id + cur_time).toUpperCase()`.
     */
    const val HEADER_SIGN_SALT = "47Q8tBqO4YqrMHf4"

    /**
     * Clave de la firma de `vod/info_new`:
     * `MD5(key + device_id + vod_id + cur_time).toUpperCase()`.
     */
    const val VOD_SIGN_KEY = "Zox882LYjEn4Rqpa"

    /** Clave del token anti-hotlink del CDN: `MD5(key + pathname + hex(unix_seconds))`. */
    const val CDN_WS_KEY = "00b5f05c40b4f1d91dbc9b3fd8a059ef"

    /** El CDN rechaza cualquier otro agente en los paths de vod; `Badci` NO hace falta. */
    const val CDN_USER_AGENT = "Mozi"

    /** Clave AES-128-CBC de toda respuesta del API. */
    const val AES_KEY = "0123456789123456"

    /** IV AES-128-CBC de toda respuesta del API. */
    const val AES_IV = "2015030120123456"

    const val APP_ID = "movievn"
    const val PACKAGE_NAME = "com.movievn.cinevi"
    const val VERSION = "40000"
    const val SYSTEM_PLATFORM = "2"
    const val CHANNEL_CODE = "movievn_sh_1000"
    const val FORM_CONTENT_TYPE = "application/x-www-form-urlencoded"

    /** Los datos de device que manda la app. Fijos: el protocolo se capturó con este device. */
    const val MOBILE_MANUFACTURER = "samsung"
    const val MOBILE_MODEL = "SM-G975F"
    const val SYSTEM_RELEASE = "13"

    /** `device_id` son 16 caracteres hex, en minúscula, estables para la instalación. */
    const val DEVICE_ID_LENGTH = 16

    /** Firma del header `sign`: MD5 de salt + device + cur_time, hex en MAYÚSCULA. */
    fun headerSign(deviceId: String, curTime: String): String =
        ppcineesMd5Hex(HEADER_SIGN_SALT + deviceId + curTime).uppercase()

    /**
     * Campo `sign` del cuerpo de `vod/info_new`, hex en MAYÚSCULA. [curTime] se consume como TEXTO
     * (un cero a la izquierda cambia el digest) y el mismo valor tiene que viajar como header y
     * campo `cur_time`.
     */
    fun vodSign(deviceId: String, vodId: String, curTime: String): String =
        ppcineesMd5Hex(VOD_SIGN_KEY + deviceId + vodId + curTime).uppercase()

    /**
     * La query que necesita toda request de media: `wsSecret=<md5>&wsTime=<hex>`.
     *
     * [pathname] es sólo el path en forma origin (`/vod/1/2026/09/21/e3fcc321252d/0010.ts`): el host
     * NO es parte de la entrada. [epochSeconds] son segundos unix — `wsTime` es su hex en minúscula
     * y el mismo texto es lo que se hashea, así que otro segundo da otro secreto.
     */
    fun cdnToken(pathname: String, epochSeconds: Long): String {
        val wsTime = epochSeconds.toString(16)
        val wsSecret = ppcineesMd5Hex(CDN_WS_KEY + pathname + wsTime)
        return "wsSecret=$wsSecret&wsTime=$wsTime"
    }

    /**
     * El juego completo de headers de una llamada al API (S2). [token] está vacío hasta que `init`
     * contesta uno, que es exactamente lo que manda la app en su primera llamada.
     */
    fun headers(deviceId: String, curTime: String, token: String = ""): Map<String, String> = linkedMapOf(
        "app_id" to APP_ID,
        "package_name" to PACKAGE_NAME,
        "version" to VERSION,
        "sys_platform" to SYSTEM_PLATFORM,
        "mob_mfr" to MOBILE_MANUFACTURER,
        "mobmodel" to MOBILE_MODEL,
        "sysrelease" to SYSTEM_RELEASE,
        "device_id" to deviceId,
        "channel_code" to CHANNEL_CODE,
        // The protocol ties androidid to device_id: the app sends the same 16 hex chars twice.
        "androidid" to deviceId,
        "cur_time" to curTime,
        "token" to token,
        "sign" to headerSign(deviceId, curTime),
        "is_vvv" to "0",
        "is_language" to "es",
        "is_display" to "0",
        "app_language" to "es",
        "en_al" to "0",
        "Content-Type" to FORM_CONTENT_TYPE,
    )
}

/**
 * MD5 en hex minúscula, con `java.security` (la app de TV es Android: no hace falta reimplementar
 * el digest como en el cliente KMP).
 *
 * Es una firma de protocolo, no criptografía de usuario: el servicio define el digest así y el
 * cliente sólo tiene que reproducirlo byte a byte.
 */
internal fun ppcineesMd5Hex(text: String): String {
    val digest = MessageDigest.getInstance("MD5").digest(text.toByteArray(Charsets.UTF_8))
    return buildString(digest.size * 2) {
        digest.forEach { byte ->
            val value = byte.toInt() and 0xff
            append(HEX[value ushr 4]).append(HEX[value and 0x0f])
        }
    }
}

private const val HEX = "0123456789abcdef"
