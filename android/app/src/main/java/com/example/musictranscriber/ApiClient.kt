package com.example.musictranscriber

import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

object ApiClient {
    const val DEFAULT_BASE_URL = "https://lmseoy-91-79-127-216.a.2na.am"

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    fun pingServer(baseUrl: String): String {
        val cleanUrl = baseUrl.trim().removeSuffix("/")
        val shortClient = client.newBuilder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()

        val request = Request.Builder()
            .url("$cleanUrl/health")
            .get()
            .build()

        shortClient.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string() ?: ""
            if (!response.isSuccessful) {
                if (response.code == 404) return "Онлайн (сервер готов)"
                throw Exception("HTTP ${response.code}")
            }
            val json = JSONObject(bodyStr)
            val device = json.optString("device", "CPU").uppercase()
            val model = json.optString("model", "Whisper")
            return "Онлайн ($device • $model)"
        }
    }

    fun uploadAudio(baseUrl: String, file: File, separateVocals: Boolean): String {
        val cleanUrl = baseUrl.trim().removeSuffix("/")
        val requestBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                file.name,
                file.asRequestBody("audio/*".toMediaTypeOrNull())
            )
            .addFormDataPart("separate_vocals", separateVocals.toString())
            .build()

        val request = Request.Builder()
            .url("$cleanUrl/analyze")
            .post(requestBody)
            .build()

        client.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string() ?: throw Exception("Пустой ответ сервера")
            if (!response.isSuccessful) throw Exception("Ошибка HTTP ${response.code}: $bodyStr")
            val json = JSONObject(bodyStr)
            return json.getString("task_id")
        }
    }

    fun checkStatus(baseUrl: String, taskId: String): JSONObject {
        val cleanUrl = baseUrl.trim().removeSuffix("/")
        val request = Request.Builder()
            .url("$cleanUrl/status/$taskId")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string() ?: throw Exception("Пустой ответ статуса")
            if (!response.isSuccessful) throw Exception("HTTP ${response.code}")
            return JSONObject(bodyStr)
        }
    }

    fun downloadResultFile(baseUrl: String, taskId: String, fileType: String, destFile: File): Boolean {
        val cleanUrl = baseUrl.trim().removeSuffix("/")
        val endpoint = if (fileType == "gp5") "download_gp5" else "download_mid"
        val request = Request.Builder()
            .url("$cleanUrl/$endpoint/$taskId")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return false
            val inputStream = response.body?.byteStream() ?: return false
            FileOutputStream(destFile).use { output ->
                inputStream.copyTo(output)
            }
            return true
        }
    }
}
