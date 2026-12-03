package com.nuvio.tv.ext.livetv.player

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import com.nuvio.tv.ext.livetv.ppcinees.PpcineesCdn

/**
 * La compuerta del CDN de PPCinees, aplicada donde sí se puede aplicar: por request.
 *
 * El master del portal contesta líneas de segmento RELATIVAS y sin firmar, así que una firma pegada
 * a la URL del playlist no vale nada — cada segmento, cada clave y cada reapertura necesita un
 * `wsSecret`/`wsTime` acuñado para SU PROPIO pathname en el segundo en que se pide (S3).
 * `ResolvingDataSource` es el hook propio de Media3 para exactamente eso: al wrapper se le pide
 * reescribir cada `DataSpec` justo antes de que el `DataSource` upstream lo abra, lo que cubre el
 * playlist, cada segmento, cada clave y la pista de audio.
 *
 * Sólo se tocan las URLs de los hosts del CDN ([PpcineesCdn.signedUrl] contesta toda otra URL sin
 * cambios) y el `User-Agent` se agrega SÓLO en esas mismas requests, así que la URL de un addon o
 * de un servidor conserva sus headers byte por byte. El rewriter vive en el camino compartido del
 * player: si se ensancha, rompe otra fuente.
 *
 * La reescritura en sí es código puro en `ppcinees/`, testeada offline
 * ([com.nuvio.tv.ext.livetv.ppcinees.PpcineesCdnTest]); esta clase es el adaptador Android/Media3
 * alrededor.
 */
@UnstableApi
internal class PpcineesCdnDataSourceFactory(
    private val upstream: DataSource.Factory,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
) : DataSource.Factory {

    private val delegate: DataSource.Factory by lazy {
        ResolvingDataSource.Factory(upstream) { dataSpec -> rewrite(dataSpec) }
    }

    override fun createDataSource(): DataSource = delegate.createDataSource()

    /**
     * El [dataSpec] que el upstream tiene que abrir: firmado y con el agente cuando es una request
     * al CDN, intacto en cualquier otro caso.
     */
    fun rewrite(dataSpec: DataSpec): DataSpec {
        val url = dataSpec.uri.toString()
        val signed = PpcineesCdn.signedUrl(url, nowSeconds())
        if (signed == url) return dataSpec
        return dataSpec.buildUpon()
            .setUri(Uri.parse(signed))
            .setHttpRequestHeaders(
                LinkedHashMap(dataSpec.httpRequestHeaders).apply {
                    put("User-Agent", PpcineesCdn.USER_AGENT)
                },
            )
            .build()
    }
}
