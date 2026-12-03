package com.nuvio.tv.ext.livetv.ppcinees

import java.util.Random

/**
 * El `device_id` de la instalación: dieciséis caracteres hex en minúscula, acuñados una vez y
 * reusados después.
 *
 * Importa más de lo que parece. `init` acuña el usuario anónimo contra este id y contesta el
 * `token` que llevan todas las llamadas siguientes, así que un id nuevo en cada arranque significa
 * un usuario nuevo y un handshake nuevo antes del primer play. La persistencia funciona como la
 * sesión de Magis: la plataforma instala un par load/save ([installPersistence], llamado por DI al
 * arrancar); hasta entonces — y en los tests — el valor vive en memoria, que es olvidadiza pero
 * nunca equivocada.
 *
 * La aleatoriedad es `java.util.Random`: esto es una identidad, no material de clave.
 */
internal object PpcineesDevice {

    /** Clave con la que la plataforma guarda el id (la usa el store de `di/`). */
    const val STORE_KEY = "ppcinees_device_id"

    private var load: () -> String? = { null }
    private var save: (String) -> Unit = { }
    private var cached: String? = null

    /**
     * Dónde se persiste el id. Lo llama DI una vez durante el arranque; llamarlo de nuevo (como
     * hace cada test) instala el store nuevo.
     *
     * Un id que este proceso ya usó se conserva: ya respondió el handshake del portal, así que
     * cambiarlo ahora dejaría el `token` acuñado y la firma de las requests sobre dos identidades
     * distintas. El store nuevo lo registra, lo que además cubre el primer arranque (acuñado en
     * memoria antes de que corriera el hook de la plataforma).
     */
    fun installPersistence(load: () -> String?, save: (String) -> Unit) {
        this.load = load
        this.save = save
        cached?.let { used ->
            save(used)
            return
        }
    }

    /** El id estable: el persistido cuando está bien formado; si no, uno nuevo que se guarda. */
    fun deviceId(): String {
        cached?.let { return it }
        val value = load()?.trim()?.lowercase()?.takeIf(::isDeviceId)
            ?: newDeviceId().also { save(it) }
        cached = value
        return value
    }

    /** Un id nuevo desde el RNG de la plataforma. */
    fun newDeviceId(): String = newDeviceId {
        val bytes = ByteArray(DEVICE_ID_BYTES)
        RANDOM.nextBytes(bytes)
        bytes
    }

    /** Lo mismo sobre bytes dados, para que el formato sea testeable sin RNG sembrado. */
    fun newDeviceId(random: () -> ByteArray): String {
        val bytes = random().take(DEVICE_ID_BYTES)
        require(bytes.size == DEVICE_ID_BYTES) { "device id needs $DEVICE_ID_BYTES random bytes" }
        return buildString(DEVICE_ID_BYTES * 2) {
            bytes.forEach { byte ->
                val value = byte.toInt() and 0xff
                append(HEX[value ushr 4]).append(HEX[value and 0x0f])
            }
        }
    }

    /** True para exactamente dieciséis caracteres hex en minúscula — la única forma que acepta el portal. */
    fun isDeviceId(value: String?): Boolean =
        value != null && value.length == PpcineesProtocol.DEVICE_ID_LENGTH && value.all { it in HEX }

    /**
     * Olvida el id en memoria para que el próximo `deviceId()` se comporte como un proceso nuevo.
     * Sólo para tests: en producción la identidad no cambia mientras el proceso vive.
     */
    internal fun resetForTests() {
        cached = null
    }

    private val RANDOM = Random()

    private const val DEVICE_ID_BYTES = PpcineesProtocol.DEVICE_ID_LENGTH / 2

    private const val HEX = "0123456789abcdef"
}
