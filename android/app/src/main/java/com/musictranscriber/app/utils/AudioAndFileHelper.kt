package com.musictranscriber.app.utils

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

class AudioAndFileHelper(private val context: Context) {

    private var recorder: MediaRecorder? = null
    private var currentRecordingFile: File? = null

    /**
     * Запускает запись звука с микрофона в файл .m4a
     */
    fun startRecording(): File {
        stopRecording() // На случай, если предыдущая запись не была закрыта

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
            setAudioSamplingRate(44100)
            setAudioEncodingBitRate(128000)
            setOutputFile(outFile.absolutePath)
            prepare()
            start()
        }

        recorder = mediaRecorder
        currentRecordingFile = outFile
        return outFile
    }

    /**
     * Останавливает запись с микрофона и возвращает готовый файл
     */
    fun stopRecording(): File? {
        return try {
            recorder?.apply {
                stop()
                release()
            }
            recorder = null
            currentRecordingFile
        } catch (e: Exception) {
            recorder?.release()
            recorder = null
            null
        }
    }

    /**
     * Копирует выбранный пользователем аудиофайл (из Uri) во временный кэш для отправки на сервер
     */
    fun copyUriToTempFile(uri: Uri): File? {
        return try {
            val fileName = getFileNameFromUri(uri) ?: "uploaded_audio_${System.currentTimeMillis()}.mp3"
            val tempFile = File(context.cacheDir, fileName)
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                }
            }
            tempFile
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun getFileNameFromUri(uri: Uri): String? {
        var name: String? = null
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        name = cursor.getString(idx)
                    }
                }
            }
        }
        if (name == null) {
            name = uri.path?.substringAfterLast('/')
        }
        return name
    }

    /**
     * Декодирует Base64-строку, сохраняет файл в папку Загрузки (Downloads) и возвращает File из кэша для шаринга
     */
    fun saveBase64ToDownloadsAndCache(base64Data: String, fileName: String, mimeType: String): File {
        val bytes = Base64.decode(base64Data, Base64.DEFAULT)

        // 1. Сохраняем во внутренний кэш для мгновенного открытия через FileProvider
        val cacheFile = File(context.cacheDir, fileName)
        FileOutputStream(cacheFile).use { it.write(bytes) }

        // 2. Дублируем в общую папку "Загрузки" (Downloads), чтобы пользователь легко нашел файл в проводнике
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/MusicTranscriber")
                }
                val resolver = context.contentResolver
                val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (itemUri != null) {
                    resolver.openOutputStream(itemUri)?.use { out ->
                        out.write(bytes)
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val appDir = File(downloadsDir, "MusicTranscriber")
                if (!appDir.exists()) appDir.mkdirs()
                val publicFile = File(appDir, fileName)
                FileOutputStream(publicFile).use { it.write(bytes) }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        return cacheFile
    }

    /**
     * Открывает системное меню отправки/открытия файла (.gp5 в Guitar Pro или .mid в FL Studio Mobile / Telegram)
     */
    fun shareOrOpenFile(file: File, mimeType: String, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
