package com.nuvio.tv.ext.livetv.di

import android.content.Context
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.ext.livetv.data.NativeVodSources
import com.nuvio.tv.ext.livetv.magis.MagisTitleLookup
import com.nuvio.tv.ext.livetv.platform.TmdbTitleLookup
import com.nuvio.tv.ext.livetv.ppcinees.PpcineesDevice
import com.nuvio.tv.ext.livetv.ppcinees.PpcineesVodClient
import com.nuvio.tv.ext.livetv.ppcinees.PpcineesVodSource
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import com.nuvio.tv.ext.vod.streams.EsencialVodStreamSource
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * DI de la fuente nativa PPCinees / DramaGo (`com.movievn.cinevi`).
 *
 * A diferencia de Magis no hay portal configurable, ni sesión, ni cripto de clave rotativa: el
 * protocolo es fijo (fórmulas y constantes en `ppcinees/PpcineesProtocol`) y lo único que se acuña
 * es un `device_id` de 16 hex que el `init` del portal usa como identidad anónima. Por eso la
 * fuente está SIEMPRE configurada — no hay build "sin DramaGo" por falta de `BuildConfig`.
 *
 * El `device_id` se persiste en SharedPreferences (no en DataStore): es un valor de 16 caracteres
 * que se lee una vez por proceso, y [PpcineesDevice] ya resuelve el resto (reusar el que está, no
 * cambiar de identidad a mitad de proceso, reemplazar un valor corrupto).
 */
@Module
@InstallIn(SingletonComponent::class)
object PpcineesVodModule {

    private const val PREFS_NAME = "ppcinees_native"

    /**
     * El cliente del portal, uno por proceso: el `token` anónimo que acuña el `init` es lo que hace
     * barata la llamada siguiente. Instala la persistencia del `device_id` antes de que nadie pida
     * uno.
     */
    @Provides
    @Singleton
    internal fun providePpcineesVodClient(@ApplicationContext context: Context): PpcineesVodClient {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        PpcineesDevice.installPersistence(
            load = { prefs.getString(PpcineesDevice.STORE_KEY, null) },
            save = { value -> prefs.edit().putString(PpcineesDevice.STORE_KEY, value).apply() },
        )
        return PpcineesVodClient()
    }

    /**
     * El lookup de título que el flujo comparte con Magis: el stack de TMDB del fork tras el port
     * `MagisTitleLookup`, con el lenguaje es-MX que el catálogo del portal espera.
     */
    @Provides
    @Singleton
    internal fun providePpcineesTitleLookup(
        tmdbService: TmdbService,
        tmdbApi: TmdbApi,
    ): MagisTitleLookup = TmdbTitleLookup(tmdbService, tmdbApi)

    @Provides
    @Singleton
    internal fun providePpcineesVodSource(
        client: PpcineesVodClient,
        lookup: MagisTitleLookup,
    ): PpcineesVodSource = PpcineesVodSource(lookup = lookup, client = client)

    @Provides
    @Singleton
    internal fun provideEsencialVodStreamSource(
        lookup: MagisTitleLookup,
        http: EsencialVodHttp,
    ): EsencialVodStreamSource = EsencialVodStreamSource(lookup = lookup, http = http)

    /**
     * La lista que consume el pipeline de streams: DramaGo (PPCinees) entra como UNA entrada más,
     * junto a cualquier otra fuente nativa que el build traiga — Magis VOD llega desde
     * [LiveTvMagisModule] y se suma acá, no con un segundo `@Provides` de [NativeVodSources] (Hilt
     * fallaría por binding duplicado y perdería la lista ajena). El contrato de "fuente ausente,
     * nunca crash" lo lleva [NativeVodSources]: una fuente sin configurar no está en la lista.
     */
    @Provides
    @Singleton
    internal fun provideNativeVodSources(
        ppcinees: PpcineesVodSource,
        magisVod: com.nuvio.tv.ext.livetv.magis.MagisVodSource,
        esencialVod: EsencialVodStreamSource,
    ): NativeVodSources = NativeVodSources(listOf(ppcinees, magisVod, esencialVod))
}
