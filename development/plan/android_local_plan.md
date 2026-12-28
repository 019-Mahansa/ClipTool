# Rencana Implementasi: ClipTool Android Standalone (APK)

## Goal Description

Membangun aplikasi **Android Standalone (`.apk`)** untuk ClipTool yang bisa dipasang **1 klik** dan berjalan **100% lokal di handphone Android** (tanpa PC, tanpa Termux, tanpa server cloud) dengan target perangkat **Android lawas hingga menengah** (`minSdk 24` / Android 7.0+ atau `minSdk 26` / Android 8.0+, ABI `arm64-v8a` dan `armeabi-v7a`).

### Keputusan Desain (Berdasarkan Jawaban Anda)

| Poin | Keputusan |
|---|---|
| **Arsitektur** | **Opsi C — APK Android Standalone** (Kotlin + Chaquopy + Foreground Service + WebView/Native UI) |
| **Target perangkat** | **Lawas – menengah**; user dapat memilih sendiri **resolusi & preset encode video** dengan **spek minimum** di tiap opsi dan **dialog peringatan** sebelum memilih |
| **Subtitle di Android** | **Dinonaktifkan** di APK (fokus potong klip cepat, ukuran APK kecil, hemat RAM & baterai). Kode subtitle multilingual di desktop tetap utuh untuk Windows/Linux maupun ekspansi opsional di masa depan |
| **Penyimpanan klip** | Otomatis tersimpan ke **Galeri (`Movies/ClipTool`)** lewat `MediaStore` / `MediaScanner`; saat klip selesai, user bisa **klik klip untuk membuka/melihatnya langsung** atau **klik "Buka lokasi" menuju folder penyimpanannya** |
| **Bahasa subtitle (arsitektur masa depan/desktop)** | Tetap **Multilingual** (`en`, `zh`, `id`, `ja`, `ar`, auto-detect) — tidak dikunci ke `.en` |
| **Paket APK (`applicationId`)** | `io.github.mahansa.cliptool` |
| **Target SDK & ABI** | `minSdk 24` (Android 7.0+) dengan split APK terpisah **`arm64-v8a`** & **`armeabi-v7a`** |
| **Antarmuka APK** | **WebView** memakai ulang dashboard `static/` (konsisten dengan desktop) |
| **Update `yt-dlp`** | **Ya** — tombol **Update yt-dlp** in-app di Pengaturan APK v1 |

> [!NOTE]
> Hasil pengecekan lingkungan lokal menunjukkan JDK compiler (`javac`), `gradle`, `adb`, dan Android SDK (`ANDROID_HOME`) **belum terpasang** di komputer ini (`/usr/bin/java` saja yang ada). Oleh karena itu rencana ini menyertakan workflow **GitHub Actions** (`.github/workflows/android-apk.yml`) agar APK dapat di-build otomatis di cloud tanpa wajib memasang Android Studio secara lokal.

---

## Arsitektur Sistem

```mermaid
flowchart TB
  subgraph UI["Android App UI (Kotlin)"]
    Main["MainActivity + WebView (dashboard static/)"]
    Share["Share Intent (YouTube App -> ClipTool)"]
    Settings["Dialog Pengaturan Resolusi/Preset + Warning Spek Min"]
    Gallery["Aksi Klik Klip / Buka Folder (MediaStore + DocumentsContract)"]
  end

  subgraph SVC["Android Foreground Service (Tahan Doze & Background)"]
    FG["ClipToolService + WakeLock + Notifikasi Status"]
    Bridge["Chaquopy Bridge (Python in-process)"]
    Media["FFmpeg Runner (ffmpeg-kit 16KB GPL: MediaCodec / libx264)"]
    Store["MediaStore Publisher (Movies/ClipTool)"]
  end

  subgraph PY["Core Python ClipTool (Shared dengan Desktop)"]
    Mgr["core/manager.py"]
    Det["core/detector.py (pure Python)"]
    Rec["core/recorder.py (yt-dlp API in-process)"]
    Chat["core/chat.py (yt-dlp API in-process)"]
    Clip["core/clipper.py (pluggable runner, subtitles OFF)"]
  end

  Share --> Main
  Main <-->|"JS Bridge / Local HTTP"| FG
  Settings --> FG
  FG --> Bridge
  Bridge --> Mgr
  Mgr --> Det
  Mgr --> Rec
  Mgr --> Chat
  Mgr --> Clip
  Rec --> Media
  Clip --> Media
  Media --> Store
  Store --> Gallery
```

