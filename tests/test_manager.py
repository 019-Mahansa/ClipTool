import time

import pytest

from core.manager import DEFAULT_GAMEPLAY, DEFAULT_WEBCAM, Manager


def test_state_idle_before_start(tmp_path):
    manager = Manager(tmp_path)
    assert manager.state()["status"] == "idle"
    assert manager.state()["clips"] == []
    assert manager.state()["rects"]["gameplay"] == DEFAULT_GAMEPLAY


def test_partial_config_is_merged_with_defaults(tmp_path):
    (tmp_path / "config.json").write_text('{"pre": 5}')
    manager = Manager(tmp_path)
    assert manager.config["pre"] == 5
    assert manager.config["window"] == 10
    assert manager.state()["status"] == "idle"


def test_rects_default_and_persist(tmp_path):
    manager = Manager(tmp_path)
    assert manager.rects_for("ishowspeed")["webcam"]["w"] == DEFAULT_WEBCAM["w"]
    manager.save_rects(
        "ishowspeed",
        {"x": 0.1, "y": 0.1, "w": 0.2, "h": 0.2},
        {"x": 0.2, "y": 0.2, "w": 0.5, "h": 0.5},
    )
    saved = Manager(tmp_path).rects_for("ishowspeed")
    assert saved["webcam"]["x"] == 0.1
    assert saved["gameplay"]["x"] == 0.2


def test_last_saved_channel_is_reordered_to_end(tmp_path):
    manager = Manager(tmp_path)
    manager.save_rects("a", {}, {})
    manager.save_rects("b", {}, {})
    manager.save_rects("a", {}, {})
    data = manager._load_json(manager.channels_path, {})
    assert list(data) == ["b", "a"]


def test_old_flat_rect_is_read_as_webcam(tmp_path):
    (tmp_path / "channels.json").write_text('{"x": {"x": 0.1, "y": 0.1, "w": 0.2, "h": 0.2}}')
    rects = Manager(tmp_path).rects_for("x")
    assert rects["webcam"]["x"] == 0.1
    assert rects["gameplay"] == DEFAULT_GAMEPLAY


def test_default_rect_is_used_for_unknown_channel(tmp_path):
    manager = Manager(tmp_path)
    manager.save_rects("", {"x": 0.1, "y": 0.1, "w": 0.2, "h": 0.2}, {})
    assert manager.rects_for("new-channel")["webcam"]["x"] == 0.1


def test_corrupt_channels_file_is_backed_up(tmp_path):
    (tmp_path / "channels.json").write_text("not json")
    manager = Manager(tmp_path)
    assert manager.rects_for("x")["webcam"] == DEFAULT_WEBCAM
    assert (tmp_path / "channels.json.corrupt").exists()


def test_rects_are_clamped(tmp_path):
    manager = Manager(tmp_path)
    manager.save_rects(
        "x",
        {"x": 0.9, "y": 0.9, "w": 0.5, "h": 0.5},
        {"x": 0.9, "y": 0.9, "w": 0.5, "h": 0.5},
    )
    rects = manager.rects_for("x")
    for key in ("webcam", "gameplay"):
        assert rects[key]["x"] + rects[key]["w"] <= 1.0
        assert rects[key]["y"] + rects[key]["h"] <= 1.0


def test_clip_length_capped_at_max(tmp_path):
    manager = Manager(tmp_path)
    manager.config["pre"] = 20
    manager.config["post"] = 99
    manager.config["max_clip"] = 50
    allowed_post = manager.config["max_clip"] - manager.config["pre"]
    assert min(manager.config["post"], allowed_post) == 30


def test_spike_schedules_clip_without_recorder(tmp_path):
    manager = Manager(tmp_path)
    manager.status = "live"
    manager.started_wall = time.time() - 100
    for i in range(100):
        for _ in range(5):
            manager._on_chat(100.0 + i)
    for i in range(10):
        for _ in range(30):
            manager._on_chat(200.0 + i)
    assert manager.clips_scheduled == 1


def test_chat_problem_flags_dead_stalled_and_unstarted(tmp_path):
    class FakeChat:
        def __init__(self, alive=True, started=True, last=None):
            self._alive = alive
            self.started = started
            self.last_message_at = last

        def is_alive(self):
            return self._alive

    now = time.time()
    manager = Manager(tmp_path)
    manager.status = "live"
    manager.started_wall = now - 100
    manager._chat_since = now - 100
    manager.chat = FakeChat(alive=False)
    assert manager._chat_problem(now) == "chat died"
    manager.chat = FakeChat(started=True, last=now - 31)
    assert manager._chat_problem(now) == "chat stalled >30 seconds"
    manager.chat = FakeChat(started=True, last=now)
    assert manager._chat_problem(now) is None
    manager.chat = FakeChat(started=False)
    manager._chat_since = now - 100
    assert manager._chat_problem(now) == "chat not read after 30 seconds"
    manager.chat = FakeChat(started=True, last=None)
    assert manager._chat_problem(now) == "chat stalled >30 seconds"


