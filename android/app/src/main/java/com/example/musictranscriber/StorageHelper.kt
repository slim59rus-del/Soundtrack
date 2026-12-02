package com.example.musictranscriber

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object StorageHelper {
    private const val PREFS_NAME = "music_transcriber_prefs"
    private const val KEY_SERVER_URL = "server_url"
    private const val HISTORY_FILE_NAME = "transcribed_history.json"
    private val gson = Gson()

    fun saveServerUrl(context: Context, url: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SERVER_URL, url.trim())
            .apply()
    }

    fun getServerUrl(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SERVER_URL, "") ?: ""
    }

    /**
     * Декодирует Base64 и сохраняет файл (.gp5 или .mid) в системную папку Downloads.
     */
    fun saveBase64ToDownloads(
        context: Context,
        base64Data: String?,
        fileName: String,
        mimeType: String
    ): Result<String> {
        if (base64Data.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("Данные файла отсутствуют в ответе сервера"))
        }

        return try {
            val fileBytes = Base64.decode(base64Data, Base64.DEFAULT)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val contentValues = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }

                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
                    ?: return Result.failure(IllegalStateException("Не удалось создать файл в Downloads"))

                resolver.openOutputStream(uri)?.use { outputStream ->
                    outputStream.write(fileBytes)
                    outputStream.flush()
                }

                contentValues.clear()
                contentValues.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, contentValues, null, null)

                Result.success("Сохранено в Загрузки: $fileName")
            } else {
                @Suppress("DEPRECATION")
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!downloadsDir.exists()) downloadsDir.mkdirs()

                val targetFile = File(downloadsDir, fileName)
                FileOutputStream(targetFile).use { fos ->
                    fos.write(fileBytes)
                    fos.flush()
                }
                Result.success("Сохранено: ${targetFile.absolutePath}")
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun loadHistory(context: Context): List<HistoryItem> {
        return try {
            val file = File(context.filesDir, HISTORY_FILE_NAME)
            if (!file.exists()) return emptyList()
            val json = file.readText(Charsets.UTF_8)
            val type = object : TypeToken<List<HistoryItem>>() {}.type
            gson.fromJson<List<HistoryItem>>(json, type) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun addToHistory(context: Context, response: AnalyzeResponse): List<HistoryItem> {
        val current = loadHistory(context).toMutableList()
        val sdf = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault())
        val newItem = HistoryItem(
            id = UUID.randomUUID().toString(),
            timestamp = System.currentTimeMillis(),
            dateFormatted = sdf.format(Date()),
            result = response
        )
        current.add(0, newItem)
        // Храним последние 30 распознанных песен
        val trimmed = current.take(30)
        saveHistoryList(context, trimmed)
        return trimmed
    }

    fun deleteFromHistory(context: Context, itemId: String): List<HistoryItem> {
        val updated = loadHistory(context).filterNot { it.id == itemId }
        saveHistoryList(context, updated)
        return updated
    }

    private fun saveHistoryList(context: Context, list: List<HistoryItem>) {
        try {
            val file = File(context.filesDir, HISTORY_FILE_NAME)
            file.writeText(gson.toJson(list), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }
}
