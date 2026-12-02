package com.example.musictranscriber

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            setContent {
                MaterialTheme {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        MusicTranscriberScreen()
                    }
                }
            }
        } catch (e: Throwable) {
            val tv = TextView(this).apply {
                text = "Ошибка запуска:\n${e.stackTraceToString()}"
                setPadding(32, 64, 32, 32)
                setTextIsSelectable(true)
            }
            setContentView(ScrollView(this).apply { addView(tv) })
        }
    }
}

@Composable
fun MusicTranscriberScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("soundtrack_prefs", Context.MODE_PRIVATE) }

    var serverUrl by remember {
        mutableStateOf(prefs.getString("server_url", ApiClient.DEFAULT_BASE_URL) ?: ApiClient.DEFAULT_BASE_URL)
    }
    var serverPingStatus by remember { mutableStateOf("Проверка связи...") }
    var isServerOnline by remember { mutableStateOf<Boolean?>(null) }

    var separateVocals by remember { mutableStateOf(true) }
    var activeTaskId by remember { mutableStateOf(prefs.getString("last_task_id", "") ?: "") }
    var statusText by remember { mutableStateOf("Ожидание файла или записи...") }
    var isProcessing by remember { mutableStateOf(false) }
    var isRecording by remember { mutableStateOf(false) }

    var languageText by remember { mutableStateOf("unknown") }
    var tempoBpm by remember { mutableStateOf("120") }
    var chordsCount by remember { mutableIntStateOf(0) }
    var chordsText by remember { mutableStateOf("Аккорды не обнаружены") }
    var lyricsText by remember { mutableStateOf("Вокал или текст не обнаружены.") }
    var tabsText by remember { mutableStateOf("Табы появятся после разбора") }
    var hasGp5 by remember { mutableStateOf(false) }
    var hasMid by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(0) }

    var mediaRecorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordedFile by remember { mutableStateOf<File?>(null) }
    fun checkServerNow() {
        scope.launch {
            serverPingStatus = "Проверка..."
            try {
                val info = withContext(Dispatchers.IO) {
                    ApiClient.pingServer(serverUrl)
                }
                serverPingStatus = info
                isServerOnline = true
            } catch (e: Exception) {
                serverPingStatus = "Офлайн (${e.message ?: "нет связи"})"
                isServerOnline = false
            }
        }
    }

    suspend fun pollTaskStatus(taskId: String) {
        if (taskId.isBlank()) return
        isProcessing = true
        while (isProcessing) {
            try {
                val statusJson = withContext(Dispatchers.IO) {
                    ApiClient.checkStatus(serverUrl, taskId)
                }
                isServerOnline = true
                val state = statusJson.optString("status", "processing")
                val progressMsg = statusJson.optString("progress", "Обработка на сервере...")
                statusText = progressMsg

                if (state == "completed") {
                    val res = statusJson.optJSONObject("result") ?: statusJson
                    languageText = res.optString("language", "unknown")
                    tempoBpm = res.optDouble("tempo_bpm", res.optDouble("tempo", 120.0)).toString()

                    val chordsArr = res.optJSONArray("chords")
                    val cList = mutableListOf<String>()
                    if (chordsArr != null) {
                        for (i in 0 until chordsArr.length()) {
                            val item = chordsArr.getJSONObject(i)
                            cList.add("[${item.optDouble("time")}s] ${item.optString("chord")}")
                        }
                    }
                    chordsCount = cList.size
                    chordsText = if (cList.isNotEmpty()) cList.joinToString("  •  ") else "Аккорды не обнаружены"

                    val lyricsArr = res.optJSONArray("lyrics")
                    val lList = mutableListOf<String>()
                    if (lyricsArr != null) {
                        for (i in 0 until lyricsArr.length()) {
                            val item = lyricsArr.getJSONObject(i)
                            lList.add("[${item.optDouble("start")}s] ${item.optString("text")}")
                        }
                    }
                    lyricsText = if (lList.isNotEmpty()) lList.joinToString("\n") else "Вокал или текст не обнаружены."

                    tabsText = res.optString("tabs", res.optString("tabs_preview", "Табы пусты"))
                    hasGp5 = res.optBoolean("has_gp5", true)
                    hasMid = res.optBoolean("has_mid", true)

                    statusText = "Готово! Язык: $languageText, Темп: $tempoBpm BPM"
                    isProcessing = false
                    break
                } else if (state == "error") {
                    statusText = progressMsg
                    isProcessing = false
                    break
                }
            } catch (e: Exception) {
                val msg = e.message ?: ""
                if (msg.contains("404")) {
                    statusText = "Задача не найдена на сервере"
                    prefs.edit().remove("last_task_id").apply()
                    isProcessing = false
                    break
                }
                statusText = "Ожидание ответа сервера (переподключение)..."
            }
            delay(4000)
        }
    }

    LaunchedEffect(Unit) {
        checkServerNow()
        if (activeTaskId.isNotBlank()) {
            statusText = "Восстановление сессии ${activeTaskId.take(8)}..."
            pollTaskStatus(activeTaskId)
        }
    }

    fun startUpload(file: File) {
        prefs.edit().putString("server_url", serverUrl).apply()
        scope.launch {
            try {
                isProcessing = true
                hasGp5 = false
                hasMid = false
                statusText = "Отправка аудио на сервер..."
                val newTaskId = withContext(Dispatchers.IO) {
                    ApiClient.uploadAudio(serverUrl, file, separateVocals)
                }
                activeTaskId = newTaskId
                prefs.edit().putString("last_task_id", newTaskId).apply()
                pollTaskStatus(newTaskId)
            } catch (e: Exception) {
                statusText = "Ошибка отправки: ${e.message}"
                isProcessing = false
            }
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val tempFile = File(context.cacheDir, "upload_${System.currentTimeMillis()}.mp3")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output -> input.copyTo(output) }
            }
            startUpload(tempFile)
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            Toast.makeText(context, "Доступ к микрофону получен, нажмите еще раз", Toast.LENGTH_SHORT).show()
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Music Transcriber AI", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)

        OutlinedTextField(
            value = serverUrl,
            onValueChange = {
                serverUrl = it
                prefs.edit().putString("server_url", it).apply()
            },
            label = { Text("URL сервера (FastAPI)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(onClick = { checkServerNow() }) {
                Text("Статус сервера")
            }
            Text(
                text = serverPingStatus,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = when (isServerOnline) {
                    true -> MaterialTheme.colorScheme.primary
                    false -> MaterialTheme.colorScheme.error
                    null -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Отделять вокал (Demucs)", style = MaterialTheme.typography.bodyLarge)
            Switch(checked = separateVocals, onCheckedChange = { separateVocals = it })
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    if (!isRecording) {
                        val hasPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (!hasPerm) {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            return@Button
                        }
                        val outFile = File(context.cacheDir, "rec_${System.currentTimeMillis()}.m4a")
                        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
                        recorder.apply {
                            setAudioSource(MediaRecorder.AudioSource.MIC)
                            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                            setAudioSamplingRate(44100)
                            setAudioEncodingBitRate(128000)
                            setOutputFile(outFile.absolutePath)
                            prepare()
                            start()
                        }
                        mediaRecorder = recorder
                        recordedFile = outFile
                        isRecording = true
                        statusText = "Идет запись с микрофона..."
                    } else {
                        try {
                            mediaRecorder?.stop()
                            mediaRecorder?.release()
                        } catch (_: Exception) {}
                        mediaRecorder = null
                        isRecording = false
                        recordedFile?.let { startUpload(it) }
                    }
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                )
            ) {
                Text(if (isRecording) "Стоп и разбор" else "Микрофон")
            }

            OutlinedButton(
                onClick = { filePickerLauncher.launch("audio/*") },
                modifier = Modifier.weight(1f),
                enabled = !isProcessing && !isRecording
            ) {
                Text("Файл MP3")
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                if (isProcessing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }

        if (hasGp5 || hasMid) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasGp5) {
                    Button(
                        onClick = {
                            scope.launch {
                                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                val dest = File(downloadsDir, "Soundtrack_${activeTaskId.take(8)}.gp5")
                                val ok = withContext(Dispatchers.IO) {
                                    ApiClient.downloadResultFile(serverUrl, activeTaskId, "gp5", dest)
                                }
                                Toast.makeText(
                                    context,
                                    if (ok) "Сохранено в Загрузки: ${dest.name}" else "Ошибка скачивания GP5",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Скачать .GP5")
                    }
                }
                if (hasMid) {
                    Button(
                        onClick = {
                            scope.launch {
                                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                val dest = File(downloadsDir, "Soundtrack_${activeTaskId.take(8)}.mid")
                                val ok = withContext(Dispatchers.IO) {
                                    ApiClient.downloadResultFile(serverUrl, activeTaskId, "mid", dest)
                                }
                                Toast.makeText(
                                    context,
                                    if (ok) "Сохранено в Загрузки: ${dest.name}" else "Ошибка скачивания MIDI",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Скачать .MID")
                    }
                }
            }
        }

        TabRow(selectedTabIndex = selectedTab) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Текст + Аккорды") })
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Табы (GP5)") })
        }

        if (selectedTab == 0) {
            Text("Аккорды ($chordsCount):", fontWeight = FontWeight.Bold)
            Text(chordsText, style = MaterialTheme.typography.bodyMedium)
            HorizontalDivider()
            Text("Распознанный текст:", fontWeight = FontWeight.Bold)
            Text(lyricsText, style = MaterialTheme.typography.bodyMedium)
        } else {
            Text("Предпросмотр гитарной партии:", fontWeight = FontWeight.Bold)
            Text(tabsText, style = MaterialTheme.typography.bodySmall)
        }
    }
}
