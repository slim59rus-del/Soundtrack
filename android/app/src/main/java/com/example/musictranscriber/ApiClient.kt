package com.example.musictranscriber

import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import java.util.concurrent.TimeUnit

interface TranscriberApi {
    @Multipart
    @POST("analyze")
    suspend fun analyzeAudio(
        @Part file: MultipartBody.Part,
        @Part("session_id") sessionId: RequestBody,
        @Part("separate_vocals") separateVocals: RequestBody
    ): Response<AnalyzeResponse>

    @POST("cancel/{sessionId}")
    suspend fun cancelSession(
        @Path("sessionId") sessionId: String
    ): Response<Map<String, String>>
}

object ApiClient {
    private var cachedUrl: String = ""
    private var cachedApi: TranscriberApi? = null

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .readTimeout(300, TimeUnit.SECONDS) // 5 минут на обработку длинных треков Demucs
            .build()
    }

    fun getService(rawBaseUrl: String): TranscriberApi {
        val cleanUrl = rawBaseUrl.trim().let {
            val withScheme = if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
            if (withScheme.endsWith("/")) withScheme else "$withScheme/"
        }

        if (cachedApi != null && cachedUrl == cleanUrl) {
            return cachedApi!!
        }

        val retrofit = Retrofit.Builder()
            .baseUrl(cleanUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()

        cachedUrl = cleanUrl
        cachedApi = retrofit.create(TranscriberApi::class.java)
        return cachedApi!!
    }
}
