package com.example.musictranscriber.network

import com.google.gson.annotations.SerializedName

data class AnalyzeResponse(
    @SerializedName("filename") val filename: String = "",
    @SerializedName("lyrics") val lyrics: List<LyricSegment> = emptyList(),
    @SerializedName("chords") val chords: List<ChordSegment> = emptyList(),
    @SerializedName("tabs") val tabs: List<TabEvent> = emptyList(),
    @SerializedName("ascii_tab") val asciiTab: String = ""
)

data class LyricSegment(
    @SerializedName("start") val start: Double,
    @SerializedName("end") val end: Double,
    @SerializedName("text") val text: String
)

data class ChordSegment(
    @SerializedName("start") val start: Double,
    @SerializedName("end") val end: Double,
    @SerializedName("chord") val chord: String
)

data class TabEvent(
    @SerializedName("start") val start: Double,
    @SerializedName("end") val end: Double,
    @SerializedName("note") val note: String,
    @SerializedName("midi") val midi: Int,
    @SerializedName("string") val string: Int,
    @SerializedName("fret") val fret: Int
)
