"""Runtime abstraction shared by the desktop app and the Android APK.

On desktop, media commands run through ``subprocess``.  Inside the Android
APK (Chaquopy) the Kotlin layer registers a bridge that forwards commands to
FFmpegKit/FFprobeKit and exposes async process handles for the live recorder.
"""
from __future__ import annotations

import json
import os
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Callable


@dataclass
class MediaResult:
    """Small subset of :class:`subprocess.CompletedProcess` used by core."""

    returncode: int = 1
    stdout: str = ""
    stderr: str = ""


def error_excerpt(text: str, limit: int = 800) -> str:
    """Keep both ends of a long error message.

    Stack traces start with the exception and cause chain and end with the
    native load failure.  Keeping only the tail hides the root cause, while
    keeping only the head hides where loading failed.
    """
    text = text.strip()
    if len(text) <= limit:
        return text
    marker = "\n...\n"
    keep = max(limit - len(marker), 2)
    head = keep // 2
    tail = keep - head
    return text[:head].rstrip() + marker + text[-tail:].lstrip()


_media_runner: Callable[[list[str], str | None, float | None], Any] | None = None
_async_media_starter: Callable[[list[str], str | None, str | None], Any] | None = None
_media_callback: Callable[[dict, Path], Any] | None = None
_bridge: Any | None = None


def is_android() -> bool:
    """True when running inside the ClipTool Android app (Chaquopy)."""
    if os.environ.get("CLIPTOOL_PLATFORM", "").strip().lower() == "android":
        return True
    if "android" in sys.platform.lower():
        return True
    return bool(os.environ.get("ANDROID_ROOT") or os.environ.get("ANDROID_DATA"))


def use_inprocess_ytdlp() -> bool:
    """Use the yt-dlp Python API instead of spawning ``python -m yt_dlp``.

    Always enabled on Android (there is no separate Python executable inside
    the APK); can be forced on desktop for testing with
    ``CLIPTOOL_YTDLP_INPROCESS=1``.
    """
    flag = os.environ.get("CLIPTOOL_YTDLP_INPROCESS")
    if flag is not None:
        return flag.strip().lower() in ("1", "true", "yes", "on")
    return is_android()


def configure_android(bridge: Any | None) -> None:
    """Register the Kotlin NativeBridge object (only used by the APK)."""
    global _bridge
    _bridge = bridge


def get_android_bridge() -> Any | None:
    return _bridge


def set_media_runner(runner: Callable[..., Any] | None) -> None:
    """Register a custom synchronous runner used by :func:`run_media`.

    ``runner(args, cwd, timeout)`` may return a :class:`MediaResult`, a
    ``CompletedProcess``-like object, a dict or a JSON string with the keys
    ``returncode``, ``stdout`` and ``stderr``.  Pass ``None`` to restore the
    default subprocess implementation.
    """
    global _media_runner
    _media_runner = runner


def get_media_runner() -> Callable[..., Any] | None:
    return _media_runner


def set_async_media_starter(starter: Callable[..., Any] | None) -> None:
    """Register a custom starter used by :func:`start_media_process`.

    ``starter(args, cwd, log_path)`` must return an object implementing
    ``poll()`` (``None`` while running, exit code afterwards), ``terminate()``,
    ``kill()`` and ``wait(timeout=None)``.
    """
    global _async_media_starter
    _async_media_starter = starter


def get_async_media_starter() -> Callable[..., Any] | None:
    return _async_media_starter


def set_media_callback(callback: Callable[[dict, Path], Any] | None) -> None:
    """Register a callback invoked when a clip has finished rendering."""
    global _media_callback
    _media_callback = callback


def get_media_callback() -> Callable[[dict, Path], Any] | None:
    return _media_callback


def notify_clip_saved(meta: dict, path: Path | str) -> Any:
    callback = _media_callback
    if callback is None:
        return None
    return callback(meta, Path(path))


def _coerce_result(result: Any) -> MediaResult:
    if isinstance(result, MediaResult):
        return result
    if isinstance(result, (bytes, bytearray)):
        result = result.decode("utf-8", "replace")
    if isinstance(result, str):
        text = result.strip()
        if not text:
            return MediaResult()
        try:
            result = json.loads(text)
        except ValueError:
            return MediaResult(0, result, "")
    if isinstance(result, dict):
        return MediaResult(
            int(result.get("returncode", 1)),
            str(result.get("stdout") or ""),
            str(result.get("stderr") or ""),
        )
    return MediaResult(
        int(getattr(result, "returncode", 1)),
        str(getattr(result, "stdout", "") or ""),
        str(getattr(result, "stderr", "") or ""),
    )


def run_media(args: list[str] | tuple[str, ...], cwd: Path | str | None = None,
              timeout: float | None = None) -> MediaResult:
    """Run ffmpeg/ffprobe synchronously and return its captured output."""
    command = [str(arg) for arg in args]
    cwd_text = str(cwd) if cwd is not None else None
    runner = _media_runner
    if runner is not None:
        return _coerce_result(runner(command, cwd_text, timeout))
    if _bridge is not None:
        timeout_ms = int(timeout * 1000) if timeout else -1
        return _coerce_result(_bridge.runMedia(command, cwd_text, timeout_ms))
    return _coerce_result(subprocess.run(
        command, cwd=cwd_text, capture_output=True, text=True, timeout=timeout))


class _BridgeProcess:
    """Adapt the Kotlin MediaProcessHandle to the Popen-like interface."""

    def __init__(self, handle: Any):
        self._handle = handle

    def poll(self):
        try:
            return self._handle.poll()
        except Exception:
            return -1

    def terminate(self) -> None:
        try:
            self._handle.terminate()
        except Exception:
            pass

    def kill(self) -> None:
        try:
            self._handle.kill()
        except Exception:
            pass

    def wait(self, timeout: float | None = None) -> int:
        timeout_ms = -1 if timeout is None else int(float(timeout) * 1000)
        try:
            code = int(self._handle.waitForExit(timeout_ms))
        except Exception:
            return -1
        if timeout is not None and code == -1 and self.poll() is None:
            raise subprocess.TimeoutExpired(["ffmpeg"], timeout)
        return code


def start_media_process(args: list[str] | tuple[str, ...],
                        cwd: Path | str | None = None,
                        log_path: Path | str | None = None,
                        log_file: Any | None = None) -> Any:
    """Start ffmpeg asynchronously and return a Popen-like process object."""
    command = [str(arg) for arg in args]
    cwd_text = str(cwd) if cwd is not None else None
    log_text = str(log_path) if log_path is not None else None
    starter = _async_media_starter
    if starter is not None:
        return starter(command, cwd_text, log_text)
    if _bridge is not None:
        return _BridgeProcess(_bridge.startProcess(command, cwd_text, log_text))
    if log_file is None and log_path is not None:
        log_file = open(log_path, "w", encoding="utf-8")
    kwargs: dict[str, Any] = {"cwd": cwd_text}
    if log_file is not None:
        kwargs["stdout"] = log_file
        kwargs["stderr"] = log_file
    proc = subprocess.Popen(command, **kwargs)
    if log_file is not None:
        try:
            proc.log_file = log_file
        except Exception:
            pass
    return proc
