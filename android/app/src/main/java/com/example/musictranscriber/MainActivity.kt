package com.example.musictranscriber

import android.Manifest
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    TranscriberScreen()
                }
            }
        }
    }
}

@Composable
fun TranscriberScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE) }

    var serverUrl by remember {
        mutableStateOf(prefs.getString("server_url", "https://2na.am") ?: "")
    }
    var useDemucs by remember { mutableStateOf(true) }
    var isRecording by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Готов к работе") }
    var resultData by remember { mutableStateOf<AnalyzeResponse?>(null) }
    var selectedTab by remember { mutableIntStateOf(0) }

    val recorder = remember { AudioRecorder(context) }
    fun sendFileForAnalysis(file: File) {
        if (!serverUrl.startsWith("http")) {
            Toast.makeText(context, "Укажите корректный URL сервера", Toast.LENGTH_SHORT).show()
            return
        }
        prefs.edit().putString("server_url", serverUrl.trim()).apply()

        scope.launch {
            isLoading = true
            statusText = "Отправка файла на сервер..."
            try {
                val service = ApiClient.createService(serverUrl.trim())
                val filePart = ApiClient.prepareFilePart(file)
                val demucsBody = useDemucs.toString().toRequestBody("text/plain".toMediaTypeOrNull())

                val initResponse = service.analyzeAudio(filePart, demucsBody)
                val taskId = initResponse.task_id
                statusText = "Файл принят, запуск обработки..."

                while (true) {
                    delay(5000)
                    try {
                        val statusResp = service.getStatus(taskId)
                        statusText = statusResp.progress ?: "Обработка..."

                        if (statusResp.status == "completed" && statusResp.result != null) {
                            resultData = statusResp.result
                            statusText = "Готово! Язык вокала: ${statusResp.result.language ?: "не определен"}"
                            break
                        } else if (statusResp.status == "error") {
                            statusText = statusResp.progress ?: "Ошибка на сервере"
                            break
                        }
                    } catch (netErr: Exception) {
                        statusText = "Связь прервалась, переподключаюсь..."
                    }
                }
            } catch (e: Exception) {
                statusText = "Ошибка отправки: ${e.localizedMessage}"
            } finally {
                isLoading = false
            }
        }
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            val tempFile = copyUriToTempFile(context, it)
            if (tempFile != null) {
                sendFileForAnalysis(tempFile)
            }
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            recorder.startRecording()
            isRecording = true
            statusText = "Идет запись с микрофона..."
        } else {
            Toast.makeText(context, "Нужно разрешение на микрофон", Toast.LENGTH_SHORT).show()
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text("Music Transcriber AI", fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = serverUrl,
            onValueChange = { serverUrl = it },
            label = { Text("URL сервера (FastAPI)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Отделять вокал (Demucs)", fontSize = 15.sp)
            Switch(
                checked = useDemucs,
                onCheckedChange = { useDemucs = it },
                enabled = !isLoading && !isRecording
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    if (!isRecording) {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else {
                        val recordedFile = recorder.stopRecording()
                        isRecording = false
                        recordedFile?.let { sendFileForAnalysis(it) }
                    }
                },
                enabled = !isLoading,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isRecording) Color.Red else MaterialTheme.colorScheme.primary
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text(if (isRecording) "Стоп и анализ" else "Микрофон")
            }

            OutlinedButton(
                onClick = { audioPickerLauncher.launch("audio/*") },
                enabled = !isLoading && !isRecording,
                modifier = Modifier.weight(1f)
            ) {
                Text("Файл MP3")
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Text(statusText, fontSize = 14.sp, color = Color.Gray)

        if (isLoading) {
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        Spacer(modifier = Modifier.height(12.dp))

        resultData?.let { data ->
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }) {
                    Text("Текст + Аккорды", modifier = Modifier.padding(12.dp))
                }
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }) {
                    Text("Табы и Ноты", modifier = Modifier.padding(12.dp))
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
            ) {
                if (selectedTab == 0) {
                    Text("Аккорды трека:", fontWeight = FontWeight.Bold)
                    Text(
                        data.chords_timeline?.joinToString(" → ") { it.chord } ?: "Нет данных",
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    data.lyrics_with_chords?.forEach { line ->
                        if (line.chords.isNotEmpty()) {
                            Text(
                                text = line.chords.joinToString("   "),
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                        Text(text = line.text, fontSize = 16.sp)
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                } else {
                    Text("Гитарная табулатура (фрагмент):", fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF1E1E1E))
                            .padding(12.dp)
                            .horizontalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = data.ascii_guitar_tab ?: "Табы не найдены",
                            color = Color(0xFF00FF88),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Распознанные ноты (Инструменты):", fontWeight = FontWeight.Bold)
                    data.guitar_notes?.take(40)?.forEach { note ->
                        Text(
                            text = "${note.time}с — Нота: ${note.note_name} (Струна ${note.string}, Лад ${note.fret})",
                            fontSize = 14.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text("Бас-партия:", fontWeight = FontWeight.Bold)
                    data.bass_notes?.take(30)?.forEach { note ->
                        Text(
                            text = "${note.time}с — Бас: ${note.note_name} (Струна ${note.string}, Лад ${note.fret})",
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }
    }
}

fun copyUriToTempFile(context: Context, uri: Uri): File? {
    return try {
        val inputStream = context.contentResolver.openInputStream(uri) ?: return null
        val tempFile = File(context.cacheDir, "upload_${System.currentTimeMillis()}.mp3")
        FileOutputStream(tempFile).use { output ->
            inputStream.copyTo(output)
        }
        tempFile
    } catch (e: Exception) {
        null
    }
}
