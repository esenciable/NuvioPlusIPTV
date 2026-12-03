package com.nuvio.tv.ext.livetv.ppcinees

import android.util.Log

/**
 * Diagnóstico de la fuente PPCinees, con tag `Ppcinees`.
 *
 * `android.util.Log` y no `println` (que en Android moderno no llega a logcat), y no un par
 * `expect`/`actual` como Magis': esta fuente no necesita un logger de plataforma, sólo un tag.
 *
 * Nada de lo que se loguea acá es un secreto: las líneas nombran el path del API, el host
 * resuelto, la cantidad de fuentes y el tipo de fallo. Nunca un token, nunca una firma, nunca un
 * cuerpo.
 */
internal object PpcineesLog {

    const val TAG = "Ppcinees"

    fun debug(message: String) {
        Log.d(TAG, message)
    }

    fun warn(message: String) {
        Log.w(TAG, message)
    }
}
