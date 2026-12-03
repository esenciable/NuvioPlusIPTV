package com.nuvio.tv.ext.livetv.ppcinees

import com.nuvio.tv.ext.livetv.magis.MagisBase64
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * El sobre de la respuesta: `base64(AES-128-CBC/PKCS5(json))` con la clave y el IV fijos del
 * protocolo.
 *
 * El codec base64 es el del módulo (`magis/MagisBase64`): ya existe precisamente porque
 * `android.util.Base64` es un stub en los tests unitarios, así que una segunda copia acá sólo sería
 * una segunda cosa que equivocar. El AES y el padding PKCS5 son `javax.crypto`, que en Android es
 * la implementación del sistema: no hay nada que reimplementar.
 *
 * Nada loguea el cuerpo ni el plaintext: el payload es catálogo, pero el sobre es también donde
 * aparecería un token de sesión si una llamada futura devolviera uno.
 */
internal object PpcineesEnvelope {

    /** El texto JSON dentro de [body]; lanza [IllegalArgumentException] cuando no es un sobre. */
    fun decrypt(body: String): String {
        val clean = body.filterNot { it == '\n' || it == '\r' || it == ' ' || it == '\t' }.trimEnd('=')
        require(clean.isNotEmpty()) { "empty PPCinees body" }
        val padded = clean + "=".repeat((4 - clean.length % 4) % 4)
        val ciphertext = MagisBase64.decode(padded)
        return String(aesDecrypt(ciphertext), Charsets.UTF_8)
    }

    /**
     * AES-128-CBC/PKCS5 del ciphertext. `Cipher` desenvuelve el padding PKCS5/7 por nosotros, así
     * que un cuerpo que no es un número entero de bloques (o cuyo padding no cierra) falla acá con
     * [IllegalArgumentException] en vez de devolver basura que el parser leería como catálogo vacío.
     */
    private fun aesDecrypt(ciphertext: ByteArray): ByteArray {
        if (ciphertext.isEmpty() || ciphertext.size % AES_BLOCK_BYTES != 0) {
            throw IllegalArgumentException("ciphertext is not a whole number of AES blocks: ${ciphertext.size}")
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(PpcineesProtocol.AES_KEY.toByteArray(Charsets.UTF_8), "AES"),
                IvParameterSpec(PpcineesProtocol.AES_IV.toByteArray(Charsets.UTF_8)),
            )
            cipher.doFinal(ciphertext)
        } catch (error: GeneralSecurityException) {
            throw IllegalArgumentException("invalid PPCinees envelope: ${error::class.simpleName}")
        }
    }

    private const val TRANSFORMATION = "AES/CBC/PKCS5Padding"
    private const val AES_BLOCK_BYTES = 16
}
