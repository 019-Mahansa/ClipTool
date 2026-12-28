"""Watch live chat through yt-dlp's live_chat subtitle feature."""
from __future__ import annotations

import json
import shutil
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

from . import runtime


class _YtDlpCancelled(Exception):
    """Raised from a yt-dlp hook to stop an in-process download."""


class _FileLogger:
    """Minimal yt-dlp logger that mirrors messages into the chat log file.

    ``should_cancel`` is checked before every write so a stopped download
    aborts promptly even when yt-dlp is only emitting log messages (for
    example during extraction or retries) rather than download progress.
    """

    def __init__(self, handle, should_cancel=None):
        self._handle = handle
        self._should_cancel = should_cancel

    def _write(self, message) -> None:
        if self._should_cancel is not None and self._should_cancel():
            raise _YtDlpCancelled("cancelled")
        try:
            self._handle.write(str(message) + "\n")
            self._handle.flush()
        except Exception:
            pass

    def debug(self, message):
        self._write(message)

    def info(self, message):
        self._write(message)

    def warning(self, message):
        self._write(message)

    def error(self, message):
        self._write(message)


def _inprocess_opts(outdir: Path, log_handle, on_progress=None,
                    should_cancel=None) -> dict:
    opts = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "skip_download": True,
        "writesubtitles": True,
        "subtitleslangs": ["live_chat"],
        "outtmpl": str(outdir / "chat.%(ext)s"),
        "logger": _FileLogger(log_handle, should_cancel),
    }
    if on_progress is not None:
        opts["progress_hooks"] = [on_progress]
    return opts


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


def _download_chat_inprocess(url: str, outdir: Path, log_path: Path,
                             on_progress=None,
                             stop_event: threading.Event | None = None) -> Path:
    # Keep each in-process download in a private working directory: a daemon
    # worker that is still finishing a blocked request after cancellation must
    # never touch files belonging to a newer job in ``outdir``.
    workdir = Path(tempfile.mkdtemp(prefix=".chat-vod-", dir=outdir))
    path = workdir / "chat.live_chat.json"
    part = workdir / "chat.live_chat.json.part"
    final_path = outdir / "chat.live_chat.json"
    log = open(log_path, "w", encoding="utf-8")
    state: dict = {"error": None}
    done = threading.Event()

    def cancelled() -> bool:
        return stop_event is not None and stop_event.is_set()

    def progress_hook(_data):
        if cancelled():
            raise _YtDlpCancelled("cancelled")

    def worker():
        try:
            import yt_dlp
            opts = _inprocess_opts(workdir, log, progress_hook, cancelled)
            with yt_dlp.YoutubeDL(opts) as ydl:
                ydl.download([url])
        except _YtDlpCancelled:
            pass
        except Exception as exc:
            state["error"] = str(exc)
            try:
                log.write(f"yt-dlp error: {exc}\n")
                log.flush()
            except Exception:
                pass
        finally:
            done.set()

    worker_thread = threading.Thread(target=worker, daemon=True)
    worker_thread.start()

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

    was_cancelled = False
    try:
        try:
            while not done.is_set():
                if cancelled():
                    was_cancelled = True
                    break
                drain()
                time.sleep(0.25)
            drain()
            worker_thread.join(timeout=3)
        finally:
            try:
                log.close()
            except Exception:
                pass
        if was_cancelled or cancelled():
            raise RuntimeError("cancelled")
        if state["error"] or not path.exists():
            err = state["error"] or log_path.read_text(
                encoding="utf-8", errors="ignore").strip()[-500:] or "chat replay not available"
            raise RuntimeError(err)
        path.replace(final_path)
        return final_path
    finally:
        shutil.rmtree(workdir, ignore_errors=True)


