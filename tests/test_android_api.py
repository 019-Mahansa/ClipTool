import json
from pathlib import Path

from core import runtime
from core.android_api import AndroidApi


class FakeBridge:
    def __init__(self):
        self.calls = []
        self.fail_publish = False
        self.published = []

    def runMedia(self, args, cwd, timeout_ms):
        return json.dumps({"returncode": 0, "stdout": "", "stderr": ""})

    def startProcess(self, args, cwd, log_path):
        raise AssertionError("startProcess should not be used in this test")

    def publishClip(self, meta_json, path):
        meta = json.loads(meta_json)
        self.calls.append(("publish", meta.get("file"), path))
        if self.fail_publish:
            return json.dumps({"ok": False, "error": "disk full"})
        self.published.append(meta.get("file"))
        return json.dumps({
            "content_uri": f"content://media/{meta.get('file')}",
            "display_path": f"Movies/ClipTool/{meta.get('file')}",
        })

    def openClip(self, uri, display_path):
        self.calls.append(("open_clip", uri, display_path))
        return json.dumps({"ok": True})

    def openClipsFolder(self, display_path):
        self.calls.append(("open_folder", display_path))
        return json.dumps({"ok": True})


def test_android_api_bridge_flow(tmp_path, monkeypatch):
    for key in ("CLIPTOOL_PLATFORM", "CLIPTOOL_DATA_DIR",
                "CLIPTOOL_BUFFER_DIR", "CLIPTOOL_CLIPS_DIR"):
        monkeypatch.setenv(key, "")
    bridge = FakeBridge()
    try:
        api = AndroidApi(
            tmp_path / "data", tmp_path / "buffer", tmp_path / "clips", bridge)
        assert str(api.manager.root) == str(tmp_path / "data")
        assert str(api.manager.clips_dir) == str(tmp_path / "clips")
        assert str(api.manager.buffer_dir) == str(tmp_path / "buffer")

        state = json.loads(api.state())
        assert state["android"] is True
        assert state["subtitle"]["enabled"] is False
        assert state["video_resolution"] == "720x1280"
        assert state["video_preset"] == "auto_mediacodec"
        assert "video_profiles" in state and "encoder_presets" in state

        assert json.loads(api.start(""))["ok"] is False
        assert json.loads(api.save_rect("not json"))["ok"] is False
        assert json.loads(api.save_config(
            json.dumps({"video_resolution": "4k"})))["ok"] is False
        saved = json.loads(api.save_config(json.dumps({
            "subtitles": True,
            "video_resolution": "540x960",
            "video_preset": "ultrafast",
        })))
        assert saved["ok"] is True
        assert api.manager.config["subtitles"] is False
        state = json.loads(api.state())
        assert state["video_resolution"] == "540x960"
        assert state["video_preset"] == "ultrafast"
        assert state["spike_sensitivity"] == 5.0
        assert json.loads(api.save_config(json.dumps({
            "spike_sensitivity": 7.5,
        })))["ok"] is True
        assert json.loads(api.state())["spike_sensitivity"] == 7.5
        assert json.loads(api.save_config(json.dumps({
            "spike_sensitivity": "bad",
        })))["ok"] is False

        clip_meta = {"file": "ch_3.mp4", "score": 2.0}
        api.manager._record_clip(clip_meta, tmp_path / "clips" / "ch_3.mp4")
        assert clip_meta["content_uri"] == "content://media/ch_3.mp4"
        assert clip_meta["display_path"] == "Movies/ClipTool/ch_3.mp4"
        assert "ok" not in clip_meta
        assert "ok" not in (api.manager.clips[-1])
        assert (api.manager.root / "clips_index.json").exists()

        opened = json.loads(api.open_clip(json.dumps({"file": "ch_3.mp4"})))
        assert opened["ok"] is True
        assert bridge.calls[-1] == (
            "open_clip",
            "content://media/ch_3.mp4",
            "Movies/ClipTool/ch_3.mp4",
        )

        folder = json.loads(api.open_folder(json.dumps({})))
        assert folder["ok"] is True
        assert bridge.calls[-1] == ("open_folder", "Movies/ClipTool")

        bridge.fail_publish = True
        failed_meta = {"file": "ch_4.mp4"}
        api._on_clip_saved(failed_meta, tmp_path / "clips" / "ch_4.mp4")
        assert "content_uri" not in failed_meta
        assert any("disk full" in line for line in api.manager.logs)
    finally:
        runtime.configure_android(None)


def test_android_api_state_survives_restart(tmp_path, monkeypatch):
    for key in ("CLIPTOOL_PLATFORM", "CLIPTOOL_DATA_DIR",
                "CLIPTOOL_BUFFER_DIR", "CLIPTOOL_CLIPS_DIR"):
        monkeypatch.setenv(key, "")
    bridge = FakeBridge()
    try:
        api = AndroidApi(
            tmp_path / "data", tmp_path / "buffer", tmp_path / "clips", bridge)
        metadata = {"file": "ch_5.mp4", "score": 1.5}
        api.manager._record_clip(metadata, tmp_path / "clips" / "ch_5.mp4")

        restarted = AndroidApi(
            tmp_path / "data", tmp_path / "buffer", tmp_path / "clips", bridge)
        clips = json.loads(restarted.state())["clips"]
        assert len(clips) == 1
        assert clips[0]["file"] == "ch_5.mp4"
        assert clips[0]["content_uri"] == "content://media/ch_5.mp4"
        assert json.loads(restarted.open_clip(
            json.dumps({"file": "ch_5.mp4"})))["ok"] is True
        assert bridge.calls[-1] == (
            "open_clip",
            "content://media/ch_5.mp4",
            "Movies/ClipTool/ch_5.mp4",
        )
    finally:
        runtime.configure_android(None)
