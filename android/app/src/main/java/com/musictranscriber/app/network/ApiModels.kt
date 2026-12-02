package com.musictranscriber.app.network

import com.google.gson.annotations.SerializedName

data class AnalysisResponse(
    @SerializedName("filename") val filename: String,
    @SerializedName("bpm") val bpm: Float,
    @SerializedName("lyrics") val lyrics: List<LyricSegment>,
    @SerializedName("chords") val chords: List<ChordSegment>,
    @SerializedName("notes") val notes: List<NoteEvent>,
    @SerializedName("ascii_tab") val asciiTab: String,
    @SerializedName("gp5_filename") val gp5Filename: String,
    @SerializedName("gp5_base64") val gp5Base64: String,
    @SerializedName("fl_midi_filename") val flMidiFilename: String,
    @SerializedName("fl_midi_base64") val flMidiBase64: String
)

data class LyricSegment(
    @SerializedName("start") val start: Float,
    @SerializedName("end") val end: Float,
    @SerializedName("text") val text: String
)

data class ChordSegment(
    @SerializedName("start") val start: Float,
    @SerializedName("end") val end: Float,
    @SerializedName("chord") val chord: String,
    @SerializedName("confidence") val confidence: Float
)

data class NoteEvent(
    @SerializedName("start") val start: Float,
    @SerializedName("end") val end: Float,
    @SerializedName("midi") val midi: Int,
    @SerializedName("note") val note: String,
    @SerializedName("velocity") val velocity: Int
)

data class HealthResponse(
    @SerializedName("status") val status: String,
    @SerializedName("version") val version: String,
    @SerializedName("chord_templates_count") val chordTemplatesCount: Int
)
