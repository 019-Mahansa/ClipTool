"""Render vertical 9:16 clips: facecam on top, gameplay below."""
from __future__ import annotations

import os
import shutil
import subprocess  # kept so tests/integrations can monkeypatch clipper.subprocess
import tempfile
import threading
from pathlib import Path

from . import runtime
from .subtitles import group_words, transcribe, write_ass

OUT_W, OUT_H = 1080, 1920
FACE_H = 920
GAME_H = OUT_H - FACE_H

DEFAULT_RESOLUTION = "1080x1920"
DEFAULT_PRESET = "veryfast"

VIDEO_PROFILES = {
    "540x960": {"w": 540, "h": 960, "min_ram_gb": 3, "min_android": 8,
                "label": "540p Ringan (HP lawas)"},
    "720x1280": {"w": 720, "h": 1280, "min_ram_gb": 4, "min_android": 9,
                 "label": "720p Seimbang (Rekomendasi)"},
    "1080x1920": {"w": 1080, "h": 1920, "min_ram_gb": 6, "min_android": 10,
                  "label": "1080p Tajam (Berat)"},
}

ENCODER_PRESETS = {
    "auto_mediacodec": {"label": "Otomatis (MediaCodec → x264)", "min_ram_gb": 3,
                        "min_android": 7},
    "ultrafast": {"label": "x264 Ultrafast (Paling cepat)", "min_ram_gb": 3,
                  "min_android": 7},
    "veryfast": {"label": "x264 Veryfast (Seimbang)", "min_ram_gb": 4,
                 "min_android": 7},
    "faster": {"label": "x264 Faster (Tajam & berat)", "min_ram_gb": 6,
               "min_android": 7},
}

# H.264 encoder candidates, fastest/best first. Options depend on encoder:
# -cq only for NVENC, -crf only for x264, -b:v for openh264.
# h264_mediacodec is only added on Android with the auto_mediacodec preset.
_ENCODERS: list[tuple[str, list[str]]] = [
    ("h264_nvenc", ["-c:v", "h264_nvenc", "-preset", "p5", "-rc", "vbr",
                    "-cq", "21", "-b:v", "0"]),
    ("libx264", ["-c:v", "libx264", "-preset", "veryfast", "-crf", "20"]),
    ("libopenh264", ["-c:v", "libopenh264", "-b:v", "8M"]),
    ("mpeg4", ["-c:v", "mpeg4", "-q:v", "4"]),
]

_probe_cache: dict[str, bool] = {}
_probe_errors: dict[str, str] = {}
_probe_lock = threading.Lock()


def profile_size(resolution: str | None = None) -> tuple[int, int]:
    """Output dimensions for a resolution profile; invalid values use default."""
    profile = VIDEO_PROFILES.get(resolution or "")
    if profile is None:
        return OUT_W, OUT_H
    return int(profile["w"]), int(profile["h"])


def split_heights(out_h: int) -> tuple[int, int]:
    """Facecam/gameplay heights for a given output height (always even)."""
    face_h = round(out_h * FACE_H / OUT_H)
    face_h -= face_h % 2
    if face_h <= 0:
        face_h = 2
    game_h = out_h - face_h
    if game_h <= 0:
        game_h = 2
        face_h = max(out_h - game_h, 2)
    if game_h % 2:
        game_h -= 1
    return face_h, game_h


def _encoder_candidates(preset: str | None = None) -> list[tuple[str, list[str]]]:
    selected = preset if preset in ENCODER_PRESETS else DEFAULT_PRESET
    candidates: list[tuple[str, list[str]]] = []
    if runtime.is_android() and selected == "auto_mediacodec":
        candidates.append(("h264_mediacodec",
                           ["-c:v", "h264_mediacodec", "-b:v", "8M"]))
    candidates.append(_ENCODERS[0])
    x264_preset = selected if selected in ("ultrafast", "veryfast", "faster") else "veryfast"
    candidates.append(("libx264", ["-c:v", "libx264", "-preset", x264_preset,
                                   "-crf", "20"]))
    candidates.extend(_ENCODERS[2:])
    return candidates


