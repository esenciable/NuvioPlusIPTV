package com.nuvio.tv.ext.vod.di

import com.nuvio.tv.ext.vod.data.EsencialVodCatalogs
import com.nuvio.tv.ext.vod.net.EsencialVodHttp
import com.nuvio.tv.ext.vod.net.EsencialVodHttpOkHttp
import com.nuvio.tv.ext.vod.sites.DooPlayCatalog
import com.nuvio.tv.ext.vod.sites.HackstoreCatalog
import com.nuvio.tv.ext.vod.sites.SeriesmetroCatalog
import com.nuvio.tv.ext.vod.sites.TorofilmCatalog
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * DI del módulo nativo esencialvod, espejo de [com.nuvio.tv.ext.livetv.di.PpcineesVodModule].
 *
 * No hay portal, ni sesión, ni credenciales (S6): todo es HTML público de los cuatro sitios.
 * Los catálogos están SIEMPRE configurados — el contrato "fuente ausente, nunca crash" lo lleva
 * [EsencialVodCatalogs], y un sitio caído solo se ausenta de la ronda que le toca.
 */
@Module
@InstallIn(SingletonComponent::class)
object EsencialVodModule {

    /**
     * El borde HTTP compartido por los cuatro catálogos: UNA instancia con su propio
     * OkHttpClient (timeouts y User-Agent de navegador en [EsencialVodHttpOkHttp]).
     */
    @Provides
    @Singleton
    internal fun provideEsencialVodHttp(): EsencialVodHttp = EsencialVodHttpOkHttp()

    /**
     * El registro que consume la UI de catálogo: las cuatro fuentes verificadas de S5, en el
     * orden en que el navegador de la app las muestra. Los ids son las claves estables que
     * [EsencialVodCatalogs.byId] y la navegación de detalle usan.
     */
    @Provides
    @Singleton
    internal fun provideEsencialVodCatalogs(http: EsencialVodHttp): EsencialVodCatalogs =
        EsencialVodCatalogs(
            listOf(
                DooPlayCatalog(id = "cinemitas", name = "Cinemitas", baseUrl = "https://cinemitas.org", http = http),
                HackstoreCatalog(id = "hackstore", name = "HackStore", baseUrl = "https://hackstore.is", http = http),
                TorofilmCatalog(id = "pelisforte", name = "PelisForte", baseUrl = "https://www2.pelisforte.se", http = http),
                SeriesmetroCatalog(id = "seriesmetro", name = "SeriesMetro", baseUrl = "https://www3.seriesmetro.net", http = http),
            ),
        )
}