### Mengapa **Tanpa** FastAPI / Pydantic-Core / Whisper di APK?

Penelusuran kode menunjukkan bahwa **tidak ada satu pun modul di `core/` yang membutuhkan `fastapi`, `pydantic`, `uvicorn`, atau `av`**:
- [detector.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/detector.py): Python murni.
- [manager.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/manager.py), [recorder.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/recorder.py), [chat.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/chat.py), [clipper.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/clipper.py): hanya stdlib + `yt-dlp` + `ffmpeg`/`ffprobe` + (opsional) `subtitles`.
- Menghindari `fastapi` + `pydantic-core` (Rust) + `uvicorn` di Chaquopy **menghilangkan blocker kompilasi terbesar**, memangkas ukuran APK puluhan MB, dan menghemat RAM secara signifikan di HP lawas–menengah.
- Menghindari `faster-whisper` / `ctranslate2` / `numpy` / `whisper.cpp` di APK menjaga performa potong klip tetap cepat dan mencegah crash Out-Of-Memory (OOM) pada HP RAM 3–4 GB.
- Sebagai gantinya, APK menggunakan **Chaquopy** + **Kotlin `ClipToolService`** (dengan jembatan JS/local HTTP stdlib ringan ke WebView yang memakai ulang UI `static/` yang sudah ada!).

---

## User Review Required

> [!IMPORTANT]
> **Pemakaian `ffmpeg-kit` 16KB GPL untuk Android 15+**:
> Karena `arthenica/ffmpeg-kit` resmi sudah diarsipkan dan Android 15+ mewajibkan kompatibilitas **16KB page size**, APK perlu memakai fork komunitas `ffmpeg-kit` GPL yang sudah mendukung 16KB (mis. `com.moizhassan.ffmpeg:ffmpeg-kit-16kb` / `io.github.minorlai:ffmpeg-kit-16kb` / `io.github.jamaismagic.ffmpeg`) atau build FFmpeg NDK mandiri. Secara lisensi ini **kompatibel** karena ClipTool sudah berlisensi **GPL-2.0**.

> [!WARNING]
> **Keterbatasan `yt-dlp` di dalam Chaquopy & Perubahan YouTube**:
> - Di dalam APK Chaquopy, `sys.executable` tidak bisa dipanggil lewat `subprocess.Popen([sys.executable, "-m", "yt_dlp", ...])`. Karena itu [recorder.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/recorder.py) dan [chat.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/chat.py) harus diubah agar mendukung mode **`yt_dlp.YoutubeDL(...)` in-process**.
> - Karena YouTube sering mengubah protokol ekstraktor, disarankan menyertakan tombol **Update yt-dlp** di Pengaturan APK (mengunduh wheel pure-Python `yt-dlp` terbaru ke penyimpanan privat aplikasi tanpa harus install ulang seluruh APK).

> [!CAUTION]
> **Keterbatasan `ACTION_VIEW` Folder pada File Manager Android**:
> Android tidak punya satu Intent standar tunggal yang dijamin membuka "sorot file tertentu di folder" di **semua** merek HP (Samsung, Xiaomi, Oppo, Vivo, Pixel). Rencana ini menerapkan **strategi fallback berlapis**:
> 1. Klik **thumbnail/kartu klip** → putar/buka video via `Intent.ACTION_VIEW` dengan `MediaStore` `content://` URI (`video/mp4`).
> 2. Klik **"Buka lokasi"** → coba buka folder `Movies/ClipTool` via `DocumentsContract` / File Manager bawaan (`application/vnd.android.document/directory`); bila tidak didukung oleh file manager perangkat, fallback ke `ACTION_VIEW` aplikasi Galeri + dialog/toast yang menampilkan path pasti (`Movies/ClipTool/<nama_file>.mp4`) dengan tombol **Salin path**.