def _probe_base_dir() -> str | None:
    """Writable directory for temporary probe files (cache on Android)."""
    for key in ("CLIPTOOL_CLIPS_DIR", "CLIPTOOL_DATA_DIR", "CLIPTOOL_BUFFER_DIR"):
        value = os.environ.get(key)
        if value:
            try:
                Path(value).mkdir(parents=True, exist_ok=True)
                return value
            except OSError:
                continue
    return None


def encoder_works(name: str) -> bool:
    """True if the encoder can actually be used, not just listed.

    `ffmpeg -encoders` still lists h264_nvenc even without an NVIDIA GPU/driver,
    so the encoder must be tried on one frame. The probe feeds a tiny rawvideo
    file because Android FFmpeg builds disable the lavfi input device. The
    result is cached, and the last failure reason is kept for error reporting.
    """
    with _probe_lock:
        if name in _probe_cache:
            return _probe_cache[name]
    ok = False
    error = ""
    tmp_dir: Path | None = None
    try:
        base = _probe_base_dir()
        tmp_dir = Path(tempfile.mkdtemp(prefix="cliptool-probe-", dir=base))
        probe_file = tmp_dir / "probe.yuv"
        # One 64x64 yuv420p frame (neutral grey).
        probe_file.write_bytes(bytes([128]) * (64 * 64 * 3 // 2))
        probe_args = ["-c:v", name]
        if name == "h264_mediacodec":
            probe_args += ["-b:v", "8M"]
        res = runtime.run_media(
            ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
             "-f", "rawvideo", "-pix_fmt", "yuv420p", "-s", "64x64",
             "-r", "1", "-i", str(probe_file), "-frames:v", "1",
             *probe_args, "-f", "null", "-"],
            timeout=30)
        ok = res.returncode == 0
        if not ok:
            error = runtime.error_excerpt(
                res.stderr or res.stdout or "ffmpeg failed", 1200)
    except Exception as exc:
        ok = False
        error = runtime.error_excerpt(str(exc) or exc.__class__.__name__, 1200)
    finally:
        if tmp_dir is not None:
            shutil.rmtree(tmp_dir, ignore_errors=True)
    with _probe_lock:
        _probe_cache[name] = ok
        if ok:
            _probe_errors.pop(name, None)
        else:
            _probe_errors[name] = error or "ffmpeg failed"
    return ok


def _probe_error_summary(preset: str | None = None) -> str:
    """Compact per-encoder failure reasons, for the no-encoder error message."""
    parts: list[str] = []
    for name, _ in _encoder_candidates(preset):
        error = _probe_errors.get(name)
        if not error:
            continue
        parts.append(f"{name}: {runtime.error_excerpt(error, 400)}")
    return "; ".join(parts)


def video_encoders(preset: str | None = None) -> list[list[str]]:
    """Encoder arguments that work, in preference order. Empty if none."""
    return [args for name, args in _encoder_candidates(preset)
            if encoder_works(name)]


def has_nvenc() -> bool:
    return encoder_works("h264_nvenc")


def _clamp_rect(src_w: int, src_h: int, rect: dict,
                default: tuple[float, float, float, float] = (0.0, 0.0, 1.0, 1.0)
                ) -> tuple[int, int, int, int]:
    dx, dy, dw, dh = default
    x = min(max(float(rect.get("x", dx)), 0.0), 1.0)
    y = min(max(float(rect.get("y", dy)), 0.0), 1.0)
    w = min(max(float(rect.get("w", dw)), 0.0), 1.0 - x)
    h = min(max(float(rect.get("h", dh)), 0.0), 1.0 - y)
    px, py = round(x * src_w), round(y * src_h)
    pw, ph = round(w * src_w), round(h * src_h)
    # keep the crop area inside the frame, including at x/y = 100%
    px, py = min(px, max(src_w - 16, 0)), min(py, max(src_h - 16, 0))
    min_w, min_h = min(16, src_w), min(16, src_h)
    pw = max(min(pw, src_w - px), min_w)
    ph = max(min(ph, src_h - py), min_h)
    return px, py, pw, ph


def build_filter(src_w: int, src_h: int, webcam: dict, gameplay: dict,
                 extra: str = "", out_w: int = OUT_W,
                 out_h: int = OUT_H) -> str:
    fx, fy, fw, fh = _clamp_rect(src_w, src_h, webcam, (0.68, 0.03, 0.29, 0.40))
    gx, gy, gw, gh = _clamp_rect(src_w, src_h, gameplay)
    face_h, game_h = split_heights(out_h)
    return (
        f"[0:v]setpts=PTS-STARTPTS,split=2[g][f];"
        f"[f]crop={fw}:{fh}:{fx}:{fy},"
        f"scale={out_w}:{face_h}:force_original_aspect_ratio=increase,"
        f"crop={out_w}:{face_h},setsar=1[face];"
        f"[g]crop={gw}:{gh}:{gx}:{gy},"
        f"scale={out_w}:{game_h}:force_original_aspect_ratio=increase,"
        f"crop={out_w}:{game_h},setsar=1[game];"
        f"[face][game]vstack=inputs=2,pad={out_w}:{out_h}:0:0:black{extra}[v]"
    )


def pick_segments(
    entries: list[tuple[str, float, float]], t0: float, t1: float
) -> list[str]:
    return [
        name
        for name, segment_start, segment_end in entries
        if segment_end > t0 and segment_start < t1
    ]


def _first_pts(path: Path, stream: str) -> float | None:
    out = runtime.run_media(
        ["ffprobe", "-v", "error", "-select_streams", stream,
         "-show_entries", "packet=pts_time", "-of", "csv=p=0",
         "-read_intervals", "%+#1", str(path)],
        timeout=60).stdout.strip()
    try:
        return float(out.split(",")[0])
    except (ValueError, IndexError):
        return None


def _has_audio(path: Path) -> bool:
    out = runtime.run_media(
        ["ffprobe", "-v", "error", "-select_streams", "a",
         "-show_entries", "stream=index", "-of", "csv=p=0", str(path)],
        timeout=60).stdout.strip()
    return bool(out)


def _audio_chain(first_segment: Path) -> str:
    """Correct audio that arrives late/too early from two separate HLS inputs.

    shortcut: only the start offset of the first segment; if audio still drifts
    mid-clip, per-segment correction is needed.
    """
    vstart = _first_pts(first_segment, "v:0")
    astart = _first_pts(first_segment, "a:0")
    delta = (astart - vstart) if vstart is not None and astart is not None else 0.0
    # Video is mapped to its own start (setpts). Audio must follow video:
    # audio that starts later is delayed, audio that starts earlier is trimmed.
    if delta > 0.05:
        ms = int(round(delta * 1000))
        return f"adelay={ms}|{ms},aresample=async=1:first_pts=0"
    if delta < -0.05:
        return f"atrim=start={-delta:.3f},asetpts=PTS-STARTPTS,aresample=async=1:first_pts=0"
    return "aresample=async=1:first_pts=0"


def _probe_size(segments: list[str], workdir: Path) -> tuple[int, int]:
    out = runtime.run_media(
        ["ffprobe", "-v", "error", "-select_streams", "v:0",
         "-show_entries", "stream=width,height", "-of", "csv=p=0",
         str(workdir / segments[0])],
        timeout=60).stdout.strip()
    try:
        w, h = (int(v) for v in out.split(",")[:2])
        return w, h
    except ValueError:
        return 1920, 1080


def _burn_subtitles(list_file: Path, workdir: Path, out_stem: str,
                    opts: dict, audio_filter: str, log,
                    out_w: int = OUT_W, out_h: int = OUT_H) -> str:
    wav = workdir / f"sub_{out_stem}.wav"
    ass_name = f"sub_{out_stem}.ass"
    try:
        cmd = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
               "-f", "concat", "-safe", "0", "-i", str(list_file),
               "-vn", "-ac", "1", "-ar", "16000"]
        if audio_filter:
            cmd += ["-af", audio_filter]
        cmd.append(str(wav))
        res = runtime.run_media(cmd)
        if res.returncode != 0:
            raise RuntimeError(runtime.error_excerpt(
                res.stderr or "", 800) or "ffmpeg failed")
        words = transcribe(wav, opts.get("model", "small"), opts.get("language"))
        chunks = group_words(words)
        if not chunks:
            return ""
        font_size = max(10, round(int(opts.get("size", 76)) * out_h / OUT_H))
        write_ass(chunks, workdir / ass_name, width=out_w, height=out_h,
                  font_size=font_size, pos_y=float(opts.get("y", 0.51)))
        log(f"subtitle: {len(chunks)} lines")
        return f",ass={ass_name}"
    except Exception as exc:
        log(f"subtitle skipped: {exc}")
        return ""
    finally:
        wav.unlink(missing_ok=True)