def test_save_config_clamps_and_persists(tmp_path):
    manager = Manager(tmp_path)
    manager.save_config({"subtitle_y": 2, "subtitle_size": 5000})
    assert manager.config["subtitle_y"] == 1.0
    assert manager.config["subtitle_size"] == 200
    assert manager.state()["subtitle"] == {
        "enabled": True, "language": None, "y": 1.0, "size": 200
    }
    assert Manager(tmp_path).config["subtitle_y"] == 1.0
    assert "subtitle_x" not in manager.config


def test_subtitles_toggle_persists(tmp_path):
    manager = Manager(tmp_path)
    manager.save_config({"subtitles": False})
    assert manager.state()["subtitle"]["enabled"] is False
    assert Manager(tmp_path).config["subtitles"] is False
    manager.save_config({"subtitles": True})
    assert manager.state()["subtitle"]["enabled"] is True


def test_subtitle_language_saves_and_reaches_render_opts(tmp_path):
    manager = Manager(tmp_path)
    manager.save_config({"subtitle_language": "ja"})
    assert manager.state()["subtitle"]["language"] == "ja"
    assert manager._subtitle_opts()["language"] == "ja"
    assert Manager(tmp_path).config["subtitle_language"] == "ja"


def test_subtitle_language_rejects_unsupported_values(tmp_path):
    manager = Manager(tmp_path)
    with pytest.raises(ValueError, match="unsupported subtitle language"):
        manager.save_config({"subtitle_language": []})


def test_vod_pipeline_renders_each_spike(tmp_path, monkeypatch):
    manager = Manager(tmp_path)
    manager.url = "https://example.com/replay"
    chat = tmp_path / "chat.live_chat.json"
    chat.write_bytes(b"")
    monkeypatch.setattr("core.manager.download_chat", lambda url, outdir, *a: chat)
    monkeypatch.setattr("core.manager.read_offsets", lambda path: [120.0])
    monkeypatch.setattr("core.manager.find_spikes",
                        lambda offsets, **cfg: [(120.0, 10.0, 2.0)])

    def fake_section(url, start, end, out):
        out.write_bytes(b"x")
        return out

    monkeypatch.setattr("core.manager.download_section", fake_section)
    monkeypatch.setattr("core.manager.render", lambda *args, **kwargs: None)

    manager._run_vod(
        {
            "title": "Replay",
            "channel": "ch",
            "thumbnail": "https://example.com/thumb.jpg",
        },
        manager._job,
    )

    assert manager.status == "done"
    assert manager.thumbnail == "https://example.com/thumb.jpg"
    assert manager.clips_scheduled == 1
    assert manager.clips[0]["file"] == "ch_120.mp4"
    assert manager.clips[0]["at"] == "video 00:02:00"
    assert not list(manager.buffer_dir.glob("sec_*.mp4"))
    assert manager.recorder.outdir is None


def test_vod_curve_updates_graph_before_finish(tmp_path):
    manager = Manager(tmp_path)
    manager.status = "vod"
    manager._set_vod_curve([1.0, 1.0, 2.0, 10.0])
    state = manager.state()
    assert state["messages"] == 4
    assert state["vod_curve"]
    assert state["rate"] == 0.4
    assert state["threshold"] >= manager.config["min_rate"]


def test_clip_saved_hook_and_index_persist(tmp_path):
    manager = Manager(tmp_path)

    def hook(meta, path):
        meta["content_uri"] = f"content://clips/{meta['file']}"
        meta["display_path"] = f"Movies/ClipTool/{meta['file']}"

    manager.on_clip_saved = hook
    clip_path = tmp_path / "clips" / "ch_10.mp4"
    manager._record_clip({"file": "ch_10.mp4", "score": 2.0}, clip_path)
    assert manager.clips[0]["content_uri"] == "content://clips/ch_10.mp4"
    assert manager.clips[0]["display_path"] == "Movies/ClipTool/ch_10.mp4"
    reloaded = Manager(tmp_path)
    assert reloaded.clips == manager.clips
    assert (tmp_path / "clips_index.json").exists()


