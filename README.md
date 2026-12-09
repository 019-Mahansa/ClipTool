# ClipTool

**English** | [Bahasa Indonesia](README.id.md)

![ClipTool banner](assets/banner.webp)

**Live moments, clipped automatically.**

ClipTool watches YouTube live chat, detects spikes, and renders vertical 9:16
clips with facecam on top, gameplay below, and subtitles burned in. Everything
runs locally. No editor, no cloud upload.

## Download

### Windows

[Download ClipTool for Windows](https://github.com/019-Mahansa/ClipTool/releases/latest/download/ClipTool-windows-x64.zip)
(Windows 10/11, x64, portable `.zip`)

1. Extract the zip to a writable folder, for example Downloads.
2. Open the `ClipTool` folder and run `run.bat`.
3. The dashboard opens at `http://127.0.0.1:8765`.

Windows SmartScreen may warn you because the build is not signed yet. Choose
**More info**, then **Run anyway**.

### Linux

```bash
curl -fsSL https://github.com/019-Mahansa/ClipTool/releases/latest/download/install.sh | bash
cliptool
```

- No sudo required.
- Installs to `~/.local/share/cliptool` and creates the `cliptool` command.
- Requires glibc 2.28+ (Ubuntu 20.04, Debian 11, or newer).
- Updates keep `config.json`, `channels.json`, and your `clips/`.

Or download the archive manually:
[ClipTool-linux-x64.tar.gz](https://github.com/019-Mahansa/ClipTool/releases/latest/download/ClipTool-linux-x64.tar.gz).

### Portable bundle

Every release bundles Python and ffmpeg. You do not need to install Python,
ffmpeg, or any other runtime. See
[all releases](https://github.com/019-Mahansa/ClipTool/releases/latest) for
assets and `SHA256SUMS`.

## Features

- **Chat spike detection.** Live chat becomes the moment sensor. ClipTool
  compares chat velocity against a baseline and cuts when the conversation
  explodes.
- **Vertical 9:16.** Facecam on top, gameplay below. Crop position and size are
  calibrated per channel from the dashboard.
- **Automatic subtitles.** Local transcription with faster-whisper, with
  adjustable position and size.
- **Live and replay.** Watch an ongoing stream or process a finished replay
  without downloading the full video.
- **Adaptive encoder.** Tries NVENC first, then falls back to libx264, openh264,
  or mpeg4. A GPU is not required.
- **Local dashboard.** Live chat graph, clip grid, crop calibration preview, and
  log pane.
- **Local and private.** Recordings, chat, and clips are never uploaded to a
  server.

## How to use

1. Start ClipTool with `run.bat` (Windows) or `cliptool` (Linux). The dashboard
   opens at `http://127.0.0.1:8765`.
2. Paste a YouTube live URL: either an ongoing live stream or a finished live
   replay.
3. Start. For live streams, ClipTool records to `buffer/`, monitors chat, and
   saves clips in `clips/`. For replays, it downloads the chat replay first (the
   graph fills while it downloads), detects spikes, then downloads only the
   video segments around those spikes.
4. Check the first clip. If the facecam or gameplay is cropped incorrectly,
   adjust the rect in the dashboard: click **Grab frame** (a replay shows the
   video thumbnail), then set x/y/w/h (percent) until the green box fits the
   webcam and the blue box fits the gameplay, then **Save crop**. Rects are
   stored per channel.
5. Choose the subtitle language in the **Subtitle** fieldset (or leave
   **Auto-detect** selected), set Y position and size, then click **Save subtitle**.
   The yellow dashed line marks the subtitle position. **Subtitle: ON/OFF**
   disables or enables subtitles for the next clips. **Save crop** also saves
   unsaved subtitle settings.

## Settings

`config.json`:

| key | meaning |
|-----|---------|
| `pre` | seconds before a spike (default 20) |
| `post` | seconds after a spike (default 30) |
| `max_clip` | maximum clip length, seconds (default 50) |
| `window` | rate calculation window, seconds |
| `baseline_window` | baseline length, seconds |
| `k` | spike = k x baseline |
| `min_rate` | minimum threshold, messages/second |
| `cooldown` | minimum time between clips, seconds |
| `subtitles` | auto subtitles via faster-whisper (default `true`) |
| `subtitle_model` | whisper model size (default `small`) |
| `subtitle_language` | `en`, `zh`, `id`, `ja`, `ar`; `null` = auto-detect |
| `subtitle_y` | vertical subtitle position, 0..1 from the top (default `0.51` = center) |
| `subtitle_size` | subtitle font size in px (default `76`) |

`channels.json` stores the webcam and gameplay rects per channel (0..1, relative
to the frame).

## Limitations

- One active stream at a time.
- Public streams only. Private or expiring URLs are not supported.
- Age-restricted videos are not supported. yt-dlp fails with
  `Sign in to confirm your age` and needs cookies (`--cookies-from-browser`) to
  proceed.
- Live: the buffer keeps only `pre + post + 60` seconds; clips are created when a
  spike occurs, not after the live stream ends. Clip length is limited by
  `max_clip` (50 seconds).
- Replay: chat replay must be available (the streamer can disable it). Video is
  downloaded only for spike ranges, so the full replay does not need to be
  downloaded.
- The first clip with subtitles downloads the faster-whisper model, so rendering
  can take a while. Later clips use the cached model.
- The chat endpoint uses yt-dlp's `live_chat` feature. If YouTube changes the
  protocol, the chat rate will be 0 and the dashboard will show a warning.
- Portable bundles are large because they include Python, ffmpeg, and the
  faster-whisper runtime.
- Windows builds are not code-signed yet, so SmartScreen may warn.

## Build a release

Portable builds ship Python and ffmpeg, so users do not need to install either.

```bash
python packaging/build.py
```

Output per OS:

- Windows: `dist/ClipTool-windows-x64.zip`
- Linux: `dist/ClipTool-linux-x64.tar.gz`

The Linux installer is `packaging/install.sh`. Push a `v*` tag to build both
bundles and upload them to GitHub Releases alongside `install.sh` and
`SHA256SUMS`. The website download buttons point to
`releases/latest/download/ClipTool-{windows-x64.zip,linux-x64.tar.gz}`.

## Dev

Requires Python 3.12+ and ffmpeg in `PATH`.

Windows:

```bat
python -m venv .venv
.venv\Scripts\python -m pip install -r requirements.txt
.venv\Scripts\python -m pytest -q
.venv\Scripts\python -m uvicorn app:app --port 8765
.venv\Scripts\python tests\test_render.py
```

Linux:

```bash
python3 -m venv .venv
.venv/bin/python -m pip install -r requirements.txt
.venv/bin/python -m pytest -q
.venv/bin/python -m uvicorn app:app --port 8765
.venv/bin/python tests/test_render.py
```

`tests/test_render.py` renders the last ~20 seconds of segments from `buffer/` to
`clips/test_manual.mp4`, using the last saved channel rects and the subtitle
settings from `config.json` (ON/OFF, `subtitle_y`, `subtitle_size`). Run it while
the dashboard is LIVE so the buffer is filled.

`preview/index.html` is the static dashboard preview.
`.github/workflows/pages.yml` deploys it to GitHub Pages on push to `main`
(enable **Settings → Pages → Source: GitHub Actions**).

## License

ClipTool is licensed under GPL-2.0. See [LICENSE](LICENSE).

Third-party components included in the portable bundle are listed in
[`packaging/THIRD_PARTY_NOTICES.txt`](packaging/THIRD_PARTY_NOTICES.txt).
