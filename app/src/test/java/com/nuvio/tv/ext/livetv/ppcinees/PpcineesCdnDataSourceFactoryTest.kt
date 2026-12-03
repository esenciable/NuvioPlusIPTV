package com.nuvio.tv.ext.livetv.ppcinees

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.nuvio.tv.ext.livetv.player.PpcineesCdnDataSourceFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * El adaptador Media3 de la segunda compuerta (S3): el `ResolvingDataSource` reescribe el
 * `DataSpec` justo antes de que el upstream lo abra, así que lo que se prueba acá es el spec que
 * sale — la URL firmada, el agente y TODO lo demás intacto.
 *
 * El rewriter corre en el camino COMPARTIDO del player (Magis, addons, servers y archivos pasan
 * por el mismo `DataSource`), así que el aislamiento es tan importante como la firma: una URL
 * ajena que vuelva distinta rompe otra fuente.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class PpcineesCdnDataSourceFactoryTest {

    private val second = 0x6b107cacL

    private fun factory() = PpcineesCdnDataSourceFactory(
        upstream = DataSource.Factory { throw UnsupportedOperationException("este test no abre el upstream") },
        nowSeconds = { second },
    )

    private fun spec(url: String, headers: Map<String, String> = emptyMap()) =
        DataSpec.Builder()
            .setUri(Uri.parse(url))
            .setHttpRequestHeaders(headers)
            .build()

    @Test
    fun `a cdn segment is signed over its own pathname and gets the Mozi agent`() {
        val out = factory().rewrite(spec("$SEGMENT?sz=1&m8=2"))

        assertEquals(
            "$SEGMENT?sz=1&m8=2&${PpcineesProtocol.cdnToken("/vod/a/0000.ts", second)}",
            out.uri.toString(),
        )
        assertEquals("Mozi", out.httpRequestHeaders["User-Agent"])
    }

    @Test
    fun `a foreign url keeps its uri and every header byte identical`() {
        // An addon's own headers (a Magis `Content-Auth`, a server's Authorization, a player UA)
        // must survive untouched: nothing gains a `wsTime` and nothing gains a `Mozi`.
        val headers = mapOf("Content-Auth" to "abc", "User-Agent" to "ExoPlayerLib/1.2")
        val out = factory().rewrite(spec(FOREIGN, headers))

        assertEquals(FOREIGN, out.uri.toString())
        assertEquals(headers, out.httpRequestHeaders)
    }

    @Test
    fun `rewriting an already signed spec keeps exactly one token pair`() {
        val once = factory().rewrite(spec(SEGMENT))
        val twice = factory().rewrite(once)

        assertEquals(once.uri.toString(), twice.uri.toString())
        assertEquals(1, Regex("wsSecret=").findAll(twice.uri.toString()).count())
        assertEquals(1, Regex("wsTime=").findAll(twice.uri.toString()).count())
    }

    @Test
    fun `the rest of the spec survives the rewrite`() {
        // Position, length and key are how the player identifies a range: a rewrite that dropped
        // them would turn every seek into a re-read from zero.
        val original = DataSpec.Builder()
            .setUri(Uri.parse(SEGMENT))
            .setPosition(1024L)
            .setLength(4096L)
            .setKey("segment-7")
            .build()

        val out = factory().rewrite(original)

        assertEquals(1024L, out.position)
        assertEquals(4096L, out.length)
        assertEquals("segment-7", out.key)
    }

    @Test
    fun `a data spec that is not http is untouched`() {
        listOf("file:///sdcard/pelicula.mkv", "rtsp://1.2.3.4:554/x", "http://127.0.0.1:34567/stream.mkv").forEach { url ->
            val out = factory().rewrite(spec(url))
            assertEquals(url, out.uri.toString())
        }
    }

    private companion object {
        const val SEGMENT = "http://79d0c.j5t2n.com/vod/a/0000.ts"
        const val FOREIGN = "https://cdn.example.com/vod/1/a/0000.ts?sz=1&m8=2"
    }
}