> [!IMPORTANT]
> **Pendaftaran Paket & Signing APK**:
> Build release memerlukan keystore Android (`CLIPTOOL_KEYSTORE_BASE64`, alias, password) di GitHub Secrets. Untuk pengujian awal, workflow CI dapat menghasilkan **debug-signed APK** terlebih dahulu yang langsung bisa dipasang di HP (dengan izin "Install from unknown sources").

---

## Open Questions

Tidak ada pertanyaan terbuka tersisa — seluruh keputusan desain sudah terkunci sesuai pilihan Anda:
- `applicationId`: `io.github.mahansa.cliptool`
- `minSdk 24` (Android 7.0+) dengan ABI split `arm64-v8a` & `armeabi-v7a`
- Antarmuka utama: WebView (`static/`)
- Tombol **Update yt-dlp** in-app disertakan di v1

---

## Proposed Changes

Perubahan dibagi menjadi 2 bagian besar:
1. **Adaptasi ringan pada `core/`** (100% backwards-compatible dengan Windows/Linux & 52 unit test yang ada).
2. **Proyek Android baru di folder `android/`** + workflow CI `.github/workflows/android-apk.yml`.

---

### 1. Core Python Compatibility Layer (Shared Desktop + Android)

#### [NEW] [runtime.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/runtime.py)
Abstraksi tipis untuk menjalankan perintah media (`ffmpeg`/`ffprobe`) dan mendeteksi mode runtime Android/Chaquopy:
- `is_android() -> bool` (cek env `CLIPTOOL_PLATFORM=android` atau `"android" in sys.platform` / `ANDROID_ROOT`).
- `set_media_runner(fn)` / `run_media(args, cwd=None, timeout=None)` — di desktop memanggil `subprocess.run(args, ...)`, di Android APK memanggil callback Kotlin (`FFmpegKit.executeWithArguments` / `FFprobeKit.executeWithArguments`).
- `start_media_process(args, cwd=None, log_path=None)` — handle proses perekaman background (`poll()`, `terminate()`, `kill()`, `wait()`), menggunakan `subprocess.Popen` di desktop dan `FFmpegKit.executeWithArgumentsAsync` wrapper di Android.
- `get_media_callback()` untuk notifikasi ke Kotlin saat klip selesai (dipakai mem-publish ke `MediaStore` dan menampilkan notifikasi Android).

#### [MODIFY] [subtitles.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/subtitles.py)
- Jadikan `import numpy as np` **lazy import** di dalam `_load_wav()` (bukan di top-level module) agar `core/clipper.py` dapat di-import di APK Android tanpa mem-bundle `numpy` atau `faster-whisper`.
- Tidak mengubah logika transkripsi multilingual desktop sedikit pun.

#### [MODIFY] [recorder.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/recorder.py)
- Tambahkan jalur **`yt_dlp.YoutubeDL` in-process** untuk:
  - `resolve(url)`: memakai `YoutubeDL({"quiet": True, "no_warnings": True, "noplaylist": True}).extract_info(url, download=False)` saat mode in-process/Android (menghindari `subprocess([sys.executable, "-m", "yt_dlp"])` yang gagal di Chaquopy).
  - `_stream_urls(url)`: ekstrak URL stream terbaik via `YoutubeDL` (`format="bv*+ba/b"`).
  - `download_section(url, start, end, out)`: pakai `download_ranges` (`yt_dlp.utils.download_range_func`) + `force_keyframes_at_cuts` via API Python, dengan fallback subprocess untuk desktop.
- Pada `Recorder.start()` / `stop()` / `alive()`: gunakan `runtime.start_media_process(...)` agar di APK dapat berjalan melalui `FFmpegKit.executeWithArgumentsAsync` (dan bisa dihentikan bersih via `FFmpegKit.cancel(sessionId)`).

#### [MODIFY] [chat.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/chat.py)
- Tambahkan jalur in-process untuk `download_chat()` dan `ChatWatcher`:
  - Di desktop: tetap memakai `subprocess.Popen([sys.executable, "-m", "yt_dlp", ...])`.
  - Di Android (`runtime.is_android()`): jalankan `yt_dlp.YoutubeDL` di thread terpisah dengan opsi `skip_download=True, writesubtitles=True, subtitleslangs=["live_chat"], outtmpl=...`, dan periksa `stop_event` secara berkala melalui `progress_hooks` / logger hook agar bisa dibatalkan seketika.
  - Tetap menulis file `chat.live_chat.json` / `.part` ke `outdir` sehingga parser `_feed()` / `parse_messages()` / `_emit()` yang sudah ada dipakai ulang 100%.

