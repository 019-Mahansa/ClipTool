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
