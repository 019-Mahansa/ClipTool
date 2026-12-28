import json
import subprocess
import sys
import threading
import types
from pathlib import Path

import pytest

import core.chat as chat
import core.clipper as clipper
import core.recorder as recorder
from core import runtime
from core.manager import Manager

ROOT = Path(__file__).resolve().parent.parent


def test_run_media_defaults_to_subprocess(monkeypatch):
    class Result:
        returncode = 0
        stdout = "ok"
        stderr = ""

    calls = []

    def fake_run(cmd, **kwargs):
        calls.append((cmd, kwargs))
        return Result()

    monkeypatch.setattr(runtime.subprocess, "run", fake_run)
    result = runtime.run_media(["ffprobe", "-v"], cwd="/tmp", timeout=5)
    assert result.returncode == 0
    assert result.stdout == "ok"
    assert calls[0][0] == ["ffprobe", "-v"]
    assert calls[0][1]["cwd"] == "/tmp"
    assert calls[0][1]["timeout"] == 5


def test_custom_media_runner_accepts_dict_and_json():
    seen = []

    def runner(args, cwd, timeout):
        seen.append((args, cwd, timeout))
        return {"returncode": 0, "stdout": "out", "stderr": "err"}

    runtime.set_media_runner(runner)
    try:
        result = runtime.run_media(["ffmpeg", "-i"], cwd="/work")
        assert result == runtime.MediaResult(0, "out", "err")
        runtime.set_media_runner(
            lambda *a: json.dumps({"returncode": 2, "stdout": "x"}))
        assert runtime.run_media(["f"]).returncode == 2
    finally:
        runtime.set_media_runner(None)
    assert seen == [(["ffmpeg", "-i"], "/work", None)]


def test_async_starter_is_used_by_recorder(tmp_path, monkeypatch):
    class FakeProc:
        def __init__(self):
            self.running = True

        def poll(self):
            return None if self.running else 0

        def terminate(self):
            self.running = False

        def kill(self):
            self.running = False

        def wait(self, timeout=None):
            self.running = False
            return 0

    proc = FakeProc()
    starts = []

    def starter(args, cwd, log_path):
        starts.append((args, cwd, log_path))
        return proc

    monkeypatch.setattr(recorder, "_stream_urls",
                        lambda url: ["video-url", "audio-url"])
    runtime.set_async_media_starter(starter)
    try:
        rec = recorder.Recorder()
        rec.start("https://example.com/live", tmp_path)
        assert rec.alive()
        rec.stop()
        assert not rec.alive()
    finally:
        runtime.set_async_media_starter(None)
    assert len(starts) == 1
    assert starts[0][0][0] == "ffmpeg"
    assert starts[0][1] == str(tmp_path)


def test_clipper_render_uses_custom_media_runner(tmp_path, monkeypatch):
    (tmp_path / "seg_000000.ts").write_bytes(b"")
    calls = []

    def runner(args, cwd, timeout):
        calls.append(list(args))
        if args[0] == "ffprobe":
            stream = args[args.index("-select_streams") + 1]
            return runtime.MediaResult(0, "" if stream == "a" else "1920,1080", "")
        return runtime.MediaResult(0, "", "")

    runtime.set_media_runner(runner)
    try:
        monkeypatch.setattr(clipper, "video_encoders",
                            lambda *a: [["-c:v", "libx264"]])
        clipper.render(["seg_000000.ts"], tmp_path / "out.mp4", {}, tmp_path,
                       log=lambda msg: None, subtitle_opts={"enabled": False})
    finally:
        runtime.set_media_runner(None)
    assert any(cmd[0] == "ffmpeg" for cmd in calls)
    assert all(cmd[0] in ("ffmpeg", "ffprobe") for cmd in calls)


def test_clipper_imports_without_numpy():
    code = """
import sys, importlib.abc
class Block(importlib.abc.MetaPathFinder):
    def find_spec(self, fullname, path=None, target=None):
        if fullname == 'numpy' or fullname.startswith('numpy.'):
            raise ModuleNotFoundError('blocked numpy')
sys.meta_path.insert(0, Block())
import core.clipper as c
assert 'numpy' not in sys.modules
assert 'pad=1080:1920:0:0:black' in c.build_filter(1920, 1080, {}, {})
assert c._encoder_candidates('veryfast')
"""
    result = subprocess.run([sys.executable, "-c", code], cwd=ROOT,
                            capture_output=True, text=True)
    assert result.returncode == 0, result.stderr


def test_resolve_inprocess_uses_ytdlp_api(monkeypatch):
    monkeypatch.setenv("CLIPTOOL_YTDLP_INPROCESS", "1")
    seen = {}

    class FakeYDL:
        def __init__(self, opts):
            seen["opts"] = opts

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def extract_info(self, url, download=False):
            assert download is False
            return {"id": "abc", "title": "Title", "channel": "Chan",
                    "live_status": "is_live"}

    monkeypatch.setitem(sys.modules, "yt_dlp",
                        types.SimpleNamespace(YoutubeDL=FakeYDL))
    info = recorder.resolve("https://example.com/v")
    assert info["is_live"] is True
    assert info["title"] == "Title"
    assert info["channel"] == "Chan"
    assert seen["opts"]["quiet"] is True