#### [MODIFY] [clipper.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/clipper.py)
- Jadikan `OUT_W`, `OUT_H`, `FACE_H`, `GAME_H` sebagai nilai default yang bisa di-override melalui `render_opts`:
  ```python
  VIDEO_PROFILES = {
      "540x960":   {"w": 540,  "h": 960,  "min_ram_gb": 3, "min_android": 8,  "label": "540p Ringan (HP lawas)"},
      "720x1280":  {"w": 720,  "h": 1280, "min_ram_gb": 4, "min_android": 9,  "label": "720p Seimbang (Rekomendasi)"},
      "1080x1920": {"w": 1080, "h": 1920, "min_ram_gb": 6, "min_android": 10, "label": "1080p Tajam (Berat)"},
  }
  ENCODER_PRESETS = {
      "auto_mediacodec": {"label": "Otomatis (MediaCodec → x264)", "min_ram_gb": 3},
      "ultrafast":       {"label": "x264 Ultrafast (Paling cepat)",  "min_ram_gb": 3},
      "veryfast":        {"label": "x264 Veryfast (Seimbang)",       "min_ram_gb": 4},
      "faster":          {"label": "x264 Faster (Tajam & berat)",    "min_ram_gb": 6},
  }
  ```
- Hitung `face_h = round(out_h * 920 / 1920)` (selalu genap agar kompatibel YUV420p) dan `game_h = out_h - face_h`.
- Tambahkan kandidat `h264_mediacodec` **hanya saat di Android & opsi `auto_mediacodec` dipilih** (karena di dalam APK JVM context, `MediaCodec` tetap dapat bekerja termasuk pada Android 15+, dengan fallback otomatis ke `libx264` bila gagal pada SoC tertentu).
- Pastikan semua pemanggilan `ffmpeg` dan `ffprobe` melewati `runtime.run_media(...)`.
- Jika `subtitle_opts` tidak diaktifkan (default APK Android), lewati `_burn_subtitles()` sepenuhnya (nol overhead audio WAV & libass).

#### [MODIFY] [manager.py](file:///home/fedorahansa/Documents/coding/ClipTool/core/manager.py)
- Dukung konfigurasi mobile baru (semua opsional, default tetap identik untuk desktop):
  - `video_resolution`: `"1080x1920"` (desktop) / `"720x1280"` (default awal APK; bisa dipilih user `"540x960"`, `"720x1280"`, `"1080x1920"`).
  - `video_preset`: `"veryfast"` (desktop) / `"ultrafast"` atau `"auto_mediacodec"` (Android).
  - `subtitles`: `True` (desktop) / dikunci `False` saat `runtime.is_android()` jika fitur subtitle dibundel nonaktif.
- Dukung `CLIPTOOL_DATA_DIR`, `CLIPTOOL_BUFFER_DIR`, `CLIPTOOL_CLIPS_DIR` agar cache segmen hidup di `cacheDir` privat sementara file klip diproses & dipindahkan ke Galeri (`MediaStore`).
- Tambahkan hook opsional `on_clip_saved(clip_meta: dict, path: Path)` agar Kotlin otomatis:
  1. Mem-publish MP4 ke **`MediaStore.Video.Media`** (`Movies/ClipTool`).
  2. Menyimpan `content_uri` & `display_path` (`Movies/ClipTool/<nama>.mp4`) ke entri `clip` di `state()["clips"]`.
  3. Mengirim **notifikasi Android**: *"Klip siap — ketuk untuk buka di Galeri"*.
- Persist daftar `clips` terbaru (metadata ringan di `clips_index.json`) agar saat APK dibuka kembali, daftar klip beserta tautan bukanya tetap tampil.

---

### 2. Proyek Android Standalone (`android/`)

Struktur proyek Gradle baru di dalam repositori:

