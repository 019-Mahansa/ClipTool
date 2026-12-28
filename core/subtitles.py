"""Transcribe clips and build ASS subtitles (burn-in)."""
from __future__ import annotations

import threading
import wave
from pathlib import Path
from typing import TYPE_CHECKING

if TYPE_CHECKING:  # pragma: no cover - only for type checkers, never imported at runtime
    import numpy as np

_models: dict[tuple[str, str], object] = {}
_model_lock = threading.Lock()
_cpu_only = False


def _model(size: str):
    global _cpu_only
    if _cpu_only:
        return _model_cpu(size)
    key = (size, "cuda")
    try:
        with _model_lock:
            if key not in _models:
                from faster_whisper import WhisperModel
                _models[key] = WhisperModel(size, device="cuda", compute_type="float16")
            return _models[key]
    except Exception:
        _cpu_only = True
        return _model_cpu(size)


def _model_cpu(size: str):
    key = (size, "cpu")
    with _model_lock:
        if key not in _models:
            from faster_whisper import WhisperModel
            _models[key] = WhisperModel(size, device="cpu", compute_type="int8")
        return _models[key]


def _load_wav(path: Path) -> np.ndarray:
    """Read 16 kHz mono 16-bit WAV (ffmpeg output) into a float32 array.

    This way faster-whisper does not decode through PyAV, so the `av` version no
    longer affects transcription timing (the cause of subtitle/audio drift).
    """
    import numpy as np

    with wave.open(str(path), "rb") as w:
        if w.getsampwidth() != 2:
            raise ValueError(f"WAV harus 16-bit, dapat {w.getsampwidth() * 8}-bit")
        channels = w.getnchannels()
        raw = w.readframes(w.getnframes())
    data = np.frombuffer(raw, dtype=np.int16)
    if channels > 1:
        data = data.reshape(-1, channels).mean(axis=1).astype(np.int16)
    return data.astype(np.float32) / 32768.0


def _run(model, samples: np.ndarray, language: str | None) -> list[dict]:
    # segments is a generator: transcription only runs when iterated,
    # so CUDA errors show up here, not when the model is created.
    segments, _ = model.transcribe(
        samples, word_timestamps=True, vad_filter=True, language=language)
    words = []
    for seg in segments:
        for word in seg.words or []:
            text = word.word.strip()
            if text:
                words.append({"start": word.start, "end": word.end, "text": text})
    return words


def transcribe(audio: Path, model_size: str = "small", language: str | None = None) -> list[dict]:
    global _cpu_only
    samples = _load_wav(audio)
    try:
        return _run(_model(model_size), samples, language)
    except Exception as exc:
        msg = str(exc).lower()
        if _cpu_only or not any(k in msg for k in ("cublas", "cudnn", "cuda", ".dll")):
            raise
        print(f"CUDA unavailable ({exc}); switching to CPU.")
        _cpu_only = True
        return _run(_model_cpu(model_size), samples, language)


def group_words(words: list[dict], max_words: int = 3, max_chars: int = 20,
                max_dur: float = 2.2, max_gap: float = 0.7) -> list[dict]:
    chunks: list[list[dict]] = []
    current_chunk: list[dict] = []

    for word in words:
        if current_chunk:
            gap_seconds = word["start"] - current_chunk[-1]["end"]
            candidate_text = " ".join(
                item["text"] for item in [*current_chunk, word]
            )
            chunk_duration = word["end"] - current_chunk[0]["start"]
            should_start_new_chunk = (
                len(current_chunk) >= max_words
                or gap_seconds > max_gap
                or len(candidate_text) > max_chars
                or chunk_duration > max_dur
            )
            if should_start_new_chunk:
                chunks.append(current_chunk)
                current_chunk = []

        current_chunk.append(word)

    if current_chunk:
        chunks.append(current_chunk)

    return [
        {
            "start": chunk[0]["start"],
            "end": chunk[-1]["end"],
            "text": " ".join(word["text"] for word in chunk),
        }
        for chunk in chunks
    ]


def _ass_time(seconds: float) -> str:
    centiseconds = int(round(max(seconds, 0) * 100))
    hours, remainder = divmod(centiseconds, 360000)
    minutes, remainder = divmod(remainder, 6000)
    whole_seconds, centiseconds = divmod(remainder, 100)
    return f"{hours}:{minutes:02d}:{whole_seconds:02d}.{centiseconds:02d}"


def _escape(text: str) -> str:
    return text.replace("\\", "/").replace("{", "(").replace("}", ")")


def write_ass(chunks: list[dict], path: Path, width: int = 1080, height: int = 1920,
              font_size: int = 76, pos_y: float = 0.51) -> Path:
    header = f"""[Script Info]
ScriptType: v4.00+
PlayResX: {width}
PlayResY: {height}
WrapStyle: 2
ScaledBorderAndShadow: yes

[V4+ Styles]
Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding
Style: Default,Arial,{font_size},&H00FFFFFF,&H000000FF,&H00000000,&H80000000,-1,0,0,0,100,100,0,0,1,7,2,5,40,40,0,1

[Events]
Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text
"""
    y = min(max(round(pos_y * height), font_size), max(height - font_size, 0))
    lines = [header]
    for chunk in chunks:
        text = _escape(chunk["text"])
        lines.append(
            f"Dialogue: 0,{_ass_time(chunk['start'])},{_ass_time(chunk['end'])},Default,,0,0,0,,"
            f"{{\\pos({width // 2},{y})}}{text}\n")
    path.write_text("".join(lines), encoding="utf-8")
    return path