def test_stream_urls_inprocess_uses_requested_formats(monkeypatch):
    monkeypatch.setenv("CLIPTOOL_YTDLP_INPROCESS", "1")

    class FakeYDL:
        def __init__(self, opts):
            self.opts = opts

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def extract_info(self, url, download=False):
            return {"requested_formats": [{"url": "v-url"}, {"url": "a-url"}]}

    monkeypatch.setitem(sys.modules, "yt_dlp",
                        types.SimpleNamespace(YoutubeDL=FakeYDL))
    assert recorder._stream_urls("https://example.com/v") == ["v-url", "a-url"]


def test_bridge_process_wait_timeout_raises_timeout_expired():
    class Handle:
        def poll(self):
            return None

        def waitForExit(self, timeout_ms):
            assert timeout_ms == 1000
            return -1

    proc = runtime._BridgeProcess(Handle())
    with pytest.raises(subprocess.TimeoutExpired):
        proc.wait(timeout=1.0)


def test_bridge_process_wait_returns_exit_code():
    class Handle:
        def poll(self):
            return None

        def waitForExit(self, timeout_ms):
            return 0

    proc = runtime._BridgeProcess(Handle())
    assert proc.wait(timeout=1.0) == 0


def test_download_section_android_uses_ffmpegkit_runner(tmp_path, monkeypatch):
    monkeypatch.setenv("CLIPTOOL_PLATFORM", "android")

    class FakeYDL:
        def __init__(self, opts):
            self.opts = opts

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def extract_info(self, url, download=False):
            assert download is False
            assert "bv*[ext=mp4]" in self.opts["format"]
            return {
                "requested_formats": [
                    {"url": "https://cdn/video.mp4",
                     "http_headers": {"User-Agent": "UA", "Referer": "https://r"}},
                    {"url": "https://cdn/audio.m4a",
                     "http_headers": {"User-Agent": "UA"}},
                ],
                "http_headers": {"User-Agent": "fallback"},
            }

    monkeypatch.setitem(sys.modules, "yt_dlp",
                        types.SimpleNamespace(YoutubeDL=FakeYDL))
    calls = []

    def runner(args, cwd, timeout):
        calls.append((args, cwd, timeout))
        out = Path(args[-1])
        out.write_bytes(b"section")
        return runtime.MediaResult(0, "", "")

    out = tmp_path / "sec_12.mp4"
    runtime.set_media_runner(runner)
    try:
        path = recorder.download_section("https://example.com/v", 10, 60, out)
    finally:
        runtime.set_media_runner(None)
    assert path == out
    assert path.read_bytes() == b"section"
    args, cwd, timeout = calls[0]
    assert cwd is None
    assert timeout == 600
    assert args[0] == "ffmpeg"
    assert args[-1] == str(out)
    assert args.count("-i") == 2
    assert "https://cdn/video.mp4" in args
    assert "https://cdn/audio.m4a" in args
    assert args[args.index("-ss") + 1] == "10.000"
    assert args[args.index("-t") + 1] == "50.000"
    assert "-map" in args and "0:v:0" in args and "1:a:0" in args
    assert "-c:v" in args and "libx264" in args
    headers = args[args.index("-headers") + 1]
    assert "User-Agent: UA\r\n" in headers
    assert "Referer: https://r\r\n" in headers


def test_download_chat_inprocess(tmp_path, monkeypatch):
    monkeypatch.setenv("CLIPTOOL_YTDLP_INPROCESS", "1")
    line = b'{"videoOffsetTimeMsec":"12000","addChatItemAction":{}}\n'

    class FakeYDL:
        def __init__(self, opts):
            self.opts = opts

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def download(self, urls):
            workdir = Path(self.opts["outtmpl"]).parent
            (workdir / "chat.live_chat.json").write_bytes(line)

    monkeypatch.setitem(sys.modules, "yt_dlp",
                        types.SimpleNamespace(YoutubeDL=FakeYDL))
    path = chat.download_chat("https://example.com/v", tmp_path)
    assert path.exists()
    assert chat.read_offsets(path) == [12.0]
    assert not list(tmp_path.glob(".chat-vod-*"))


def test_download_chat_inprocess_cancel_cleans_workdir(tmp_path, monkeypatch):
    monkeypatch.setenv("CLIPTOOL_YTDLP_INPROCESS", "1")
    stop = threading.Event()

    class FakeYDL:
        def __init__(self, opts):
            self.opts = opts

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def download(self, urls):
            workdir = Path(self.opts["outtmpl"]).parent
            (workdir / "chat.live_chat.json.part").write_bytes(b"partial")
            self.opts["progress_hooks"][0]({"status": "downloading"})
            stop.set()
            try:
                self.opts["progress_hooks"][0]({"status": "downloading"})
            except chat._YtDlpCancelled:
                pass

    monkeypatch.setitem(sys.modules, "yt_dlp",
                        types.SimpleNamespace(YoutubeDL=FakeYDL))
    with pytest.raises(RuntimeError, match="cancelled"):
        chat.download_chat("https://example.com/v", tmp_path, stop_event=stop)
    assert not (tmp_path / "chat.live_chat.json").exists()
    assert not list(tmp_path.glob(".chat-vod-*"))
