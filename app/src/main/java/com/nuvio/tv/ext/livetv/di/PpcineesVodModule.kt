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

    /**
     * La lista que consume el pipeline de streams: DramaGo entra como UNA entrada más, junto a
     * cualquier otra fuente nativa que el build traiga; el contrato de "fuente ausente, nunca
     * crash" lo lleva [NativeVodSources].
     *
     * OJO: este es el ÚNICO provider de la lista en esta rama (no hay otro que una fuentes
     * nativas); si algún día se suma otra, se la agrega ACÁ y no con un segundo `@Provides`
     * del mismo tipo (Hilt falla por binding duplicado y pierde la lista ajena).
     */
    @Provides
    @Singleton
    internal fun provideNativeVodSources(ppcinees: PpcineesVodSource): NativeVodSources =
        NativeVodSources(listOf(ppcinees))
}
