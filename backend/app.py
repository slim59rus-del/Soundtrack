import os
import shutil
import subprocess
import tempfile
import uuid
from typing import Any, Dict, List, Optional

import librosa
import numpy as np
import pretty_midi
import torch
from basic_pitch import ICASSP_2022_MODEL_PATH
from basic_pitch.inference import predict
from fastapi import FastAPI, File, Form, HTTPException, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from faster_whisper import WhisperModel

app = FastAPI(title="Music Transcriber API", version="1.0.0")

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

DEVICE = "cuda" if torch.cuda.is_available() else "cpu"
COMPUTE_TYPE = "float16" if DEVICE == "cuda" else "int8"

whisper_model = WhisperModel("small", device=DEVICE, compute_type=COMPUTE_TYPE)

GUITAR_TUNING = [
    {"string": 6, "name": "E", "open_midi": 40},
    {"string": 5, "name": "A", "open_midi": 45},
    {"string": 4, "name": "D", "open_midi": 50},
    {"string": 3, "name": "G", "open_midi": 55},
    {"string": 2, "name": "B", "open_midi": 59},
    {"string": 1, "name": "e", "open_midi": 64},
]

NOTE_NAMES = ["C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B"]


def _build_chord_templates() -> Dict[str, np.ndarray]:
    templates = {}
    major_intervals = [0, 4, 7]
    minor_intervals = [0, 3, 7]
    seventh_intervals = [0, 4, 7, 10]

    for root_idx, root_name in enumerate(NOTE_NAMES):
        vec_maj = np.zeros(12)
        for interval in major_intervals:
            vec_maj[(root_idx + interval) % 12] = 1.0
        templates[root_name] = vec_maj / np.linalg.norm(vec_maj)

        vec_min = np.zeros(12)
        for interval in minor_intervals:
            vec_min[(root_idx + interval) % 12] = 1.0
        templates[f"{root_name}m"] = vec_min / np.linalg.norm(vec_min)

        vec_7 = np.zeros(12)
        for interval in seventh_intervals:
            vec_7[(root_idx + interval) % 12] = 1.0
        templates[f"{root_name}7"] = vec_7 / np.linalg.norm(vec_7)

    return templates


CHORD_TEMPLATES = _build_chord_templates()


def separate_stems(audio_path: str, output_dir: str) -> Dict[str, str]:
    cmd = [
        "demucs",
        "-n",
        "htdemucs",
        "--two-stems=vocals",
        "-o",
        output_dir,
        audio_path,
    ]
    process = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    if process.returncode != 0:
        raise RuntimeError(f"Ошибка Demucs: {process.stderr}")

    base_name = os.path.splitext(os.path.basename(audio_path))[0]
    stems_folder = os.path.join(output_dir, "htdemucs", base_name)
    vocals_path = os.path.join(stems_folder, "vocals.wav")
    no_vocals_path = os.path.join(stems_folder, "no_vocals.wav")

    if not os.path.exists(vocals_path) or not os.path.exists(no_vocals_path):
        raise FileNotFoundError("Demucs не создал ожидаемые дорожки vocals.wav / no_vocals.wav")

    return {"vocals": vocals_path, "accompaniment": no_vocals_path}


def transcribe_lyrics(vocals_path: str, language: Optional[str] = None) -> List[Dict[str, Any]]:
    segments, _ = whisper_model.transcribe(
        vocals_path,
        language=language if language and language != "auto" else None,
        vad_filter=True,
        beam_size=5,
    )
    lyrics = []
    for seg in segments:
        text = seg.text.strip()
        if text:
            lyrics.append({
                "start": round(seg.start, 2),
                "end": round(seg.end, 2),
                "text": text,
            })
    return lyrics


def detect_chords(audio_path: str, hop_length: int = 4096) -> List[Dict[str, Any]]:
    y, sr = librosa.load(audio_path, sr=22050, mono=True)
    y_harmonic, _ = librosa.effects.hpss(y)
    chroma = librosa.feature.chroma_cqt(y=y_harmonic, sr=sr, hop_length=hop_length)

    frame_times = librosa.frames_to_time(np.arange(chroma.shape[1]), sr=sr, hop_length=hop_length)
    raw_chords = []

    for i in range(chroma.shape[1]):
        frame_vec = chroma[:, i]
        norm = np.linalg.norm(frame_vec)
        if norm < 1e-4:
            raw_chords.append((frame_times[i], "N"))
            continue

        frame_vec = frame_vec / norm
        best_chord = "N"
        best_score = 0.55

        for chord_name, template in CHORD_TEMPLATES.items():
            score = float(np.dot(frame_vec, template))
            if score > best_score:
                best_score = score
                best_chord = chord_name

        raw_chords.append((frame_times[i], best_chord))

    merged_chords: List[Dict[str, Any]] = []
    if not raw_chords:
        return merged_chords

    current_chord = raw_chords[0][1]
    start_time = raw_chords[0][0]

    for t, chord in raw_chords[1:]:
        if chord != current_chord:
            if current_chord != "N" and (t - start_time) >= 0.4:
                merged_chords.append({
                    "start": round(float(start_time), 2),
                    "end": round(float(t), 2),
                    "chord": current_chord,
                })
            current_chord = chord
            start_time = t

    total_duration = float(librosa.get_duration(y=y, sr=sr))
    if current_chord != "N" and (total_duration - start_time) >= 0.4:
        merged_chords.append({
            "start": round(float(start_time), 2),
            "end": round(total_duration, 2),
            "chord": current_chord,
        })

    return merged_chords
