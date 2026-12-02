package com.example.musictranscriber

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
    }
}

@Composable
fun MusicTranscriberScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var serverUrl by remember { mutableStateOf(StorageHelper.getServerUrl(context)) }
    var separateVocals by remember { mutableStateOf(true) }
    var isRecording by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Выберите файл или запишите звук с микрофона") }
    var activeSessionId by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    var currentResult by remember { mutableStateOf<AnalyzeResponse?>(null) }
    var historyList by remember { mutableStateOf(StorageHelper.loadHistory(context)) }
    var selectedTabIndex by remember { mutableIntStateOf(0) } // 0: Текст+Аккорды, 1: Табы+Ноты, 2: История

    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordedFile by remember { mutableStateOf<File?>(null) }

    // Запрос разрешений на запись для Android 9 и ниже
    val legacyStoragePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    fun startUploadAndAnalyze(audioFile: File, displayFilename: String) {
        if (serverUrl.isBlank()) {
            Toast.makeText(context, "Укажите URL сервера FastAPI!", Toast.LENGTH_SHORT).show()
            return
        }
        StorageHelper.saveServerUrl(context, serverUrl)

        val sid = UUID.randomUUID().toString()
        activeSessionId = sid
        isLoading = true
        statusText = if (separateVocals) {
            "Загрузка и разделение дорожек (Demucs)..."
        } else {
            "Быстрый анализ без разделения вокала..."
        }

        activeJob = scope.launch {
            try {
                val api = ApiClient.getService(serverUrl)
                val reqFile = audioFile.asRequestBody("audio/*".toMediaTypeOrNull())
                val filePart = MultipartBody.Part.createFormData("file", displayFilename, reqFile)
                val sidPart = sid.toRequestBody("text/plain".toMediaTypeOrNull())
                val demucsPart = separateVocals.toString().toRequestBody("text/plain".toMediaTypeOrNull())

                val response = withContext(Dispatchers.IO) {
                    api.analyzeAudio(filePart, sidPart, demucsPart)
                }

                if (response.isSuccessful && response.body() != null) {
                    val body = response.body()!!
                    currentResult = body
                    historyList = StorageHelper.addToHistory(context, body)
                    statusText = "Готово! Язык: ${body.language}, Темп: ${body.bpm} BPM"
                    if (selectedTabIndex == 2) selectedTabIndex = 0
                } else {
                    val errMsg = response.errorBody()?.string() ?: "HTTP ${response.code()}"
                    statusText = "Ошибка сервера: $errMsg"
                }
            } catch (e: CancellationException) {
                statusText = "Обработка остановлена пользователем"
            } catch (e: Exception) {
                statusText = "Ошибка сети: ${e.localizedMessage ?: "неизвестная ошибка"}"
            } finally {
                isLoading = false
                activeSessionId = null
                activeJob = null
            }
        }
    }

    fun stopCurrentSession() {
        val sid = activeSessionId
        activeJob?.cancel()
        isLoading = false
        statusText = "Остановка сессии на сервере..."

        if (sid != null && serverUrl.isNotBlank()) {
            scope.launch(Dispatchers.IO) {
                try {
                    ApiClient.getService(serverUrl).cancelSession(sid)
                    withContext(Dispatchers.Main) {
                        statusText = "Сессия остановлена и очищена на сервере"
                    }
                } catch (_: Exception) {
                    withContext(Dispatchers.Main) {
                        statusText = "Запрос прерван на устройстве"
                    }
                }
            }
        }
        activeSessionId = null
    }

    // Выбор аудиофайла
    val audioPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val copied = withContext(Dispatchers.IO) { copyUriToCacheFile(context, uri) }
                if (copied != null) {
                    startUploadAndAnalyze(copied.first, copied.second)
                } else {
                    Toast.makeText(context, "Не удалось прочитать выбранный файл", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    // Запись с микрофона
    fun startRecording() {
        try {
            val outFile = File(context.cacheDir, "mic_record_${System.currentTimeMillis()}.m4a")
            val mediaRecorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            mediaRecorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(128000)
                setAudioSamplingRate(44100)
                setOutputFile(outFile.absolutePath)
                prepare()
                start()
            }
            recorder = mediaRecorder
            recordedFile = outFile
            isRecording = true
            statusText = "Идёт запись с микрофона... Нажмите «Стоп запись»"
        } catch (e: Exception) {
            Toast.makeText(context, "Ошибка микрофона: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun stopRecordingAndAnalyze() {
        try {
            recorder?.apply {
                stop()
                release()
            }
        } catch (_: Exception) {
        }
        recorder = null
        isRecording = false

        val file = recordedFile
        if (file != null && file.exists() && file.length() > 0) {
            startUploadAndAnalyze(file, file.name)
        } else {
            statusText = "Запись пуста"
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startRecording()
        else Toast.makeText(context, "Нужно разрешение на микрофон", Toast.LENGTH_SHORT).show()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = "Music Transcriber AI",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold
        )

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = serverUrl,
            onValueChange = {
                serverUrl = it
                StorageHelper.saveServerUrl(context, it)
            },
            label = { Text("URL сервера (FastAPI)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Отделять вокал (Demucs)",
                fontSize = 15.sp
            )
            Switch(
                checked = separateVocals,
                onCheckedChange = { separateVocals = it },
                enabled = !isLoading
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Кнопки управления: Микрофон, Файл MP3 или Остановить сессию
        if (isLoading) {
            Button(
                onClick = { stopCurrentSession() },
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Icon(Icons.Default.Stop, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Остановить текущую сессию", fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        if (isRecording) {
                            stopRecordingAndAnalyze()
                        } else {
                            if (ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                            ) {
                                startRecording()
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isRecording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (isRecording) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (isRecording) "Стоп запись" else "Микрофон")
                }

                OutlinedButton(
                    onClick = { audioPickerLauncher.launch("audio/*") },
                    enabled = !isRecording,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.AudioFile, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Файл MP3")
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = statusText,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Вкладки: Текст + Аккорды | Табы и Ноты | История
        val tabs = listOf("Текст + Аккорды", "Табы и Ноты", "История (${historyList.size})")
        TabRow(selectedTabIndex = selectedTabIndex) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTabIndex == index,
                    onClick = { selectedTabIndex = index },
                    text = {
                        Text(
                            text = title,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Box(modifier = Modifier.weight(1f)) {
            when (selectedTabIndex) {
                0 -> LyricsAndChordsTab(result = currentResult)
                1 -> TabsAndExportsTab(
                    result = currentResult,
                    onDownloadGp5 = { res ->
                        val saveRes = StorageHelper.saveBase64ToDownloads(
                            context = context,
                            base64Data = res.gp5Base64,
                            fileName = res.gp5Filename,
                            mimeType = "application/octet-stream"
                        )
                        saveRes.onSuccess { msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }.onFailure { err ->
                            Toast.makeText(context, "Ошибка сохранения GP5: ${err.message}", Toast.LENGTH_LONG).show()
                        }
                    },
                    onDownloadMidi = { res ->
                        val saveRes = StorageHelper.saveBase64ToDownloads(
                            context = context,
                            base64Data = res.flMidiBase64,
                            fileName = res.flMidiFilename,
                            mimeType = "audio/midi"
                        )
                        saveRes.onSuccess { msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }.onFailure { err ->
                            Toast.makeText(context, "Ошибка сохранения MIDI: ${err.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                )
                2 -> HistoryTab(
                    history = historyList,
                    onSelect = { item ->
                        currentResult = item.result
                        statusText = "Загружено из истории: ${item.result.filename} (${item.result.bpm} BPM)"
                        selectedTabIndex = 0
                    },
                    onDelete = { itemId ->
                        historyList = StorageHelper.deleteFromHistory(context, itemId)
                    }
                )
            }
        }
    }
}
@Composable
fun LyricsAndChordsTab(result: AnalyzeResponse?) {
    if (result == null) {
        EmptyPlaceholder("Нет данных. Запишите звук или загрузите аудиофайл.")
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = "Аккорды (${result.chords.size}):",
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp
        )

        if (result.chords.isEmpty()) {
            Text("Аккорды не обнаружены", color = Color.Gray)
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                result.chords.filter { it.chord != "N" }.forEach { ch ->
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = ch.chord,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = "${ch.start}с",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                            )
                        }
                    }
                }
            }
        }

        HorizontalDivider()

        Text(
            text = "Распознанный текст:",
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp
        )

        if (result.lyrics.isEmpty()) {
            Text("Вокал или текст не обнаружены.", color = Color.Gray)
        } else {
            result.lyrics.forEach { line ->
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "[${line.start}с] ",
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 14.sp
                    )
                    Text(
                        text = line.text,
                        fontSize = 15.sp
                    )
                }
            }
        }
    }
}

@Composable
fun TabsAndExportsTab(
    result: AnalyzeResponse?,
    onDownloadGp5: (AnalyzeResponse) -> Unit,
    onDownloadMidi: (AnalyzeResponse) -> Unit
) {
    if (result == null) {
        EmptyPlaceholder("Нет табулатур. Сначала выполните распознавание.")
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Кнопка сохранения Guitar Pro 5 (.gp5) из локального Base64
        Button(
            onClick = { onDownloadGp5(result) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Download, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Скачать .GP5 (Guitar Pro 5/6/7)")
        }

        // Кнопка сохранения MIDI для FL Studio (.mid)
        OutlinedButton(
            onClick = { onDownloadMidi(result) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.MusicNote, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Скачать .MID (Для FL Studio)")
        }

        Text(
            text = "Гитарная табулатура (фрагмент):",
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF1E1E1E), RoundedCornerShape(8.dp))
                .padding(12.dp)
                .horizontalScroll(rememberScrollState())
        ) {
            Text(
                text = result.asciiTab.ifBlank { "Табулатура пуста" },
                color = Color(0xFF4AF626),
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                lineHeight = 18.sp
            )
        }

        Text(
            text = "Распознанные ноты (${result.notes.size}):",
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp
        )

        val stringNames = mapOf(1 to "e", 2 to "B", 3 to "G", 4 to "D", 5 to "A", 6 to "E")
        result.notes.take(150).forEach { note ->
            val sName = stringNames[note.string] ?: note.string.toString()
            Text(
                text = "${note.start}с — Нота: ${note.noteName} (Струна $sName, Лад ${note.fret})",
                fontSize = 14.sp
            )
        }
    }
}

@Composable
fun HistoryTab(
    history: List<HistoryItem>,
    onSelect: (HistoryItem) -> Unit,
    onDelete: (String) -> Unit
) {
    if (history.isEmpty()) {
        EmptyPlaceholder("История распознанных песен пока пуста.")
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(history, key = { it.id }) { item ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(item) },
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.result.filename,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${item.dateFormatted} • ${item.result.bpm} BPM • Аккордов: ${item.result.chords.size}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(onClick = { onDelete(item.id) }) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Удалить",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun EmptyPlaceholder(text: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Default.History,
                contentDescription = null,
                modifier = Modifier.size(40.dp),
                tint = Color.Gray
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(text = text, color = Color.Gray, fontSize = 14.sp)
        }
    }
}

private fun copyUriToCacheFile(context: Context, uri: Uri): Pair<File, String>? {
    return try {
        var displayName = "audio_${System.currentTimeMillis()}.mp3"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (cursor.moveToFirst() && nameIndex >= 0) {
                displayName = cursor.getString(nameIndex)
            }
        }
        val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        val tempFile = File(context.cacheDir, safeName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tempFile).use { output ->
                input.copyTo(output)
            }
        }
        Pair(tempFile, displayName)
    } catch (e: Exception) {
        null
    }
}
