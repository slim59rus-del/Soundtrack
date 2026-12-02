package com.musictranscriber.app.network

import okhttp3.MultipartBody
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part

interface MusicApiService {

    @GET("health")
    suspend fun checkHealth(): HealthResponse

    @Multipart
    @POST("analyze")
    suspend fun analyzeAudio(
        @Part file: MultipartBody.Part
    ): AnalysisResponse
}
