from pathlib import Path

import pytest

import core.clipper as clipper
from core.clipper import GAME_H, build_filter, pick_segments

WEBCAM = {"x": 0.68, "y": 0.03, "w": 0.29, "h": 0.40}
GAMEPLAY = {"x": 0.0, "y": 0.0, "w": 1.0, "h": 1.0}


def test_build_filter_geometry_and_order():
    f = build_filter(1920, 1080, WEBCAM, GAMEPLAY)
    assert "crop=557:432:1306:32" in f
    assert "crop=1920:1080:0:0" in f
    assert f"scale=1080:{GAME_H}:force_original_aspect_ratio=increase" in f
    assert "vstack=inputs=2" in f
    assert "pad=1080:1920:0:0:black" in f
    assert f.index("[face]") < f.index("[game]")


def test_gameplay_rect_is_used():
    f = build_filter(1920, 1080, WEBCAM, {"x": 0.1, "y": 0.2, "w": 0.5, "h": 0.6})
    assert "crop=960:648:192:216" in f


def test_rect_clamped_inside_frame():
    f = build_filter(1920, 1080, {"x": 0.9, "y": 0.9, "w": 0.5, "h": 0.5},
                     {"x": 0.9, "y": 0.9, "w": 0.5, "h": 0.5})
    assert "crop=192:108:1728:972" in f


def test_rect_never_smaller_than_16px():
    f = build_filter(1920, 1080, {"x": 0.5, "y": 0.5, "w": 0.0, "h": 0.0}, GAMEPLAY)
    assert "crop=16:16:960:540" in f


def test_rect_at_frame_edge_stays_inside():
    f = build_filter(1920, 1080, {"x": 1.0, "y": 1.0, "w": 0.0, "h": 0.0}, GAMEPLAY)
    assert "crop=16:16:1904:1064" in f


def test_build_filter_burns_subtitles_before_output():
    f = build_filter(1920, 1080, WEBCAM, GAMEPLAY, ",ass=sub.ass")
    assert "pad=1080:1920:0:0:black,ass=sub.ass[v]" in f


def test_render_without_subtitles_skips_transcription(tmp_path, monkeypatch):
    (tmp_path / "seg_000000.ts").write_bytes(b"")
    calls = []

    class Result:
        returncode = 0
        stderr = ""

    monkeypatch.setattr(clipper, "_probe_size", lambda *args: (1920, 1080))
    monkeypatch.setattr(clipper, "_has_audio", lambda path: True)
    monkeypatch.setattr(clipper, "_audio_chain", lambda path: "anull")
    monkeypatch.setattr(
        clipper, "_burn_subtitles",
        lambda *args: pytest.fail("subtitle transcription should be skipped"),
    )
    monkeypatch.setattr(clipper, "video_encoders", lambda: [["-c:v", "libx264"]])

    def fake_run(cmd, **kwargs):
        calls.append(cmd)
        return Result()

    monkeypatch.setattr(clipper.subprocess, "run", fake_run)

    clipper.render(["seg_000000.ts"], tmp_path / "out.mp4", {}, tmp_path,
                   log=lambda msg: None, subtitle_opts={"enabled": False})

    filter_complex = calls[-1][calls[-1].index("-filter_complex") + 1]
    assert "ass=" not in filter_complex


def test_render_caps_duration(tmp_path, monkeypatch):
    (tmp_path / "seg_000000.ts").write_bytes(b"")
    calls = []

    class Result:
        returncode = 0
        stdout = "1920,1080"
        stderr = ""

    def fake_run(cmd, **kwargs):
        calls.append(cmd)
        return Result()

    monkeypatch.setattr(clipper.subprocess, "run", fake_run)
    monkeypatch.setattr(clipper, "video_encoders", lambda: [["-c:v", "libx264"]])
    clipper.render(["seg_000000.ts"], tmp_path / "out.mp4", {}, tmp_path,
                   max_duration=50)
    cmd = calls[-1]
    assert cmd[cmd.index("-t") + 1] == "50"


# Encoder fallback tests contributed by @019-Mahansa (commit 1441cdd).
def test_video_encoders_skips_unusable_hardware(monkeypatch):
    monkeypatch.setattr(clipper, "encoder_works",
                        lambda name: name == "libopenh264")
    assert clipper.video_encoders() == [["-c:v", "libopenh264", "-b:v", "8M"]]


def test_video_encoders_keeps_preference_order(monkeypatch):
    monkeypatch.setattr(clipper, "encoder_works",
                        lambda name: name in ("h264_nvenc", "libx264"))
    names = [args[1] for args in clipper.video_encoders()]
    assert names == ["h264_nvenc", "libx264"]


