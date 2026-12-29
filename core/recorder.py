"""Record a YouTube live into 2-second segments, plus resolve and prune helpers."""
from __future__ import annotations

import json
import subprocess
import sys
import time
from pathlib import Path

from . import runtime

YTDLP = [sys.executable, "-m", "yt_dlp"]


def _resolve_payload(info: dict) -> dict:
    return {
        "id": info.get("id", ""),
        "title": info.get("title", ""),
        "channel": info.get("channel") or info.get("uploader") or "unknown",
        "live_status": info.get("live_status", ""),
        "is_live": info.get("live_status") in ("is_live", "is_upcoming") or bool(info.get("is_live")),
        "thumbnail": info.get("thumbnail") or (
            f"https://i.ytimg.com/vi/{info['id']}/hqdefault.jpg" if info.get("id") else ""),
    }


def _extract_info_inprocess(url: str, opts: dict) -> dict:
    try:
        import yt_dlp
    except Exception as exc:  # pragma: no cover - only when yt-dlp is missing
        raise RuntimeError(f"yt-dlp is not available: {exc}") from exc
    try:
        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=False)
    except Exception as exc:
        raise RuntimeError(runtime.error_excerpt(str(exc), 800) or "yt-dlp failed") from exc
    if not isinstance(info, dict):
        raise RuntimeError("yt-dlp failed")
    return info


def resolve(url: str) -> dict:
    if runtime.use_inprocess_ytdlp():
        info = _extract_info_inprocess(
            url, {"quiet": True, "no_warnings": True, "noplaylist": True})
        return _resolve_payload(info)
    res = subprocess.run(
        [*YTDLP, "-J", "--no-warnings", "--no-playlist", url],
        capture_output=True, text=True, timeout=120)
    if res.returncode != 0:
        raise RuntimeError(runtime.error_excerpt(res.stderr or "", 800) or "yt-dlp failed")
    info = json.loads(res.stdout)
    return _resolve_payload(info)


def _stream_urls(url: str) -> list[str]:
    if runtime.use_inprocess_ytdlp():
        info = _extract_info_inprocess(
            url, {"quiet": True, "no_warnings": True, "noplaylist": True,
                  "format": "bv*+ba/b"})
        urls: list[str] = []
        for item in info.get("requested_formats") or []:
            if isinstance(item, dict) and item.get("url"):
                urls.append(str(item["url"]).strip())
        if not urls and info.get("url"):
            urls.append(str(info["url"]).strip())
        urls = [u for u in urls if u]
        if not urls:
            raise RuntimeError("empty stream URL")
        return urls[:2]
    res = subprocess.run(
        [*YTDLP, "-g", "--no-warnings", "--no-playlist",
         "-f", "bv*+ba/b", url],
        capture_output=True, text=True, timeout=120)
    if res.returncode != 0:
        raise RuntimeError(runtime.error_excerpt(res.stderr or "", 800) or "failed to get stream URL")
    urls = [line.strip() for line in res.stdout.splitlines() if line.strip()]
    if not urls:
        raise RuntimeError("empty stream URL")
    return urls[:2]


def _section_path(out: Path) -> Path | None:
    if out.exists():
        return out
    candidates = [p for p in out.parent.glob(out.stem + ".*")
                  if p.is_file() and not p.name.endswith(".part")]
    return candidates[0] if candidates else None


def download_section(url: str, start: float, end: float, out: Path) -> Path:
    """Download only the [start, end] part of a replay (video seconds)."""
    if runtime.is_android():
        # Inside the APK there is no standalone `ffmpeg` executable that
        # yt-dlp could spawn, so resolve the stream URLs with yt-dlp and do the
        # section download/encode through FFmpegKit via runtime.run_media.
        return _download_section_android(url, start, end, out)
    if runtime.use_inprocess_ytdlp():
        return _download_section_inprocess(url, start, end, out)
    res = subprocess.run(
        [*YTDLP, "--no-warnings", "--no-playlist",
         "--download-sections", f"*{start:g}-{end:g}",
         "--force-keyframes-at-cuts", "--merge-output-format", "mp4",
         "-f", "bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b",
         "-o", str(out), url],
        capture_output=True, text=True, timeout=600)
    path = _section_path(out)
    if res.returncode != 0 or path is None:
        raise RuntimeError(runtime.error_excerpt(res.stderr or "", 800) or "failed to download video section")
    return path


def _download_section_inprocess(url: str, start: float, end: float,
                                out: Path) -> Path:
    try:
        import yt_dlp
    except Exception as exc:  # pragma: no cover - only when yt-dlp is missing
        raise RuntimeError(f"yt-dlp is not available: {exc}") from exc
    opts = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "format": "bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b",
        "outtmpl": str(out),
        "merge_output_format": "mp4",
        "force_keyframes_at_cuts": True,
    }
    try:
        from yt_dlp.utils import download_range_func
        opts["download_ranges"] = download_range_func(None, [(start, end)])
    except Exception:  # pragma: no cover - old yt-dlp without range helper
        pass
    try:
        with yt_dlp.YoutubeDL(opts) as ydl:
            ydl.download([url])
    except Exception as exc:
        raise RuntimeError(
            f"failed to download video section: {runtime.error_excerpt(str(exc), 800)}") from exc
    path = _section_path(out)
    if path is None:
        raise RuntimeError("failed to download video section")
    return path