def render(segments: list[str], out_path: Path, rects: dict, workdir: Path,
           log=print, subtitle_opts: dict | None = None,
           max_duration: float | None = None,
           render_opts: dict | None = None) -> Path:
    out_path = Path(out_path)
    workdir = Path(workdir)
    resolution = None
    preset = None
    if render_opts:
        resolution = render_opts.get("resolution") or render_opts.get("video_resolution")
        preset = render_opts.get("preset") or render_opts.get("video_preset")
    out_w, out_h = profile_size(resolution)

    stem = out_path.stem
    list_file = workdir / f"concat_{stem}.txt"
    list_file.write_text(
        "".join(f"file '{(workdir / s).as_posix()}'\n" for s in segments), encoding="utf-8")

    src_w, src_h = _probe_size(segments, workdir)
    first = workdir / segments[0]
    has_audio = _has_audio(first)
    audio_filter = _audio_chain(first) if has_audio else ""

    extra = ""
    if has_audio and subtitle_opts and subtitle_opts.get("enabled"):
        extra = _burn_subtitles(list_file, workdir, stem, subtitle_opts,
                                audio_filter, log, out_w, out_h)

    video_filter = build_filter(src_w, src_h, rects.get("webcam", {}),
                                rects.get("gameplay", {}), extra,
                                out_w=out_w, out_h=out_h)
    filters = [video_filter]
    if has_audio:
        filters.append(f"[0:a]{audio_filter}[a]")

    base = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
            "-f", "concat", "-safe", "0", "-i", str(list_file),
            "-filter_complex", ";".join(filters), "-map", "[v]"]
    if has_audio:
        base += ["-map", "[a]", "-c:a", "aac", "-b:a", "128k"]
    if max_duration:
        base += ["-t", f"{max_duration:g}"]

    if render_opts is None:
        encoders = video_encoders()
    else:
        encoders = video_encoders(preset)
    if not encoders:
        list_file.unlink(missing_ok=True)
        (workdir / f"sub_{stem}.ass").unlink(missing_ok=True)
        detail = _probe_error_summary(preset if render_opts is not None else None)
        message = "no usable video encoder; check your ffmpeg install"
        if detail:
            message += f" ({detail})"
        raise RuntimeError(message)

    last_error = ""
    for enc in encoders:
        cmd = [*base, *enc, "-movflags", "+faststart", str(out_path)]
        log("render: " + " ".join(cmd))
        res = runtime.run_media(cmd, cwd=workdir)
        if res.returncode == 0:
            break
        last_error = runtime.error_excerpt(res.stderr or "", 1600)
        log(f"encoder {enc[1]} failed, trying next: "
            f"{runtime.error_excerpt(last_error, 800)}")
        out_path.unlink(missing_ok=True)
    else:
        list_file.unlink(missing_ok=True)
        (workdir / f"sub_{stem}.ass").unlink(missing_ok=True)
        raise RuntimeError(last_error or "ffmpeg failed")

    list_file.unlink(missing_ok=True)
    (workdir / f"sub_{stem}.ass").unlink(missing_ok=True)
    return out_path
