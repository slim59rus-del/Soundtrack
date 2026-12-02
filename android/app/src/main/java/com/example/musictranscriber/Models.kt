package com.example.musictranscriber

import com.google.gson.annotations.SerializedName

data class LyricSegment(
    val start: Double = 0.0,
    val end: Double = 0.0,
    val text: String = ""
)

data class ChordSegment(
    val start: Double = 0.0,
    val end: Double = 0.0,
    val chord: String = ""
)

data class NoteItem(
    val start: Double = 0.0,
    val end: Double = 0.0,
    val pitch: Int = 0,
    @SerializedName("note_name") val noteName: String = "",
    val velocity: Int = 80,
    val string: Int = 1,
    val fret: Int = 0
)

data class AnalyzeResponse(
    @SerializedName("session_id") val sessionId: String? = null,
    val filename: String = "track.mp3",
    val language: String = "unknown",
    val bpm: Int = 120,
    val lyrics: List<LyricSegment> = emptyList(),
    val chords: List<ChordSegment> = emptyList(),
    val notes: List<NoteItem> = emptyList(),
    @SerializedName("ascii_tab") val asciiTab: String = "",
    @SerializedName("gp5_filename") val gp5Filename: String = "track.gp5",
    @SerializedName("gp5_base64") val gp5Base64: String? = null,
    @SerializedName("fl_midi_filename") val flMidiFilename: String = "track_fl_studio.mid",
    @SerializedName("fl_midi_base64") val flMidiBase64: String? = null
)

data class HistoryItem(
    val id: String,
    val timestamp: Long,
    val dateFormatted: String,
    val result: AnalyzeResponse
)