def _midi_pitch_to_guitar_tab(pitch: int, prev_fret: int = 3) -> Optional[Dict[str, Any]]:
    candidates = []
    for s in GUITAR_TUNING:
        fret = pitch - s["open_midi"]
        if 0 <= fret <= 22:
            cost = abs(fret - prev_fret) + (fret * 0.15)
            candidates.append((cost, s["string"], s["name"], fret))

    if not candidates:
        return None

    candidates.sort(key=lambda x: x[0])
    _, string_num, string_name, fret = candidates[0]
    return {
        "string": string_num,
        "string_name": string_name,
        "fret": fret,
        "note_name": pretty_midi.note_number_to_name(pitch),
        "midi": pitch,
    }


def extract_notes_and_tabs(audio_path: str) -> Dict[str, Any]:
    _, midi_data, _ = predict(
        audio_path,
        ICASSP_2022_MODEL_PATH,
        onset_threshold=0.5,
        frame_threshold=0.3,
        minimum_note_length=80.0,
    )

    notes_list: List[Dict[str, Any]] = []
    for instrument in midi_data.instruments:
        for note in instrument.notes:
            if 40 <= note.pitch <= 86:
                notes_list.append({
                    "start": round(float(note.start), 2),
                    "end": round(float(note.end), 2),
                    "pitch": int(note.pitch),
                    "velocity": int(note.velocity),
                })

    notes_list.sort(key=lambda x: (x["start"], x["pitch"]))

    tab_events: List[Dict[str, Any]] = []
    last_fret = 3
    for n in notes_list:
        mapping = _midi_pitch_to_guitar_tab(n["pitch"], prev_fret=last_fret)
        if mapping:
            last_fret = mapping["fret"]
            tab_events.append({
                "start": n["start"],
                "end": n["end"],
                "note": mapping["note_name"],
                "midi": n["pitch"],
                "string": mapping["string"],
                "fret": mapping["fret"],
            })

    ascii_tab = _render_ascii_tab(tab_events)
    return {
        "events": tab_events,
        "ascii_tab": ascii_tab,
    }


def _render_ascii_tab(tab_events: List[Dict[str, Any]], step_sec: float = 0.25, cols_per_line: int = 48) -> str:
    if not tab_events:
        return "Ноты в гитарном диапазоне не обнаружены."

    max_time = max(e["end"] for e in tab_events)
    total_steps = int(np.ceil(max_time / step_sec)) + 1

    grid = [["--" for _ in range(total_steps)] for _ in range(6)]

    for ev in tab_events:
        col = min(int(round(ev["start"] / step_sec)), total_steps - 1)
        row = ev["string"] - 1
        fret_str = str(ev["fret"])
        grid[row][col] = fret_str.ljust(2, "-")

    string_labels = ["e|", "B|", "G|", "D|", "A|", "E|"]
    blocks = []

    for start_col in range(0, total_steps, cols_per_line):
        end_col = min(start_col + cols_per_line, total_steps)
        time_header = f"[{round(start_col * step_sec, 1)}s - {round(end_col * step_sec, 1)}s]"
        lines = [time_header]
        for s_idx in range(6):
            segment = "".join(grid[s_idx][start_col:end_col])
            lines.append(f"{string_labels[s_idx]}{segment}|")
        blocks.append("\n".join(lines))

    return "\n\n".join(blocks)


@app.get("/health")
def health_check() -> Dict[str, str]:
    return {"status": "ok", "device": DEVICE}


@app.post("/analyze")
async def analyze_audio(
    file: UploadFile = File(...),
    language: str = Form("auto"),
    separate: bool = Form(True),
) -> Dict[str, Any]:
    if not file.filename:
        raise HTTPException(status_code=400, detail="Файл не передан.")

    temp_dir = tempfile.mkdtemp(prefix=f"music_ai_{uuid.uuid4().hex[:8]}_")
    try:
        ext = os.path.splitext(file.filename)[1] or ".mp3"
        input_path = os.path.join(temp_dir, f"input{ext}")
        with open(input_path, "wb") as buffer:
            shutil.copyfileobj(file.file, buffer)

        if separate:
            stems = separate_stems(input_path, temp_dir)
            vocals_source = stems["vocals"]
            music_source = stems["accompaniment"]
        else:
            vocals_source = input_path
            music_source = input_path

        lyrics = transcribe_lyrics(vocals_source, language=language)
        chords = detect_chords(music_source)
        tabs_data = extract_notes_and_tabs(music_source)

        return {
            "filename": file.filename,
            "lyrics": lyrics,
            "chords": chords,
            "tabs": tabs_data["events"],
            "ascii_tab": tabs_data["ascii_tab"],
        }

    except Exception as exc:
        raise HTTPException(status_code=500, detail=str(exc)) from exc
    finally:
        shutil.rmtree(temp_dir, ignore_errors=True)
