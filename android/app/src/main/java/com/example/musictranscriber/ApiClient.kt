package com.example.musictranscriber

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.Part
import retrofit2.http.Path
import java.io.File
import java.util.concurrent.TimeUnit

data class ChordItem(val time: Double, val chord: String)
data class LyricLine(
    val start: Double,
    val end: Double,
    val chords: List<String>,
    val text: String,
    val formatted: String
)
data class NoteItem(
    val time: Double,
    val duration: Double,
    val note_name: String,
    val string: String,
    val string_idx: Int,
    val fret: Int
)
data class AnalyzeResponse(
    val language: String?,
    val chords_timeline: List<ChordItem>?,
    val lyrics_with_chords: List<LyricLine>?,
    val ascii_guitar_tab: String?,
    val guitar_notes: List<NoteItem>?,
    val bass_notes: List<NoteItem>?
)

data class TaskCreatedResponse(val task_id: String)

data class TaskStatusResponse(
    val status: String,
    val progress: String?,
    val result: AnalyzeResponse?
)

interface MusicApiService {
    @Multipart
    @POST("analyze")
    suspend fun startAnalysis(
        @Part file: MultipartBody.Part,
        @Part("use_demucs") useDemucs: RequestBody
    ): TaskCreatedResponse

    @GET("status/{taskId}")
    suspend fun getStatus(@Path("taskId") taskId: String): TaskStatusResponse
}

object ApiClient {
    fun createService(baseUrl: String): MusicApiService {
        val cleanUrl = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
        val client = OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()

        return Retrofit.Builder()
            .baseUrl(cleanUrl)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(MusicApiService::class.java)
    }

    fun prepareFilePart(file: File): MultipartBody.Part {
        val requestFile = file.asRequestBody("audio/*".toMediaTypeOrNull())
        return MultipartBody.Part.createFormData("file", file.name, requestFile)
    }

    fun prepareBooleanPart(value: Boolean): RequestBody {
        return value.toString().toRequestBody("text/plain".toMediaTypeOrNull())
    }
}