def test_clip_saved_hook_failure_does_not_drop_clip(tmp_path):
    manager = Manager(tmp_path)

    def broken_hook(meta, path):
        raise RuntimeError("boom")

    manager.on_clip_saved = broken_hook
    manager._record_clip({"file": "ch_11.mp4"}, tmp_path / "ch_11.mp4")
    assert manager.clips[0]["file"] == "ch_11.mp4"
    assert any("clip publish failed" in line for line in manager.logs)


def test_env_directory_overrides(tmp_path, monkeypatch):
    data = tmp_path / "data"
    buffer_dir = tmp_path / "buf"
    clips = tmp_path / "outclips"
    monkeypatch.setenv("CLIPTOOL_DATA_DIR", str(data))
    monkeypatch.setenv("CLIPTOOL_BUFFER_DIR", str(buffer_dir))
    monkeypatch.setenv("CLIPTOOL_CLIPS_DIR", str(clips))
    manager = Manager(tmp_path / "ignored")
    assert manager.root == data
    assert manager.buffer_dir == buffer_dir
    assert manager.clips_dir == clips


def test_video_resolution_and_preset_validation(tmp_path):
    manager = Manager(tmp_path)
    manager.save_config({"video_resolution": "540x960",
                         "video_preset": "ultrafast"})
    assert manager.state()["video_resolution"] == "540x960"
    assert manager.state()["video_preset"] == "ultrafast"
    assert manager._render_opts() == {"resolution": "540x960",
                                      "preset": "ultrafast"}
    reloaded = Manager(tmp_path)
    assert reloaded.config["video_resolution"] == "540x960"
    assert reloaded.config["video_preset"] == "ultrafast"
    with pytest.raises(ValueError, match="unsupported video resolution"):
        manager.save_config({"video_resolution": "4k"})
    with pytest.raises(ValueError, match="unsupported video preset"):
        manager.save_config({"video_preset": "slow"})


def test_android_defaults_lock_subtitles_and_use_mobile_profile(tmp_path, monkeypatch):
    monkeypatch.setenv("CLIPTOOL_PLATFORM", "android")
    manager = Manager(tmp_path)
    state = manager.state()
    assert state["android"] is True
    assert state["video_resolution"] == "720x1280"
    assert state["video_preset"] == "auto_mediacodec"
    assert state["subtitle"]["enabled"] is False
    assert manager._subtitle_opts()["enabled"] is False
    manager.save_config({"subtitles": True, "video_resolution": "1080x1920",
                         "video_preset": "faster"})
    assert manager.config["subtitles"] is False
    assert manager.config["video_resolution"] == "1080x1920"
    assert manager.config["video_preset"] == "faster"


def test_spike_sensitivity_updates_detector_and_persists(tmp_path):
    from core.detector import sensitivity_params

    manager = Manager(tmp_path)
    assert manager.state()["spike_sensitivity"] == 5.0
    manager.save_config({"spike_sensitivity": 8.0})
    expected_k, expected_min = sensitivity_params(8.0)
    assert manager.config["spike_sensitivity"] == 8.0
    assert manager.config["k"] == expected_k
    assert manager.config["min_rate"] == expected_min
    assert manager.detector.k == expected_k
    assert manager.detector.min_rate == expected_min
    assert manager.state()["spike_sensitivity"] == 8.0
    reloaded = Manager(tmp_path)
    assert reloaded.config["spike_sensitivity"] == 8.0
    assert reloaded.detector.k == expected_k
    assert reloaded.detector.min_rate == expected_min


def test_spike_sensitivity_clamps_and_rejects_bad_values(tmp_path):
    manager = Manager(tmp_path)
    manager.save_config({"spike_sensitivity": 99})
    assert manager.config["spike_sensitivity"] == 10.0
    manager.save_config({"spike_sensitivity": 0})
    assert manager.config["spike_sensitivity"] == 1.0
    with pytest.raises(ValueError, match="invalid spike sensitivity"):
        manager.save_config({"spike_sensitivity": "nope"})
    with pytest.raises(ValueError, match="invalid spike sensitivity"):
        manager.save_config({"spike_sensitivity": True})


def test_spike_sensitivity_updates_vod_threshold(tmp_path):
    manager = Manager(tmp_path)
    manager._set_vod_curve([1.0] * 100)
    before = manager.state()["threshold"]
    manager.save_config({"spike_sensitivity": 9.0})
    after = manager.state()["threshold"]
    assert after < before
