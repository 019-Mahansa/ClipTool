"""Watch live chat through yt-dlp's live_chat subtitle feature."""
from __future__ import annotations

import json
import subprocess
import sys
import threading
import time
from pathlib import Path


def _offset_seconds(message: dict) -> float | None:
    """Read the message's video offset from either live or replay chat data."""
    offset_milliseconds = message.get("videoOffsetTimeMsec")
    if offset_milliseconds is None:
        replay_action = message.get("replayChatItemAction")
        if isinstance(replay_action, dict):
            offset_milliseconds = replay_action.get("videoOffsetTimeMsec")
    try:
        return int(offset_milliseconds) / 1000
    except (TypeError, ValueError):
        return None


def parse_messages(lines: list[bytes]) -> list[float]:
    """Video offset (seconds) for each chat message. Ignore tickers and broken lines."""
    message_offsets = []
    for line in lines:
        if b'"addChatItemAction"' not in line:
            continue
        try:
            offset_seconds = _offset_seconds(json.loads(line))
        except (ValueError, AttributeError):
            continue
        if offset_seconds is not None:
            message_offsets.append(offset_seconds)
    return message_offsets


def _feed(buf: bytes, chunk: bytes) -> tuple[list[float], bytes]:
    """Split new bytes into complete lines and keep the partial tail."""
    buf += chunk
    *lines, buf = buf.split(b"\n")
    return parse_messages(lines), buf


def download_chat(url: str, outdir: Path, on_progress=None,
                  stop_event: threading.Event | None = None) -> Path:
    """Download the whole chat replay, reporting offsets as they arrive."""
    outdir.mkdir(parents=True, exist_ok=True)
    path = outdir / "chat.live_chat.json"
    part = outdir / "chat.live_chat.json.part"
    log_path = outdir / "chat.download.log"
    log = open(log_path, "w", encoding="utf-8")
    try:
        proc = subprocess.Popen(
            [sys.executable, "-m", "yt_dlp", "--skip-download", "--write-subs",
             "--sub-langs", "live_chat", "--no-warnings", "--no-playlist",
             "-o", str(outdir / "chat.%(ext)s"), url],
            stdout=log, stderr=log)
    except Exception:
        log.close()
        raise
    offsets: list[float] = []
    offset, buf = 0, b""

    def drain() -> None:
        nonlocal offset, buf
        current = next((p for p in (part, path) if p.exists()), None)
        if not current:
            return
        chunk, offset = _read_from(current, offset)
        new, buf = _feed(buf, chunk)
        if new:
            offsets.extend(new)
            if on_progress:
                on_progress(offsets)

    try:
        while proc.poll() is None:
            if stop_event is not None and stop_event.is_set():
                proc.terminate()
                break
            drain()
            time.sleep(0.5)
        drain()
        try:
            proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()
    finally:
        if proc.poll() is None:
            proc.terminate()
            try:
                proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait()
        log.close()
    if stop_event is not None and stop_event.is_set():
        raise RuntimeError("cancelled")
    if proc.returncode != 0 or not path.exists():
        err = log_path.read_text(encoding="utf-8", errors="ignore").strip()[-500:]
        raise RuntimeError(err or "chat replay not available")
    return path


def read_offsets(path: Path) -> list[float]:
    offsets = []
    with path.open("rb") as fh:
        for line in fh:
            offsets.extend(parse_messages([line]))
    return offsets


def _read_from(path: Path, offset: int) -> tuple[bytes, int]:
    """Read new bytes from path. Reset to the start if the file shrinks (truncate/rotate)."""
    try:
        size = path.stat().st_size
    except OSError:
        return b"", offset
    if size < offset:
        offset = 0
    with path.open("rb") as fh:
        fh.seek(offset)
        return fh.read(), fh.tell()


class ChatWatcher(threading.Thread):
    def __init__(self, url: str, outdir: Path, on_message, stop_event: threading.Event):
        super().__init__(daemon=True)
        self.url = url
        self.outdir = outdir
        self.on_message = on_message
        self.stop_event = stop_event
        self.messages_seen = 0
        self.last_message_at: float | None = None
        self.proc: subprocess.Popen | None = None
        self.started = False

    def alive(self) -> bool:
        return self.is_alive() and self.proc is not None and self.proc.poll() is None

    def stop(self) -> None:
        """Terminate this watcher's yt-dlp process without stopping the whole stream."""
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()

    def _consume(self, chunk: bytes, buf: bytes, primed: bool) -> tuple[bool, bytes]:
        if not chunk:
            return primed, buf
        buf += chunk
        *lines, buf = buf.split(b"\n")
        # first fragment = chat backlog before we started; not live rate
        if not primed and lines:
            primed, lines = True, []
        self._emit(parse_messages(lines))
        return primed, buf

    def run(self) -> None:
        self.outdir.mkdir(parents=True, exist_ok=True)
        cmd = [sys.executable, "-m", "yt_dlp", "--skip-download", "--write-subs",
               "--sub-langs", "live_chat", "--no-warnings", "--no-playlist",
               "-o", str(self.outdir / "chat.%(ext)s"), self.url]
        log = open(self.outdir / "chat.log", "w", encoding="utf-8")
        try:
            self.proc = subprocess.Popen(cmd, stdout=log, stderr=log)
            offset, buf, current = 0, b"", None
            primed = False
            while not self.stop_event.is_set() and self.proc.poll() is None:
                path = next((p for p in (self.outdir / "chat.live_chat.json.part",
                                         self.outdir / "chat.live_chat.json")
                             if p.exists()), None)
                if path:
                    self.started = True
                    current = path
                    chunk, offset = _read_from(path, offset)
                    primed, buf = self._consume(chunk, buf, primed)
                self.stop_event.wait(0.5)
            if not self.stop_event.is_set():
                path = next((p for p in (self.outdir / "chat.live_chat.json.part",
                                         self.outdir / "chat.live_chat.json")
                             if p.exists()), current)
                if path:
                    chunk, offset = _read_from(path, offset)
                    self._consume(chunk, buf, primed)
        finally:
            if self.proc and self.proc.poll() is None:
                self.proc.terminate()
                try:
                    self.proc.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    self.proc.kill()
                    self.proc.wait()
            log.close()

    def _emit(self, offsets: list[float]) -> None:
        """Map video offset to wall clock: the newest message = batch receive time.

        Batches arrive every ~10 seconds, so receive time is not message time.
        The message offset gives the correct order and spacing.
        """
        if not offsets:
            return
        now = time.time()
        newest_offset = max(offsets)
        for offset in offsets:
            self.messages_seen += 1
            message_time = now - (newest_offset - offset)
            self.on_message(message_time)
        self.last_message_at = now