def _download_section_android(url: str, start: float, end: float,
                              out: Path) -> Path:
    """Android path: resolve formats with yt-dlp, cut with FFmpegKit."""
    try:
        import yt_dlp
    except Exception as exc:  # pragma: no cover - only when yt-dlp is missing
        raise RuntimeError(f"yt-dlp is not available: {exc}") from exc
    opts = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "format": "bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/bv*+ba/b",
    }
    try:
        with yt_dlp.YoutubeDL(opts) as ydl:
            info = ydl.extract_info(url, download=False)
    except Exception as exc:
        raise RuntimeError(
            f"failed to resolve replay stream: {runtime.error_excerpt(str(exc), 800)}") from exc
    if not isinstance(info, dict):
        raise RuntimeError("failed to resolve replay stream")

    formats = info.get("requested_formats") or [info]
    formats = [fmt for fmt in formats if isinstance(fmt, dict)]
    if not formats or any(not fmt.get("url") for fmt in formats):
        raise RuntimeError("empty replay stream URL")

    start = max(float(start), 0.0)
    duration = max(float(end) - start, 0.1)
    fallback_headers = info.get("http_headers") or {}
    cmd = ["ffmpeg", "-y", "-hide_banner", "-loglevel", "warning", "-nostdin"]
    for fmt in formats:
        headers = fmt.get("http_headers") or fallback_headers
        if isinstance(headers, dict) and headers:
            header_text = "".join(
                f"{key}: {value}\r\n" for key, value in headers.items())
            cmd += ["-headers", header_text]
        cmd += ["-ss", f"{start:.3f}", "-t", f"{duration:.3f}",
                "-i", str(fmt["url"])]
    if len(formats) > 1:
        cmd += ["-map", "0:v:0", "-map", "1:a:0"]
    cmd += ["-c:v", "libx264", "-preset", "ultrafast", "-crf", "23",
            "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart",
            str(out)]
    try:
        res = runtime.run_media(cmd, timeout=600)
    except Exception as exc:
        raise RuntimeError(
            f"failed to download video section: {runtime.error_excerpt(str(exc), 800)}") from exc
    path = _section_path(out)
    if res.returncode != 0 or path is None:
        detail = runtime.error_excerpt(res.stderr or res.stdout or "", 800)
        raise RuntimeError(detail or "failed to download video section")
    return path


class Recorder:
    def __init__(self):
        self.outdir: Path | None = None
        self.proc = None
        self.started_wall: float = 0.0
        self.log = None

    def start(self, url: str, outdir: Path) -> None:
        self.outdir = outdir
        outdir.mkdir(parents=True, exist_ok=True)
        urls = _stream_urls(url)
        cmd = ["ffmpeg", "-hide_banner", "-loglevel", "warning", "-nostdin"]
        # -copyts: do not normalize the timestamps of each input separately.
        # Without it, audio/video from two HLS manifests can shift (audio delay).
        for u in urls:
            cmd += ["-copyts", "-i", u]
        if len(urls) > 1:
            cmd += ["-map", "0:v:0", "-map", "1:a:0"]
        cmd += ["-c", "copy", "-f", "segment", "-segment_time", "2",
                "-reset_timestamps", "1", "-segment_list", "list.csv",
                "-segment_list_type", "csv", "seg_%06d.ts"]
        self.log = open(outdir / "ffmpeg.log", "w", encoding="utf-8")
        self.started_wall = time.time()
        self.proc = runtime.start_media_process(
            cmd, cwd=outdir, log_path=outdir / "ffmpeg.log", log_file=self.log)

    def stop(self) -> None:
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()
            try:
                self.proc.wait(timeout=10)
            except Exception:
                self.proc.kill()
        if getattr(self, "log", None):
            try:
                self.log.close()
            except Exception:
                pass
            self.log = None

    def alive(self) -> bool:
        return self.proc is not None and self.proc.poll() is None

    def stream_time(self, now_wall: float) -> float:
        return now_wall - self.started_wall

    def segments(self) -> list[tuple[str, float, float]]:
        if not self.outdir:
            return []
        path = self.outdir / "list.csv"
        if not path.exists():
            return []
        segments = []
        for line in path.read_text(encoding="utf-8", errors="ignore").splitlines():
            fields = line.strip().split(",")
            if len(fields) != 3:
                continue
            try:
                segment_name = Path(fields[0]).name
                start_seconds = float(fields[1])
                end_seconds = float(fields[2])
            except ValueError:
                continue
            segments.append((segment_name, start_seconds, end_seconds))
        return segments

    def prune(self, keep_seconds: float) -> None:
        if not self.outdir or not self.outdir.exists():
            return
        cutoff = time.time() - keep_seconds
        for path in self.outdir.glob("seg_*.ts"):
            try:
                if path.stat().st_mtime < cutoff:
                    path.unlink(missing_ok=True)
            except OSError:
                pass

    def latest_segment(self) -> Path | None:
        if not self.outdir or not self.outdir.exists():
            return None
        files = list(self.outdir.glob("seg_*.ts"))
        return max(files, key=lambda p: p.stat().st_mtime) if files else None