```text
android/
├── build.gradle.kts
├── settings.gradle.kts
├── gradle.properties
├── app/
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/io/github/mahansa/cliptool/
│       │   ├── MainActivity.kt          # WebView + Share Intent + permission + toolbar
│       │   ├── ClipToolService.kt       # ForegroundService + WakeLock + notifikasi live
│       │   ├── PythonBridge.kt          # Chaquopy init + FFmpeg/FFprobe runner callback
│       │   ├── MediaStoreHelper.kt      # Simpan ke Movies/ClipTool + Intent buka file/folder
│       │   ├── DeviceSpecHelper.kt      # Deteksi RAM total/tersedia, versi Android, ABI
│       │   ├── YtDlpUpdater.kt          # Update pure-Python yt-dlp in-app + SHA-256
│       │   ├── LocalHttpServer.kt       # Server HTTP 127.0.0.1 ringan (SSE/polling + static/)
│       │   └── SettingsDialog.kt        # Picker resolusi & preset + spek min + dialog peringatan
│       └── res/
│           ├── layout/
│           ├── values/strings.xml       # Teks Bahasa Indonesia (warning & spek min)
│           └── drawable/
```

#### [NEW] [build.gradle.kts](file:///home/fedorahansa/Documents/coding/ClipTool/android/app/build.gradle.kts)
- `minSdk = 24` (Android 7.0+), `targetSdk = 35`, `compileSdk = 35`.
- Plugin `com.chaquo.python` (Python `3.11` atau `3.12` sesuai rilis Chaquopy stabil):
  - Bundel folder `core/` dan `static/` langsung ke dalam aset Python/app (`sourceSets`).
  - `pip { install "yt-dlp>=2026.10.26" }` — **hanya `yt-dlp` dan dependensi pure-Python-nya!** Tanpa `fastapi`, `pydantic-core`, `uvicorn`, `faster-whisper`, `av`, `numpy`.
- ABI split untuk menghasilkan APK ramping:
  - `arm64-v8a` (HP menengah–modern 64-bit)
  - `armeabi-v7a` (HP lawas 32-bit)
- Dependensi `ffmpeg-kit` fork **16KB page size (GPL)** (untuk `libx264` + `h264_mediacodec` + `aac` + filter `crop`/`scale`/`vstack`/`adelay`).

