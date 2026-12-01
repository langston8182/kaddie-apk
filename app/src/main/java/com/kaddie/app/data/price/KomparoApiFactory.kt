package com.kaddie.app.data.price

import com.kaddie.app.data.auth.AuthRepository
import com.kaddie.app.data.remote.BearerInterceptor
import com.kaddie.app.data.remote.KaddieApiFactory
import com.kaddie.app.data.remote.TokenRefreshAuthenticator
import com.kaddie.app.domain.price.PriceRemoteDataSource
import com.kaddie.app.domain.receipt.ReceiptRemoteDataSource
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit

object KomparoApiFactory {
    /**
     * Même session que l'API Kaddie : le jeton d'accès Cognito de Kaddie est accepté par l'API Komparo.
     * Délais de lecture plus longs : la première recherche de magasins (OpenStreetMap) peut prendre une dizaine de secondes.
     */
    fun create(baseUrl: String, auth: AuthRepository): PriceRemoteDataSource =
        RetrofitPriceRemoteDataSource(api(baseUrl, auth, readSeconds = 35, writeSeconds = 20), KaddieApiFactory.json)

    /** Tickets de caisse : la lecture par le modèle de vision peut durer une vingtaine de secondes, l'envoi est plus lourd. */
    fun createReceipts(baseUrl: String, auth: AuthRepository): ReceiptRemoteDataSource =
        RetrofitReceiptRemoteDataSource(api(baseUrl, auth, readSeconds = 45, writeSeconds = 60), KaddieApiFactory.json)

    private fun api(baseUrl: String, auth: AuthRepository, readSeconds: Long, writeSeconds: Long): KomparoApi {
        val client = OkHttpClient.Builder()
            .addInterceptor(BearerInterceptor(auth))
            .authenticator(TokenRefreshAuthenticator(auth))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(readSeconds, TimeUnit.SECONDS)
            .writeTimeout(writeSeconds, TimeUnit.SECONDS)
            .build()
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(KaddieApiFactory.json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(KomparoApi::class.java)
    }
}
