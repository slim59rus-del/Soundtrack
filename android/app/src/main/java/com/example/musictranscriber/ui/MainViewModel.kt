package com.example.musictranscriber.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.musictranscriber.audio.AudioRecorderManager
import com.example.musictranscriber.audio.FileUtils
import com.example.musictranscriber.network.AnalyzeResponse
import com.example.musictranscriber.network.ApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = application.getSharedPreferences("music_transcriber_prefs", Context.MODE_PRIVATE)
    private val recorderManager = AudioRecorderManager(application)

    var serverUrl by mutableStateOf(
        prefs.getString("server_url", "https://hf.space") ?: ""
    )
        private set

    var selectedLanguage by mutableStateOf("auto")
        private set

    var useStemSeparation by mutableStateOf(true)
        private set

    var isRecording by mutableStateOf(false)
        private set

    var isLoading by mutableStateOf(false)
        private set

    var statusMessage by mutableStateOf("Выберите MP3 или запишите звук с микрофона")
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    var result by mutableStateOf<AnalyzeResponse?>(null)
        private set

    fun updateServerUrl(newUrl: String) {
        serverUrl = newUrl
        prefs.edit().putString("server_url", newUrl.trim()).apply()
    }

    fun updateLanguage(lang: String) {
        selectedLanguage = lang
    }

    fun updateStemSeparation(enabled: Boolean) {
        useStemSeparation = enabled
    }

    fun toggleRecording() {
        if (isRecording) {
            isRecording = false
            val recordedFile = recorderManager.stopRecording()
            if (recordedFile != null) {
                statusMessage = "Запись завершена. Отправка на анализ..."
                uploadAndAnalyze(recordedFile)
            } else {
                errorMessage = "Не удалось сохранить запись (слишком короткая)."
            }
        } else {
            try {
                errorMessage = null
                recorderManager.startRecording()
                isRecording = true
                statusMessage = "Идёт запись с микрофона... Нажмите снова для остановки."
            } catch (e: Exception) {
                errorMessage = "Ошибка микрофона: ${e.localizedMessage}"
                isRecording = false
            }
        }
    }

    fun processSelectedUri(uri: Uri) {
        viewModelScope.launch {
            isLoading = true
            errorMessage = null
            statusMessage = "Подготовка аудиофайла..."

            val cachedFile = withContext(Dispatchers.IO) {
                FileUtils.copyUriToCache(getApplication(), uri)
            }

            if (cachedFile != null) {
                uploadAndAnalyze(cachedFile)
            } else {
                isLoading = false
                errorMessage = "Не удалось прочитать выбранный файл."
            }
        }
    }

    private fun uploadAndAnalyze(file: File) {
        val cleanUrl = serverUrl.trim()
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            isLoading = false
            errorMessage = "Укажите корректный адрес сервера (начинается с http:// или https://)"
            return
        }

        viewModelScope.launch {
            isLoading = true
            errorMessage = null
            statusMessage = if (useStemSeparation) {
                "Нейросети разделяют вокал и музыку, распознают аккорды и табы (1–2 мин)..."
            } else {
                "Быстрый анализ текста, аккордов и табулатур..."
            }

            try {
                val response = withContext(Dispatchers.IO) {
                    val service = ApiClient.createService(cleanUrl)
                    val requestFile = file.asRequestBody("audio/*".toMediaTypeOrNull())
                    val body = MultipartBody.Part.createFormData("file", file.name, requestFile)
                    val langBody = selectedLanguage.toRequestBody("text/plain".toMediaTypeOrNull())
                    val sepBody = useStemSeparation.toString().toRequestBody("text/plain".toMediaTypeOrNull())

                    service.analyzeAudio(body, langBody, sepBody)
                }
                result = response
                statusMessage = "Готово: ${response.filename}"
            } catch (e: Exception) {
                errorMessage = "Ошибка сервера: ${e.localizedMessage ?: "Нет связи с API"}"
                statusMessage = "Анализ прерван"
            } finally {
                isLoading = false
                file.delete()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        recorderManager.stopRecording()
    }
}