def test_render_falls_back_to_next_encoder(tmp_path, monkeypatch):
    (tmp_path / "seg_000000.ts").write_bytes(b"")
    renders = []

    class Result:
        def __init__(self, returncode=0, stdout="", stderr=""):
            self.returncode = returncode
            self.stdout = stdout
            self.stderr = stderr

    def fake_run(cmd, **kwargs):
        if cmd[0] == "ffprobe":
            stream = cmd[cmd.index("-select_streams") + 1]
            return Result(stdout="" if stream == "a" else "1920,1080")
        renders.append(cmd)
        if "h264_nvenc" in cmd:
            return Result(1, stderr="[h264_nvenc] Cannot load libcuda.so.1")
        return Result()

    monkeypatch.setattr(clipper.subprocess, "run", fake_run)
    monkeypatch.setattr(clipper, "video_encoders", lambda: [
        ["-c:v", "h264_nvenc"],
        ["-c:v", "libopenh264", "-b:v", "8M"],
    ])
    clipper.render(["seg_000000.ts"], tmp_path / "out.mp4", {}, tmp_path,
                   log=lambda msg: None)
    assert len(renders) == 2
    assert "h264_nvenc" in renders[0]
    assert "libopenh264" in renders[1]


def test_error_excerpt_keeps_start_and_end():
    text = "Error: FFmpegKit failed to start\nCaused by: UnsatisfiedLinkError"
    text += "x" * 2000 + "\nNativeLoader.loadLibrary(48)"
    excerpt = clipper.runtime.error_excerpt(text, 500)
    assert excerpt.startswith("Error: FFmpegKit failed to start")
    assert "Caused by: UnsatisfiedLinkError" in excerpt
    assert excerpt.endswith("NativeLoader.loadLibrary(48)")
    assert "\n...\n" in excerpt
    assert len(excerpt) <= 500


def test_render_error_keeps_cause_chain_and_stack_tail(tmp_path, monkeypatch):
    (tmp_path / "seg_000000.ts").write_bytes(b"")

    class Result:
        def __init__(self, returncode=0, stdout="", stderr=""):
            self.returncode = returncode
            self.stdout = stdout
            self.stderr = stderr

    detail = (
        "java.lang.Error: FFmpegKit failed to start on brand:test.\n"
        "Caused by: java.lang.UnsatisfiedLinkError: dlopen failed\n"
        + "at com.antonkarpenko.ffmpegkit.NativeLoader.loadLibrary(48)\n" * 40
        + "at com.antonkarpenko.ffmpegkit.NativeLoader.loadLibrary(48)"
    )

    def fake_run(cmd, **kwargs):
        if cmd[0] == "ffprobe":
            stream = cmd[cmd.index("-select_streams") + 1]
            return Result(stdout="" if stream == "a" else "1920,1080")
        return Result(1, stderr=detail)

    monkeypatch.setattr(clipper.subprocess, "run", fake_run)
    monkeypatch.setattr(clipper, "video_encoders", lambda: [["-c:v", "libx264"]])
    with pytest.raises(RuntimeError) as exc:
        clipper.render(["seg_000000.ts"], tmp_path / "out.mp4", {}, tmp_path,
                       log=lambda msg: None)
    message = str(exc.value)
    assert "FFmpegKit failed to start" in message
    assert "Caused by: java.lang.UnsatisfiedLinkError" in message
    assert message.endswith("NativeLoader.loadLibrary(48)")
    assert len(message) <= 1600


def test_render_raises_when_all_encoders_fail(tmp_path, monkeypatch):
    (tmp_path / "seg_000000.ts").write_bytes(b"")

    class Result:
        def __init__(self, returncode=0, stdout="", stderr=""):
            self.returncode = returncode
            self.stdout = stdout
            self.stderr = stderr

    def fake_run(cmd, **kwargs):
        if cmd[0] == "ffprobe":
            stream = cmd[cmd.index("-select_streams") + 1]
            return Result(stdout="" if stream == "a" else "1920,1080")
        return Result(1, stderr="[h264_nvenc] Cannot load libcuda.so.1")

    monkeypatch.setattr(clipper.subprocess, "run", fake_run)
    monkeypatch.setattr(clipper, "video_encoders", lambda: [["-c:v", "h264_nvenc"]])
    with pytest.raises(RuntimeError, match="libcuda"):
        clipper.render(["seg_000000.ts"], tmp_path / "out.mp4", {}, tmp_path,
                       log=lambda msg: None)


def test_pick_segments_covers_window():
    entries = [(f"seg_{i:06d}.ts", i * 2.0, i * 2.0 + 2.0) for i in range(100)]
    assert pick_segments(entries, 20.0, 40.0) == [f"seg_{i:06d}.ts" for i in range(10, 20)]


def test_pick_segments_short_buffer():
    entries = [("seg_000000.ts", 0.0, 2.0)]
    assert pick_segments(entries, 0.0, 5.0) == ["seg_000000.ts"]


def test_audio_chain_delays_late_audio(monkeypatch):
    monkeypatch.setattr(clipper, "_first_pts",
                        lambda path, stream: 10.0 if stream == "v:0" else 10.5)
    chain = clipper._audio_chain(Path("seg.ts"))
    assert chain.startswith("adelay=500|500")


def test_audio_chain_trims_early_audio(monkeypatch):
    monkeypatch.setattr(clipper, "_first_pts",
                        lambda path, stream: 10.5 if stream == "v:0" else 10.0)
    chain = clipper._audio_chain(Path("seg.ts"))
    assert chain.startswith("atrim=start=0.500")