#### [NEW] [AndroidManifest.xml](file:///home/fedorahansa/Documents/coding/ClipTool/android/app/src/main/AndroidManifest.xml)
- Izin yang diperlukan (minimalis & sesuai versi Android):
  - `INTERNET`, `WAKE_LOCK`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC` / `FOREGROUND_SERVICE_MEDIA_PROCESSING`, `POST_NOTIFICATIONS` (Android 13+).
  - `WRITE_EXTERNAL_STORAGE` (hanya `maxSdkVersion="28"` untuk Android 7–9; Android 10+ memakai `MediaStore` tanpa izin storage!).
  - `READ_MEDIA_VIDEO` / `READ_EXTERNAL_STORAGE` (`maxSdkVersion="32"`) seperlunya untuk baca klip.
- `intent-filter` **`ACTION_SEND` (`text/plain`)** pada `MainActivity`: saat user menekan **Share → ClipTool** di aplikasi YouTube, URL otomatis terisi ke input stream!
- `networkSecurityConfig` hanya mengizinkan cleartext ke `127.0.0.1` / `localhost`.

#### [NEW] [ClipToolService.kt](file:///home/fedorahansa/Documents/coding/ClipTool/android/app/src/main/java/io/github/mahansa/cliptool/ClipToolService.kt)
- Menjalankan `PythonBridge` dan `LocalHttpServer` di dalam **Foreground Service** dengan notifikasi status real-time (mis. *"Memantau live — 12.4 msg/s • 2 klip tersimpan"*) + tombol aksi **Stop**.
- Memegang `PARTIAL_WAKE_LOCK` selama status `starting` / `live` / `vod` dan melepasnya otomatis saat `idle` / `done` / `error`.
- Menjaga proses tetap hidup saat layar mati atau user pindah ke aplikasi lain.

#### [NEW] [PythonBridge.kt](file:///home/fedorahansa/Documents/coding/ClipTool/android/app/src/main/java/io/github/mahansa/cliptool/PythonBridge.kt)
- Menginisialisasi Chaquopy (`AndroidPlatform`).
- Mendaftarkan callback Java/Kotlin ke `core.runtime.set_media_runner(...)` dan `core.runtime.set_async_media_starter(...)` yang meneruskan argumen FFmpeg/FFprobe ke `FFmpegKit` / `FFprobeKit`.
- Mendaftarkan callback `onClipSaved(metaJson, filePath)` ke `MediaStoreHelper.publishClip(...)` + notifikasi klik-untuk-buka.
- Mengekspos method tipis (`start(url)`, `stop()`, `saveRect(...)`, `saveConfig(...)`, `getState()`, `getPreviewBytes()`) untuk `LocalHttpServer` (tidak perlu Uvicorn/FastAPI!).

#### [NEW] [MediaStoreHelper.kt](file:///home/fedorahansa/Documents/coding/ClipTool/android/app/src/main/java/io/github/mahansa/cliptool/MediaStoreHelper.kt)
- **Android 10+ (API 29+)**:
  - Insert ke `MediaStore.Video.Media.EXTERNAL_CONTENT_URI` dengan `DISPLAY_NAME`, `MIME_TYPE = "video/mp4"`, `RELATIVE_PATH = "Movies/ClipTool"`, dan `IS_PENDING = 1`.
  - Stream salin bytes MP4 ke `OutputStream`, lalu update `IS_PENDING = 0`.
  - Hapus file sementara di `cacheDir` agar penyimpanan HP tidak penuh dua kali.
- **Android 7–9 (API 24–28)**:
  - Salin ke `Environment.getExternalStoragePublicDirectory(DIRECTORY_MOVIES)/ClipTool/`.
  - Panggil `MediaScannerConnection.scanFile(...)` agar langsung muncul di Galeri.
- **Aksi klik hasil klip**:
  - `openClip(context, contentUri)`: membuka video langsung di Galeri/pemutar default (`Intent.ACTION_VIEW`, `FLAG_GRANT_READ_URI_PERMISSION`).
  - `openClipsFolder(context, displayPath)`: membuka folder `Movies/ClipTool` melalui `DocumentsContract` URI (`content://com.android.externalstorage.documents/document/primary%3AMovies%2FClipTool`) atau `ACTION_VIEW` File Manager, dengan **fallback aman** ke aplikasi Galeri + dialog info path + tombol *Salin Path* bila File Manager perangkat tidak mendukung deep-link folder.

#### [NEW] [YtDlpUpdater.kt](file:///home/fedorahansa/Documents/coding/ClipTool/android/app/src/main/java/io/github/mahansa/cliptool/YtDlpUpdater.kt)
- Mengunduh rilis pure-Python `yt-dlp` terbaru (zipapp/wheel resmi dari GitHub/PyPI) ke `context.filesDir/ytdlp_override/` dan memverifikasi integritas checksum SHA-256 sebelum mengganti versi aktif.
- Menambahkan path override di urutan pertama `sys.path` Python (sebelum `import yt_dlp`) serta menyediakan tombol **Update yt-dlp** & **Reset ke bawaan APK** di dialog Pengaturan.

#### [NEW] [DeviceSpecHelper.kt](file:///home/fedorahansa/Documents/coding/ClipTool/android/app/src/main/java/io/github/mahansa/cliptool/DeviceSpecHelper.kt) & [SettingsDialog.kt](file:///home/fedorahansa/Documents/coding/ClipTool/android/app/src/main/java/io/github/mahansa/cliptool/SettingsDialog.kt)
- Membaca info perangkat: Total RAM (`ActivityManager.MemoryInfo.totalMem`), RAM tersedia, versi Android (`Build.VERSION.SDK_INT`), jumlah core CPU (`Runtime.getRuntime().availableProcessors()`), ABI (`Build.SUPPORTED_ABIS`).
- Menampilkan UI pemilihan:
  - **Resolusi Output** (dengan label spek minimum & badge status *"Cocok"* / *"Berat untuk HP ini"* / *"Di bawah spek minimum"*):
    - `540×960` — Ringan (min. RAM **3 GB**, Android 8+)
    - `720×1280` — Seimbang / Rekomendasi (min. RAM **4 GB**, Android 9+)
    - `1080×1920` — Tajam / Berat (min. RAM **6 GB+**, Android 10+)
  - **Encoder / Preset Kecepatan**:
    - `Otomatis (MediaCodec → x264)` (min. RAM **3 GB**, cepat & hemat baterai jika didukung SoC)
    - `x264 Ultrafast` (min. RAM **3 GB**, stabil di semua HP lawas, ukuran file lebih besar)
    - `x264 Veryfast` (min. RAM **4 GB+**, kualitas lebih seimbang)
    - `x264 Faster` (min. RAM **6 GB+**, paling berat & rawan panas)
  - **Subtitle**: Tampil nonaktif (read-only) dengan keterangan *"Subtitle dinonaktifkan di versi Android agar pemotongan klip cepat, ringan, dan hemat RAM."*
