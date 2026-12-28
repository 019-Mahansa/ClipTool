"""Python API consumed by the Android Kotlin layer through Chaquopy.

The Kotlin side only parses/produces small JSON documents; all clipping logic
stays in the shared ``core`` package so desktop and Android always behave the
same way.
"""
from __future__ import annotations

import base64
import importlib
import json
import os
import sys
import urllib.request
from pathlib import Path
from typing import Any

from . import runtime
from .manager import Manager

DEFAULT_FOLDER = "Movies/ClipTool"


class AndroidApi:
    def __init__(self, data_dir: Path, buffer_dir: Path, clips_dir: Path,
                 bridge: Any | None = None):
        os.environ["CLIPTOOL_PLATFORM"] = "android"
        os.environ["CLIPTOOL_DATA_DIR"] = str(data_dir)
        os.environ["CLIPTOOL_BUFFER_DIR"] = str(buffer_dir)
        os.environ["CLIPTOOL_CLIPS_DIR"] = str(clips_dir)
        runtime.configure_android(bridge)
        self.bridge = bridge
        self.data_dir = Path(data_dir)
        self.buffer_dir = Path(buffer_dir)
        self.clips_dir = Path(clips_dir)
        for directory in (self.data_dir, self.buffer_dir, self.clips_dir):
            directory.mkdir(parents=True, exist_ok=True)
        self.manager = Manager(self.data_dir)
        self.manager.on_clip_saved = self._on_clip_saved
        self._preview_path = self.buffer_dir / "preview_frame.jpg"

    # ---- helpers ----

    @staticmethod
    def _dumps(payload: Any) -> str:
        return json.dumps(payload, ensure_ascii=False)

    def _on_clip_saved(self, meta: dict, path: Path) -> None:
        if self.bridge is None:
            return
        raw = self.bridge.publishClip(
            self._dumps(meta), str(path))
        if raw is None:
            return
        if isinstance(raw, (bytes, bytearray)):
            raw = raw.decode("utf-8", "replace")
        if isinstance(raw, str):
            text = raw.strip()
            if not text:
                return
            try:
                extra = json.loads(text)
            except ValueError:
                return
        elif isinstance(raw, dict):
            extra = raw
        else:
            try:
                extra = json.loads(str(raw))
            except Exception:
                return
        if isinstance(extra, dict):
            if extra.get("ok") is False:
                self.manager.log(
                    f"clip publish failed: {extra.get('error', 'unknown error')}")
                return
            extra.pop("ok", None)
            meta.update(extra)

    # ---- state / controls (JSON strings for Chaquopy) ----

    def state(self) -> str:
        return self._dumps(self.manager.state())

    def start(self, url: str) -> str:
        try:
            return self._dumps(self.manager.start(str(url or "")))
        except Exception as exc:
            return self._dumps({"ok": False, "error": str(exc)})

    def stop(self) -> str:
        try:
            return self._dumps(self.manager.stop())
        except Exception as exc:
            return self._dumps({"ok": False, "error": str(exc)})

    def save_rect(self, body_json: str) -> str:
        try:
            body = json.loads(body_json or "{}")
            self.manager.save_rects(str(body.get("channel", "")),
                                    body.get("webcam", {}),
                                    body.get("gameplay", {}))
            return self._dumps({"ok": True})
        except (TypeError, ValueError, json.JSONDecodeError) as exc:
            return self._dumps({"ok": False, "error": f"invalid crop: {exc}"})
        except Exception as exc:
            return self._dumps({"ok": False, "error": str(exc)})

    def save_config(self, body_json: str) -> str:
        try:
            body = json.loads(body_json or "{}")
            if not isinstance(body, dict):
                raise ValueError("config must be an object")
            self.manager.save_config(body)
            return self._dumps({"ok": True})
        except (TypeError, ValueError, json.JSONDecodeError) as exc:
            return self._dumps({"ok": False, "error": f"invalid config: {exc}"})
        except Exception as exc:
            return self._dumps({"ok": False, "error": str(exc)})

    # ---- preview ----

    def _grab_frame_bytes(self) -> bytes | None:
        segment = self.manager.recorder.latest_segment()
        if segment is None:
            return None
        try:
            self._preview_path.parent.mkdir(parents=True, exist_ok=True)
            self._preview_path.unlink(missing_ok=True)
            res = runtime.run_media(
                ["ffmpeg", "-y", "-hide_banner", "-loglevel", "error",
                 "-i", str(segment), "-frames:v", "1", "-vf", "scale=640:-2",
                 "-q:v", "4", str(self._preview_path)],
                timeout=30)
            if res.returncode == 0 and self._preview_path.exists():
                data = self._preview_path.read_bytes()
                if data:
                    return data
        except Exception:
            pass
        return None

    def _thumbnail_bytes(self) -> bytes | None:
        url = self.manager.thumbnail
        if not url:
            return None
        try:
            with urllib.request.urlopen(url, timeout=15) as response:
                return response.read()
        except Exception:
            return None

    def preview(self) -> str:
        data = self._grab_frame_bytes()
        if data:
            return self._dumps({"mime": "image/jpeg",
                                "data": base64.b64encode(data).decode("ascii")})
        data = self._thumbnail_bytes()
        if data:
            return self._dumps({"mime": "image/jpeg",
                                "data": base64.b64encode(data).decode("ascii")})
        return "{}"

    # ---- native UI actions ----

    def _clip_meta(self, body: dict) -> dict | None:
        name = str(body.get("file") or "")
        uri = str(body.get("content_uri") or body.get("uri") or "")
        for clip in reversed(self.manager.clips):
            if name and clip.get("file") == name:
                return clip
            if uri and clip.get("content_uri") == uri:
                return clip
        return None

    def open_clip(self, body_json: str) -> str:
        if self.bridge is None:
            return self._dumps({"ok": False, "error": "not running on Android"})
        try:
            body = json.loads(body_json or "{}")
            if not isinstance(body, dict):
                body = {}
            clip = self._clip_meta(body) or {}
            uri = str(body.get("content_uri") or body.get("uri")
                      or clip.get("content_uri") or "")
            display_path = str(body.get("display_path")
                               or clip.get("display_path")
                               or body.get("file") or clip.get("file") or "")
            raw = self.bridge.openClip(uri, display_path)
            return self._bridge_result(raw)
        except Exception as exc:
            return self._dumps({"ok": False, "error": str(exc)})

    def open_folder(self, body_json: str) -> str:
        if self.bridge is None:
            return self._dumps({"ok": False, "error": "not running on Android"})
        try:
            body = json.loads(body_json or "{}")
            if not isinstance(body, dict):
                body = {}
            display_path = str(body.get("display_path")
                               or body.get("path") or DEFAULT_FOLDER)
            raw = self.bridge.openClipsFolder(display_path)
            return self._bridge_result(raw)
        except Exception as exc:
            return self._dumps({"ok": False, "error": str(exc)})

    @staticmethod
    def _bridge_result(raw: Any) -> str:
        if raw is None:
            return json.dumps({"ok": True})
        if isinstance(raw, (bytes, bytearray)):
            raw = raw.decode("utf-8", "replace")
        if isinstance(raw, str):
            text = raw.strip()
            if not text:
                return json.dumps({"ok": True})
            try:
                json.loads(text)
                return text
            except ValueError:
                return json.dumps({"ok": True})
        return json.dumps({"ok": bool(raw)})

    # ---- yt-dlp override ----

    @staticmethod
    def _purge_ytdlp_modules() -> None:
        for name in list(sys.modules):
            if name == "yt_dlp" or name.startswith("yt_dlp."):
                sys.modules.pop(name, None)

    def activate_ytdlp_override(self, override_dir: str) -> str:
        path = str(Path(override_dir))
        target = Path(path)
        # remove any earlier occurrence so the override always wins
        sys.path[:] = [entry for entry in sys.path if entry != path]
        if (target / "yt_dlp").is_dir():
            sys.path.insert(0, path)
        self._purge_ytdlp_modules()
        try:
            importlib.invalidate_caches()
        except Exception:
            pass
        sys.path_importer_cache.pop(path, None)
        return self._dumps({"ok": True, "version": self.ytdlp_version()})

    def ytdlp_version(self) -> str:
        try:
            importlib.invalidate_caches()
        except Exception:
            pass
        try:
            module = importlib.import_module("yt_dlp.version")
            return str(getattr(module, "__version__", "unknown"))
        except Exception:
            pass
        try:
            import importlib.metadata as metadata
            return metadata.version("yt-dlp")
        except Exception:
            return "unknown"


def create(data_dir: str, buffer_dir: str, clips_dir: str,
           bridge: Any | None = None) -> AndroidApi:
    """Called once by PythonBridge.kt during app startup."""
    return AndroidApi(Path(data_dir), Path(buffer_dir), Path(clips_dir), bridge)
