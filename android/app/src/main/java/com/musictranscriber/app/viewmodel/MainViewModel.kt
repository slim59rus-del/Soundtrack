package com.musictranscriber.app.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.musictranscriber.app.network.AnalysisResponse
import com.musictranscriber.app.network.RetrofitClient
import com.musictranscriber.app.utils.AudioAndFileHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File

data class UiState(
    val serverUrl: String = "https://hf.space",
    val serverStatusMessage: String? = null,
    val isRecording: Boolean = false,
    val recordingSeconds: Int = 0,
    val isLoading: Boolean = false,
    val statusText: String = "Готов к работе",
    val errorMessage: String? = null,
    val result: AnalysisResponse? = null,
    val exportSuccessMessage: String? = null
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences("transcriber_prefs", Context.MODE_PRIVATE)
    private val fileHelper = AudioAndFileHelper(application)

    private val _uiState = MutableStateFlow(
        UiState(
            serverUrl = prefs.getString("server_url", "https://hf.space")
                ?: "https://hf.space"
        )
    )
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private var timerJob: Job? = null

    fun updateServerUrl(newUrl: String) {
        prefs.edit().putString("server_url", newUrl).apply()
        _uiState.update { it.copy(serverUrl = newUrl, serverStatusMessage = null) }
    }

    fun checkServerHealth() {
        val url = _uiState.value.serverUrl
        if (url.isBlank()) {
            _uiState.update { it.copy(serverStatusMessage = "Укажите URL сервера") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(serverStatusMessage = "Проверка связи...") }
            try {
                val health = withContext(Dispatchers.IO) {
                    RetrofitClient.getService(url).checkHealth()
                }
                _uiState.update {
                    it.copy(
                        serverStatusMessage = "Онлайн (v${health.version}, шаблонов аккордов: ${health.chordTemplatesCount})"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(serverStatusMessage = "Ошибка подключения: ${e.localizedMessage ?: "сервер недоступен"}")
                }
            }
        }
    }

    fun startMicRecording() {
        try {
            fileHelper.startRecording()
            _uiState.update {
                it.copy(
                    isRecording = true,
                    recordingSeconds = 0,
                    errorMessage = null,
                    exportSuccessMessage = null,
                    statusText = "Идет запись с микрофона..."
                )
            }
            timerJob?.cancel()
            timerJob = viewModelScope.launch {
                while (true) {
                    delay(1000)
                    _uiState.update { it.copy(recordingSeconds = it.recordingSeconds + 1) }
                }
            }
        } catch (e: Exception) {
            _uiState.update {
                it.copy(
                    isRecording = false,
                    errorMessage = "Не удалось запустить микрофон: ${e.localizedMessage}"
                )
            }
        }
    }

    fun stopMicRecordingAndAnalyze() {
        timerJob?.cancel()
        val recordedFile = fileHelper.stopRecording()
        _uiState.update { it.copy(isRecording = false) }

        if (recordedFile != null && recordedFile.exists()) {
            analyzeAudioFile(recordedFile)
        } else {
            _uiState.update { it.copy(errorMessage = "Файл записи пуст или поврежден") }
        }
    }

    fun handleSelectedAudioUri(uri: Uri) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    errorMessage = null,
                    exportSuccessMessage = null,
                    statusText = "Подготовка аудиофайла..."
                )
            }
            val tempFile = withContext(Dispatchers.IO) {
                fileHelper.copyUriToTempFile(uri)
            }
            if (tempFile != null && tempFile.exists()) {
                analyzeAudioFile(tempFile)
            } else {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "Не удалось прочитать выбранный файл"
                    )
                }
            }
        }
    }

    private fun analyzeAudioFile(file: File) {
        val url = _uiState.value.serverUrl
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = true,
                    errorMessage = null,
                    exportSuccessMessage = null,
                    statusText = "Загрузка и нейросетевой анализ (Demucs + Whisper + Basic Pitch)... Это может занять 30–90 сек."
                )
            }
            try {
                val response = withContext(Dispatchers.IO) {
                    val requestFile = file.asRequestBody("audio/*".toMediaTypeOrNull())
                    val multipartBody = MultipartBody.Part.createFormData("file", file.name, requestFile)
                    RetrofitClient.getService(url).analyzeAudio(multipartBody)
                }
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        result = response,
                        statusText = "Готово! Файл: ${response.filename} (${response.bpm} BPM)"
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        statusText = "Ошибка анализа",
                        errorMessage = "Сбой при обработке: ${e.localizedMessage ?: "проверьте URL и интернет"}"
                    )
                }
            } finally {
                if (file.exists()) {
                    file.delete()
                }
            }
        }
    }

    fun exportGuitarPro5() {
        val res = _uiState.value.result ?: return
        viewModelScope.launch {
            try {
                val savedFile = withContext(Dispatchers.IO) {
                    fileHelper.saveBase64ToDownloadsAndCache(
                        base64Data = res.gp5Base64,
                        fileName = res.gp5Filename,
                        mimeType = "application/octet-stream"
                    )
                }
                _uiState.update {
                    it.copy(exportSuccessMessage = "Сохранено в Загрузки/MusicTranscriber/${res.gp5Filename}")
                }
                fileHelper.shareOrOpenFile(
                    file = savedFile,
                    mimeType = "application/octet-stream",
                    chooserTitle = "Открыть или отправить файл Guitar Pro (.gp5)"
                )
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(errorMessage = "Ошибка экспорта .gp5: ${e.localizedMessage}")
                }
            }
        }
    }

    fun exportFlStudioMidi() {
        val res = _uiState.value.result ?: return
        viewModelScope.launch {
            try {
                val savedFile = withContext(Dispatchers.IO) {
                    fileHelper.saveBase64ToDownloadsAndCache(
                        base64Data = res.flMidiBase64,
                        fileName = res.flMidiFilename,
                        mimeType = "audio/midi"
                    )
                }
                _uiState.update {
                    it.copy(exportSuccessMessage = "Сохранено в Загрузки/MusicTranscriber/${res.flMidiFilename}")
                }
                fileHelper.shareOrOpenFile(
                    file = savedFile,
                    mimeType = "audio/midi",
                    chooserTitle = "Открыть в FL Studio Mobile или отправить (.mid)"
                )
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(errorMessage = "Ошибка экспорта .mid: ${e.localizedMessage}")
                }
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        timerJob?.cancel()
        fileHelper.stopRecording()
    }
}