- **Dialog Peringatan Wajib sebelum menerapkan perubahan**:
  - Setiap kali user memilih opsi **lebih tinggi/berat** (atau yang melebihi RAM/versi Android perangkat), munculkan dialog konfirmasi yang menampilkan:
    - Spek HP Anda saat ini (RAM & Android) vs. spek minimum pilihan.
    - Dampak yang mungkin terjadi (render lebih lambat, HP cepat panas, baterai lebih boros, atau risiko gagal *Out-of-Memory* pada HP lawas).
    - Tombol **Batal** dan **Saya mengerti, gunakan pilihan ini**.

#### [NEW] [LocalHttpServer.kt](file:///home/fedorahansa/Documents/coding/ClipTool/android/app/src/main/java/io/github/mahansa/cliptool/LocalHttpServer.kt)
- Server HTTP lokal ultra-ringan (hanya mengikat `127.0.0.1` pada port acak/8765) untuk menyajikan aset `static/` dan meneruskan `/api/state`, `/api/events` (SSE), `/api/start`, `/api/stop`, `/api/rect`, `/api/config`, `/api/preview`, `/api/open-clip`, `/api/open-folder`, `/api/device-spec` ke `PythonBridge` & `MediaStoreHelper`.

---

### 3. Penyesuaian UI Dashboard (`static/`) untuk Pengalaman Mobile APK

#### [MODIFY] [index.html](file:///home/fedorahansa/Documents/coding/ClipTool/static/index.html)
- Tambahkan tombol **Video Settings** (membuka pengaturan resolusi/preset + info spek minimum) & tombol **Buka Folder Klip** di header/bagian Clips.
- Pada mode Android (terdeteksi via flag `android: true` dari `/api/state`), sembunyikan fieldset Subtitle (atau tampilkan keterangan ringkas bahwa subtitle dinonaktifkan di Android agar fokus potong klip cepat).

#### [MODIFY] [style.css](file:///home/fedorahansa/Documents/coding/ClipTool/static/style.css)
- Rapikan tata letak layar sempit (`@media (max-width: 520px)`): padding header/card, input URL lebar penuh, tombol aksi klip yang mudah ditekan jari (`min-height: 40px`).
- Style badge spek minimum (`Cocok` hijau, `Berat` kuning, `Di bawah spek` merah).

#### [MODIFY] [app.js](file:///home/fedorahansa/Documents/coding/ClipTool/static/app.js)
- Perbesar hit-target handle drag crop secara otomatis untuk layar sentuh (`matchMedia("(pointer: coarse)")` → `22px` alih-alih `10px`).
- Pada setiap kartu klip yang sudah selesai:
  - Di mode Android: klik kartu/tombol **Putar di Galeri** memanggil `POST /api/open-clip` (langsung membuka file via `MediaStore`), dan tombol **Buka lokasi** memanggil `POST /api/open-folder` (langsung mengarahkan ke folder `Movies/ClipTool`).
  - Di desktop: tetap memakai `<video controls>` seperti biasa.

---

### 4. GitHub Actions Build APK Otomatis