@pytest.mark.parametrize("resolution,width,height", [
    ("540x960", 540, 960),
    ("720x1280", 720, 1280),
    ("1080x1920", 1080, 1920),
])
def test_build_filter_supports_video_profiles(resolution, width, height):
    profile = clipper.VIDEO_PROFILES[resolution]
    assert (profile["w"], profile["h"]) == (width, height)
    face_h, game_h = clipper.split_heights(height)
    assert face_h % 2 == 0 and game_h % 2 == 0
    assert face_h + game_h == height
    f = clipper.build_filter(1920, 1080, WEBCAM, GAMEPLAY,
                             out_w=width, out_h=height)
    assert f"scale={width}:{face_h}:force_original_aspect_ratio=increase" in f
    assert f"scale={width}:{game_h}:force_original_aspect_ratio=increase" in f
    assert f"pad={width}:{height}:0:0:black" in f


def test_video_profiles_have_minimum_specs():
    for profile in clipper.VIDEO_PROFILES.values():
        assert profile["min_ram_gb"] >= 3
        assert profile["min_android"] >= 8
        assert profile["label"]
    for preset in clipper.ENCODER_PRESETS.values():
        assert preset["min_ram_gb"] >= 3
        assert preset["label"]


def test_android_auto_preset_adds_mediacodec_candidate(monkeypatch):
    monkeypatch.setenv("CLIPTOOL_PLATFORM", "android")
    names = [name for name, _ in clipper._encoder_candidates("auto_mediacodec")]
    assert names[0] == "h264_mediacodec"
    assert "libx264" in names
    names = [name for name, _ in clipper._encoder_candidates("ultrafast")]
    assert "h264_mediacodec" not in names
    x264 = dict(clipper._encoder_candidates("ultrafast"))["libx264"]
    assert "ultrafast" in x264


def test_render_uses_resolution_and_preset_render_opts(tmp_path, monkeypatch):
    (tmp_path / "seg_000000.ts").write_bytes(b"")
    calls = []

    class Result:
        returncode = 0
        stdout = "1920,1080"
        stderr = ""

    def fake_run(cmd, **kwargs):
        calls.append(cmd)
        return Result()

    monkeypatch.setattr(clipper.subprocess, "run", fake_run)
    monkeypatch.setattr(clipper, "video_encoders", lambda preset=None: [
        ["-c:v", "libx264", "-preset", preset or "veryfast"]])
    clipper.render(["seg_000000.ts"], tmp_path / "out.mp4", {}, tmp_path,
                   subtitle_opts={"enabled": False},
                   render_opts={"resolution": "720x1280", "preset": "ultrafast"})
    cmd = calls[-1]
    filter_complex = cmd[cmd.index("-filter_complex") + 1]
    assert "pad=720:1280:0:0:black" in filter_complex
    assert "ultrafast" in cmd


def test_encoder_probe_uses_rawvideo_not_lavfi(tmp_path, monkeypatch):
    monkeypatch.setenv("CLIPTOOL_CLIPS_DIR", str(tmp_path))
    seen = []

    class Result:
        returncode = 0
        stdout = ""
        stderr = ""

    def fake_run(cmd, cwd=None, timeout=None):
        seen.append(cmd)
        probe_path = Path(cmd[cmd.index("-i") + 1])
        assert probe_path.exists()
        assert probe_path.stat().st_size == 64 * 64 * 3 // 2
        assert probe_path.parent.parent == tmp_path
        return Result()

    clipper._probe_cache.clear()
    clipper._probe_errors.clear()
    try:
        monkeypatch.setattr(clipper.runtime, "run_media", fake_run)
        assert clipper.encoder_works("libx264") is True
        assert seen
        cmd = seen[0]
        assert "lavfi" not in cmd
        assert cmd[cmd.index("-f") + 1] == "rawvideo"
        assert cmd[cmd.index("-pix_fmt") + 1] == "yuv420p"
        assert list(tmp_path.glob("cliptool-probe-*")) == []
    finally:
        clipper._probe_cache.clear()
        clipper._probe_errors.clear()


def test_render_no_encoder_reports_probe_error(tmp_path, monkeypatch):
    monkeypatch.setenv("CLIPTOOL_CLIPS_DIR", str(tmp_path))
    (tmp_path / "seg_000000.ts").write_bytes(b"")

    class Result:
        returncode = 1
        stdout = ""
        stderr = "Unknown encoder 'libx264'"

    clipper._probe_cache.clear()
    clipper._probe_errors.clear()
    try:
        monkeypatch.setattr(
            clipper.runtime, "run_media",
            lambda cmd, cwd=None, timeout=None: Result())
        monkeypatch.setattr(clipper, "_probe_size", lambda *args: (1920, 1080))
        monkeypatch.setattr(clipper, "_has_audio", lambda path: False)
        assert clipper.video_encoders() == []
        with pytest.raises(RuntimeError, match="libx264: Unknown encoder"):
            clipper.render(["seg_000000.ts"], tmp_path / "out.mp4", {},
                           tmp_path, log=lambda msg: None)
    finally:
        clipper._probe_cache.clear()
        clipper._probe_errors.clear()