def download_chat(url: str, outdir: Path, on_progress=None,
                  stop_event: threading.Event | None = None) -> Path:
    """Download the whole chat replay, reporting offsets as they arrive."""
    outdir.mkdir(parents=True, exist_ok=True)
    path = outdir / "chat.live_chat.json"
    part = outdir / "chat.live_chat.json.part"
    log_path = outdir / "chat.download.log"
    if runtime.use_inprocess_ytdlp():
        return _download_chat_inprocess(url, outdir, log_path,
                                        on_progress, stop_event)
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
        self._thread: threading.Thread | None = None
        self._cancel = threading.Event()
        self._producer_done = threading.Event()
        self._producer_error: str | None = None
        self._log = None

    def _should_stop(self) -> bool:
        return self.stop_event.is_set() or self._cancel.is_set()

    def _producer_alive(self) -> bool:
        if self._thread is not None:
            return self._thread.is_alive() and not self._producer_done.is_set()
        return self.proc is not None and self.proc.poll() is None

    def alive(self) -> bool:
        if not self.is_alive():
            return False
        return self._producer_alive()

    def stop(self) -> None:
        """Terminate this watcher's yt-dlp process without stopping the whole stream."""
        self._cancel.set()
        if self.proc and self.proc.poll() is None:
            self.proc.terminate()

    def _consume(self, chunk: bytes, buf: bytes, primed: bool) -> tuple[bool, bytes]:
        if not chunk or self._should_stop():
            return primed, buf
        buf += chunk
        *lines, buf = buf.split(b"\n")
        # first fragment = chat backlog before we started; not live rate
        if not primed and lines:
            primed, lines = True, []
        self._emit(parse_messages(lines))
        return primed, buf

    def _start_inprocess(self, log, workdir: Path) -> None:
        def progress_hook(_data):
            if self._should_stop():
                raise _YtDlpCancelled("cancelled")

        def worker():
            try:
                import yt_dlp
                opts = _inprocess_opts(
                    workdir, log, progress_hook, self._should_stop)
                with yt_dlp.YoutubeDL(opts) as ydl:
                    ydl.download([self.url])
            except _YtDlpCancelled:
                pass
            except Exception as exc:
                self._producer_error = str(exc)
                try:
                    log.write(f"yt-dlp error: {exc}\n")
                    log.flush()
                except Exception:
                    pass
            finally:
                self._producer_done.set()

        self._thread = threading.Thread(target=worker, daemon=True)
        self._thread.start()

    def run(self) -> None:
        self.outdir.mkdir(parents=True, exist_ok=True)
        inprocess = runtime.use_inprocess_ytdlp()
        workdir: Path | None = None
        if inprocess:
            # Private working directory per watcher so a cancelled daemon
            # worker cannot write into the next watcher's chat files.
            workdir = Path(tempfile.mkdtemp(prefix=".chat-watch-", dir=self.outdir))
            watch_dir = workdir
            log_path = workdir / "chat.log"
        else:
            watch_dir = self.outdir
            log_path = self.outdir / "chat.log"
        cmd = [sys.executable, "-m", "yt_dlp", "--skip-download", "--write-subs",
               "--sub-langs", "live_chat", "--no-warnings", "--no-playlist",
               "-o", str(watch_dir / "chat.%(ext)s"), self.url]
        log = open(log_path, "w", encoding="utf-8")
        self._log = log
        part_path = watch_dir / "chat.live_chat.json.part"
        final_path = watch_dir / "chat.live_chat.json"
        try:
            if inprocess:
                self._start_inprocess(log, workdir)
            else:
                self.proc = subprocess.Popen(cmd, stdout=log, stderr=log)
            offset, buf, current = 0, b"", None
            primed = False
            while not self._should_stop() and self._producer_alive():
                path = next((p for p in (part_path, final_path) if p.exists()), None)
                if path:
                    self.started = True
                    current = path
                    chunk, offset = _read_from(path, offset)
                    primed, buf = self._consume(chunk, buf, primed)
                self.stop_event.wait(0.5)
            if not self._should_stop():
                path = next((p for p in (part_path, final_path) if p.exists()), current)
                if path:
                    self.started = True
                    chunk, offset = _read_from(path, offset)
                    self._consume(chunk, buf, primed)
        finally:
            if inprocess:
                self._cancel.set()
                if self._thread is not None:
                    self._thread.join(timeout=2)
            elif self.proc and self.proc.poll() is None:
                self.proc.terminate()
                try:
                    self.proc.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    self.proc.kill()
                    self.proc.wait()
            try:
                log.close()
            except Exception:
                pass
            self._log = None
            if workdir is not None:
                shutil.rmtree(workdir, ignore_errors=True)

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