#### [NEW] [android-apk.yml](file:///home/fedorahansa/Documents/coding/ClipTool/.github/workflows/android-apk.yml)
- Trigger: `workflow_dispatch` (manual) dan tag `v*` (terintegrasi dengan rilis ClipTool).
- Runner: `ubuntu-latest` dengan `actions/setup-java@v4` (Temurin JDK 17), Android SDK (API 35), caching Gradle & Chaquopy wheel.
- Menjalankan `./gradlew assembleRelease` (jika secrets keystore tersedia) atau `./gradlew assembleDebug` (untuk pengujian awal).
- Mengunggah artefak `ClipTool-android-arm64-v8a.apk` (dan opsional `ClipTool-android-armeabi-v7a.apk`).

---

### 5. Pengujian Unit & Validasi

#### [NEW] [test_runtime.py](file:///home/fedorahansa/Documents/coding/ClipTool/tests/test_runtime.py)
- Uji registrasi custom media runner di `core/runtime.py` (memastikan `clipper.py` dan `recorder.py` memanggil runner kustom tanpa subprocess langsung saat terdaftar).
- Uji `core/clipper.py` dapat di-import & dijalankan dengan subtitle OFF tanpa error meskipun `numpy`/`faster_whisper` tidak terpasang.

#### [MODIFY] [test_clipper.py](file:///home/fedorahansa/Documents/coding/ClipTool/tests/test_clipper.py)
- Uji `build_filter()` untuk semua profil resolusi (`540x960`, `720x1280`, `1080x1920`) dan verifikasi dimensi `face_h`/`game_h` selalu bilangan genap.

#### [MODIFY] [test_manager.py](file:///home/fedorahansa/Documents/coding/ClipTool/tests/test_manager.py)
- Uji callback `on_clip_saved`, penyimpanan `clips_index.json`, override `CLIPTOOL_DATA_DIR`/`CLIPTOOL_CLIPS_DIR`/`CLIPTOOL_BUFFER_DIR`, dan validasi opsi `video_resolution`/`video_preset`.

---

## Verification Plan

### Automated Tests
1. **Desktop regression & core portability tests** (di workspace ini):
   ```bash
   pytest -q
   pytest tests/test_runtime.py tests/test_clipper.py tests/test_manager.py tests/test_recorder.py tests/test_chat.py -v
   ```
2. **Android APK Build & Unit Tests** (di GitHub Actions `.github/workflows/android-apk.yml`):
   ```bash
   cd android && ./gradlew testDebugUnitTest assembleDebug
   ```
   (Mencakup unit test Kotlin untuk `DeviceSpecHelper` logika peringatan spek minimum & `MediaStoreHelper` URI/fallback).

### Manual Verification (di Handphone Android Asli)
1. **Instalasi APK 1 klik**: Pasang `.apk` hasil CI di HP target (uji minimal 1 HP lawas/menengah Android 9–12 & 1 HP Android 14/15+ jika tersedia).
2. **Pengaturan resolusi & dialog peringatan**: Buka Pengaturan, cek info spek HP yang terdeteksi, pilih `1080x1920` atau `x264 Faster` di HP RAM 4 GB → pastikan **spek minimum tampil jelas** dan **dialog peringatan muncul sebelum disimpan**.
3. **Share Intent YouTube**: Buka live/replay di app YouTube → **Share → ClipTool** → pastikan URL otomatis masuk.
4. **Pemotongan klip & Galeri**: Jalankan mode Replay lalu Live → pastikan klip dipotong tanpa subtitle, tersimpan di **Galeri → Movies → ClipTool**, file sementara di `cacheDir` terhapus.
5. **Klik klip & Buka lokasi**: Ketuk kartu klip dan notifikasi selesai → pastikan langsung membuka video di Galeri; ketuk **Buka lokasi** → pastikan diarahkan ke folder `Movies/ClipTool` (atau menampilkan fallback Galeri + salin path bila File Manager bawaan menolak deep-link).
6. **Stabilitas Background**: Saat mode Live berjalan, matikan layar HP 5–10 menit → pastikan `ClipToolService` (Foreground Service + notifikasi) tetap hidup dan merekam segmen tanpa dimatikan OS.
7. **Regresi Desktop**: Pastikan `pytest -q` tetap hijau dan perilaku Windows/Linux (termasuk subtitle multilingual `faster-whisper`) tidak berubah.
