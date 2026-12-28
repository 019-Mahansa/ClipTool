# Laporan Implementasi ClipTool Android Standalone

Tanggal: 28 Desember 2026
Referensi rencana: `development/plan/android_local_plan.md`

Laporan ini merangkum seluruh pekerjaan yang sudah diselesaikan untuk mengimplementasikan ClipTool Android Standalone (APK) berdasarkan rencana `android_local_plan.md`. Implementasi mencakup adaptasi core Python, proyek Android Gradle/Kotlin baru, penyesuaian UI mobile, workflow CI, serta pengujian dan build lokal.

---

## Status Ringkas

| Area | Status |
|---|---|
| Adaptasi core Python (portable desktop + Android) | Selesai |
| Proyek Android (`android/`, Kotlin + Chaquopy + FFmpegKit) | Selesai |
| UI mobile (`static/`) | Selesai |
| Workflow CI GitHub Actions | Selesai |
| Test Python (desktop + Android API) | Selesai — **82 passed** |
| Test unit Kotlin | Selesai — **18 passed** |
| Build lokal APK debug & release (2 ABI) | Selesai — **BUILD SUCCESSFUL** |
| Verifikasi artefak APK (manifest, aset, 16KB alignment, signature) | Selesai |
| Pengujian manual di perangkat Android fisik | Belum (butuh HP/emulator) |

---

## 1. Ringkasan Fitur yang Diimplementasikan

- **APK Android standalone 100% lokal** tanpa PC, Termux, atau cloud.
- `applicationId`: `io.github.mahansa.cliptool`, `minSdk 24`, `targetSdk 35`, `compileSdk 35`, versi `1.0.0`.
- Dua APK terpisah per ABI: `arm64-v8a` dan `armeabi-v7a`.
- UI WebView memakai ulang aset `static/` yang sama dengan desktop.
- Core Python dijalankan in-process via **Chaquopy 17.2.0 (Python 3.11)**; hanya dependensi pip `yt-dlp` (pure Python). Tanpa FastAPI/Pydantic/Uvicorn/faster-whisper/av/numpy di APK.
- Media processing via **FFmpegKit 16KB GPL fork** (`io.github.jamaismagic.ffmpeg:ffmpeg-kit-main-full-gpl-16kb:6.1.4`, package `com.arthenica.ffmpegkit`) dengan dukungan `h264_mediacodec` + `libx264` + AAC.
- **Foreground Service** (`ClipToolService`) dengan wake lock, notifikasi status live, aksi Stop, dan penanganan timeout Android 14/15.
- Klip otomatis tersimpan ke Galeri **`Movies/ClipTool`** via MediaStore (API 29+) atau MediaScanner (API 24–28), dengan notifikasi dan aksi buka video/folder.
- **Share Intent** `ACTION_SEND` (`text/plain`) dan `ACTION_VIEW` YouTube otomatis mengisi input URL.
- **Video settings** native: pilihan resolusi & preset encoder dengan label spek minimum, status kecocokan perangkat, dan dialog peringatan wajib sebelum menerapkan opsi berat.
- **Update yt-dlp in-app** + Reset ke bawaan APK (verifikasi SHA-256, override di `filesDir/ytdlp_override/`).
- Subtitle **dinonaktifkan/dikunci OFF** di Android; kode subtitle multilingual desktop tidak diubah.
- Perubahan core **100% backwards-compatible** dengan desktop dan seluruh test lama tetap hijau.

---

## 2. Perubahan Core Python

### [`core/runtime.py`](../core/runtime.py) (baru)
- Deteksi runtime Android: `is_android()`, `use_inprocess_ytdlp()`.
- Registrasi callback media runner & async process starter dari Kotlin (`configure_android`, `set_media_runner`, `set_async_media_starter`, `set_media_callback`).
- `MediaResult`, `run_media(args, cwd, timeout)` — di desktop memakai `subprocess.run`, di Android memanggil callback Kotlin.
- `start_media_process(...)` dan `_BridgeProcess` wrapper (`poll`, `wait`, `terminate`, `kill`, `alive`) dengan semantik `subprocess.TimeoutExpired` saat timeout.
- Fallback ke subprocess standar bila callback belum didaftarkan.

### [`core/android_api.py`](../core/android_api.py) (baru)
- Jembatan JSON antara Kotlin `PythonBridge` dan `core/manager.py`.
- Inisialisasi `Manager` dengan direktori data/buffer/clips Android (`CLIPTOOL_DATA_DIR`, `CLIPTOOL_BUFFER_DIR`, `CLIPTOOL_CLIPS_DIR`).
- Metode: `state()`, `start(url)`, `stop()`, `save_rect(json)`, `save_config(json)`, `preview(file)`, `open_clip(json)`, `open_folder(json)`, `update_ytdlp()`, `reset_ytdlp()`, `ytdlp_version()`, `device_spec()`.
- Preview JPEG base64 via FFmpegKit frame grab atau thumbnail.
- Hook `_on_clip_saved`: memanggil `publishClip` Kotlin, menolak hasil `{ok: false}` dengan log, dan menggabungkan metadata `content_uri`/`display_path` ke entri klip.
- Aktivasi override yt-dlp: menyisipkan `filesDir/ytdlp_override` di depan `sys.path`, purge `sys.modules["yt_dlp*"]`.

### [`core/subtitles.py`](../core/subtitles.py)
- `numpy` di-import secara lazy di dalam `_load_wav()` sehingga `core/clipper.py` dapat diimpor tanpa numpy/faster-whisper.
- Logika transkripsi multilingual desktop tidak berubah.

### [`core/clipper.py`](../core/clipper.py)
- `VIDEO_PROFILES`:
  - `540x960` — "540p Ringan (HP lawas)" (RAM 3 GB, Android 8)
  - `720x1280` — "720p Seimbang (Rekomendasi)" (RAM 4 GB, Android 9)
  - `1080x1920` — "1080p Tajam (Berat)" (RAM 6 GB, Android 10)
- `ENCODER_PRESETS`: `auto_mediacodec`, `ultrafast`, `veryfast`, `faster` beserta spek minimum.
- Helper `profile_size`, `split_heights` (selalu genap untuk YUV420p), `render_opts`.
- Kandidat encoder `h264_mediacodec` hanya di Android untuk preset `auto_mediacodec`, dengan fallback otomatis ke `libx264`.
- Semua pemanggilan ffmpeg/ffprobe melalui `runtime.run_media`; opsi preset x264 diteruskan.
- Subtitle dilewati sepenuhnya saat nonaktif (Android).

### [`core/recorder.py`](../core/recorder.py)
- Jalur `yt_dlp.YoutubeDL` in-process untuk `resolve`, `_stream_urls`, dan `download_section` (`download_range_func`) di desktop/in-process.
- Perekaman live memakai `runtime.start_media_process`.
- Jalur Android `_download_section_android`: resolve stream via `extract_info(download=False)` lalu potong/encode lewat `runtime.run_media` (FFmpegKit), karena jalur `download_ranges` yt-dlp memanggil binary `ffmpeg` eksternal yang tidak tersedia di APK.
- Jalur desktop/subprocess lama tetap dipertahankan.

### [`core/chat.py`](../core/chat.py)
- Jalur in-process threaded untuk `download_chat` dan `ChatWatcher` dengan opsi `skip_download`, `writesubtitles`, `subtitleslangs=["live_chat"]`.
- Pembatalan melalui progress hook dan logger hook (`_FileLogger` memeriksa `stop_event`/`_cancel` sebelum menulis log), sehingga worker yt-dlp berhenti cepat saat dibatalkan.
- Setiap unduhan/watcher in-process memakai direktori kerja privat (`.chat-vod-*` / `.chat-watch-*`) di dalam `outdir` dan dibersihkan di `finally`; worker daemon yang masih menyelesaikan request setelah pembatalan tidak dapat menimpa file `chat.live_chat.json(.part)` milik job baru. Parser lama tetap dipakai untuk membaca file di direktori kerja tersebut.
- Jalur desktop tetap memakai subprocess `python -m yt_dlp` dengan file di `outdir` seperti sebelumnya.

### [`core/manager.py`](../core/manager.py)
- Dukungan env `CLIPTOOL_DATA_DIR`, `CLIPTOOL_BUFFER_DIR`, `CLIPTOOL_CLIPS_DIR`.
- Default platform: Android memakai `720x1280` + `auto_mediacodec` + subtitle OFF; desktop tetap default lama (`1080x1920`, `veryfast`, subtitle aktif).
- Validasi konfigurasi `video_resolution` dan `video_preset`; subtitle dikunci OFF di Android.
- Field `android`, `video_resolution`, `video_preset`, `video_profiles`, `encoder_presets`, `clips`, `logs`, `device_spec` pada `state()`.
- Hook `on_clip_saved` dan persistensi metadata klip ke `clips_index.json` (termasuk `content_uri`/`display_path` sehingga daftar klip tetap bisa dibuka setelah app di-restart).
- Penerusan `render_opts` (resolusi + preset) saat render.

---

## 3. Proyek Android (`android/`)

### Konfigurasi Gradle
- [`android/build.gradle.kts`](../android/build.gradle.kts): plugin AGP `8.7.3`, Kotlin `2.0.21`, Chaquopy `17.2.0`, plus task agregat `testDebugUnitTest`, `assembleDebug`, `assembleRelease` yang bergantung pada kedua flavor.
- [`android/app/build.gradle.kts`](../android/app/build.gradle.kts):
  - `compileSdk 35`, `minSdk 24`, `targetSdk 35`, `versionCode 1`, `versionName "1.0.0"`.
  - **Product flavors** `arm64` (`arm64-v8a`) dan `armv7` (`armeabi-v7a`) dengan `ndk.abiFilters` per flavor (menggantikan `splits.abi`, karena Chaquopy mewajibkan `ndk.abiFilters` dan AGP melarang kombinasi keduanya).
  - Chaquopy Python `3.11`, pip hanya `yt-dlp>=2026.10.26`; path Python build dapat diatur lewat `CLIPTOOL_BUILD_PYTHON` / `-PbuildPython`.
  - Task `stagePythonCore` (Sync) menyalin `core/*.py` ke `build/python-src/core`; semua task yang namanya mengandung `Python` bergantung padanya.
  - Aset `static/` langsung dijadikan assets APK.
  - Signing release dari env `CLIPTOOL_KEYSTORE_PATH`/`CLIPTOOL_KEYSTORE_PASSWORD`/`CLIPTOOL_KEY_ALIAS`/`CLIPTOOL_KEY_PASSWORD`, fallback debug signing untuk pengujian.
  - Dependensi: `androidx.core:core-ktx:1.15.0` dan `ffmpeg-kit-main-full-gpl-16kb:6.1.4`.
- [`android/settings.gradle.kts`](../android/settings.gradle.kts), [`android/gradle.properties`](../android/gradle.properties) (`org.gradle.parallel=false` untuk menghindari error lock Kotlin compile), Gradle wrapper 8.9, `.gitignore`.

### Source Kotlin (`android/app/src/main/java/io/github/mahansa/cliptool/`)
| File | Peran |
|---|---|
| `MainActivity.kt` | Shell WebView fullscreen dengan inset system bar + IME, background gelap, runtime permission (notifikasi API 33+, storage API ≤28), Share/VIEW intent URL extractor, JS interface `ClipToolAndroid.openSettings()`, dialog fallback path folder + Copy path. |
| `ClipToolService.kt` | Foreground service (`dataSync|mediaProcessing`), inisialisasi PythonBridge + LocalHttpServer di background thread, polling state 1 detik untuk notifikasi & aksi Stop, `PARTIAL_WAKE_LOCK` saat aktif, `START_STICKY`, `onTaskRemoved`, `onTimeout` Android 14/15. |
| `PythonBridge.kt` | Inisialisasi Chaquopy, jembatan JSON ke `core.android_api`, implementasi `runMedia` (FFmpegKit/FFprobeKit async + CountDownLatch), `startProcess` (`FFmpegKit.executeWithArgumentsAsync` + `LogCallback` ke file log), `publishClip`/`openClip`/`openClipsFolder`, rewriting argumen relatif karena FFmpegKit tidak punya cwd. Method baca/kontrol disinkronkan kecuali `getPreview`. |
| `LocalHttpServer.kt` | HTTP server `127.0.0.1` port 8765 (fallback port acak), thread-per-connection, SSE `/api/events`, route `/`, `/static/*`, `/clips/{name}` (dengan validasi canonical path), `/api/state`, `/api/start`, `/api/stop`, `/api/rect`, `/api/config`, `/api/preview`, `/api/open-clip`, `/api/open-folder`, `/api/device-spec`. |
| `MediaStoreHelper.kt` | Publishing ke `Movies/ClipTool`: API 29+ MediaStore + `IS_PENDING` + query nama final; API 24–28 public Movies + MediaScanner + FileProvider; hapus file sementara; notifikasi klip; buka klip via `ACTION_VIEW`; buka folder via DocumentsContract dengan fallback Galeri/dialog; salin path ke clipboard. |
| `DeviceSpecHelper.kt` | Deteksi total RAM, RAM tersedia, versi Android, core CPU, ABI; status kecocokan (`COCOK` / `BERAT` / `DI_BAWAH_SPEK`); aturan dialog peringatan; teks persyaratan sistem PC & Android. |
| `SettingsDialog.kt` | Dialog pengaturan native: spinner resolusi & preset, badge status, info spek HP, catatan subtitle terkunci, link persyaratan sistem (PC di atas, Android di bawah), dialog peringatan wajib (Batal / "Saya mengerti, gunakan pilihan ini"), tombol Update yt-dlp & Reset ke bawaan APK. |
| `YtDlpUpdater.kt` | Unduh wheel pure-Python yt-dlp terbaru, verifikasi SHA-256, ekstrak ke `filesDir/ytdlp_override/`, reset/hapus override, baca versi aktif. |

### Resource & Manifest
- `AndroidManifest.xml`: izin `INTERNET`, `WAKE_LOCK`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`, `FOREGROUND_SERVICE_MEDIA_PROCESSING`, `POST_NOTIFICATIONS`, `WRITE_EXTERNAL_STORAGE` (maxSdk 28), `READ_EXTERNAL_STORAGE` (maxSdk 32), `READ_MEDIA_VIDEO`; intent filter launcher, `ACTION_SEND` text/plain, `ACTION_VIEW` YouTube (https + youtu.be); service foreground; FileProvider.
- `res/xml/network_security_config.xml`: cleartext hanya untuk `127.0.0.1` dan `localhost`.
- `res/xml/file_paths.xml`, layout `activity_main.xml`, `dialog_settings.xml`, drawable `bg_note.xml`, `ic_stat_cliptool.xml`, mipmap launcher (mdpi–xxxhdpi), `values/colors.xml`, `strings.xml`, `themes.xml` (tema gelap, teks Indonesia).
- `proguard-rules.pro` tersedia.

---

## 4. Penyesuaian UI Mobile (`static/`)

- [`static/index.html`](../static/index.html):
  - Tombol **Video Settings** dan **Buka Folder Klip**.
  - Dashboard mendukung bahasa English (default) dan Indonesia melalui tombol EN/ID di navbar; pilihan aktif berlatar hijau dan preferensi tersimpan.
  - Teks UI, panduan, status, preset, dan persyaratan sistem diterjemahkan; tautan persyaratan tetap menampilkan PC lebih dulu lalu Android.
  - Pengaturan native Android, badge, peringatan, updater yt-dlp, serta dialog lokasi klip mengikuti bahasa terpilih. Tombol Simpan memiliki link persyaratan tepat di bawahnya.
  - Cache-busting `i18n.js?v=2`, `app.js?v=16`, dan `style.css?v=8`.
- [`static/app.js`](../static/app.js):
  - Mode Android dari flag `android: true` di `/api/state`.
  - Kartu klip Android: klik kartu / tombol Putar memanggil `POST /api/open-clip`; tombol **Buka lokasi** memanggil `POST /api/open-folder`; tampilan kartu tanpa elemen `<video>` (thumbnail + play icon + caption).
  - Penanganan `window.setSharedUrl` + fallback `window.__clipToolSharedUrl` untuk Share Intent.
  - Hit-target drag crop lebih besar untuk layar sentuh (`pointer: coarse`).
  - Sinkronisasi pengaturan video (HTML dialog desktop → `/api/config`; Android → `ClipToolAndroid.openSettings()`).
- [`static/style.css`](../static/style.css):
  - Layout responsif layar sempit (`@media (max-width: 520px)`), tombol ber-hit-target besar.
  - Style kartu klip Android, badge status (`Cocok` hijau, `Berat` kuning, `Di bawah spek` merah), dialog settings mobile.

---

## 5. Workflow CI

[`.github/workflows/android-apk.yml`](../.github/workflows/android-apk.yml):
- Trigger `workflow_dispatch` dan `workflow_call` (dipanggil dari [`release.yml`](../.github/workflows/release.yml) saat tag `v*`).
- Runner `ubuntu-latest`.
- Setup JDK 17 Temurin, Python 3.11, Android SDK (`android-actions/setup-android@v3` dengan `packages: platform-tools` agar tidak meminta paket `tools` yang sudah dihapus) + `platforms;android-35`, `build-tools;35.0.0`, `platform-tools`.
- Cache Gradle (`~/.gradle/caches`, `~/.gradle/wrapper`) dan pip (`~/.cache/pip`).
- Build **release** jika `CLIPTOOL_KEYSTORE_BASE64` tersedia (validasi password/alias/base64-decode ke file sementara, set `CLIPTOOL_KEYSTORE_PATH`), selain itu build **debug**.
- Selalu menjalankan `./gradlew testDebugUnitTest` lalu `assembleRelease`/`assembleDebug`.
- Menyalin output flavor menjadi `ClipTool-android-arm64-v8a.apk` dan `ClipTool-android-armeabi-v7a.apk`, lalu upload sebagai artefak.

[`.github/workflows/release.yml`](../.github/workflows/release.yml):
- Job `android` memanggil `android-apk.yml` sehingga satu tag `v*` membangun Windows, Linux, dan kedua APK sekaligus.
- Job `release` mengunggah ke GitHub Release: `ClipTool-windows-x64.zip`, `ClipTool-linux-x64.tar.gz`, `ClipTool-android-arm64-v8a.apk`, `ClipTool-android-armeabi-v7a.apk`, `install.sh`, dan `SHA256SUMS` (mencakup keempat build + installer).
- [`packaging/build.py`](../packaging/build.py) memakai alias rolling `latest` BtbN FFmpeg Builds (`ffmpeg-n8.1-latest-*`) karena tag autobuild lama dihapus upstream; checksum tetap diverifikasi dari `latest/checksums.sha256`.

---

## 6. Pengujian

### Test Python
- Total: **82 passed** (`pytest -q`).
- Baru:
  - `tests/test_runtime.py`: registrasi custom media runner, perilaku `_BridgeProcess.wait` timeout/exit code, jalur Android `download_section` via FFmpegKit runner, in-process yt-dlp, subtitle skip, pembatalan unduhan chat + pembersihan direktori kerja, dll.
  - `tests/test_android_api.py`: alur bridge JSON (init direktori, state, validasi start/rect/config, subtitle lock, publish clip + merge metadata, kegagalan publish tercatat di log, open clip/folder, persistensi `clips_index.json` setelah restart).
- Diperluas:
  - `tests/test_chat.py`: logger hook berhenti saat dibatalkan, `ChatWatcher` in-process memakai direktori kerja privat dan membersihkannya.
  - `tests/test_clipper.py`: `build_filter()` / dimensi genap untuk semua profil resolusi, preset encoder, opsi render.
  - `tests/test_manager.py`: `on_clip_saved`, `clips_index.json`, override env dirs, validasi resolusi/preset, perilaku Android.
- Test lama (`test_detector`, `test_recorder`, `test_render`, `test_subtitles`) tetap lulus tanpa perubahan perilaku desktop.

### Test unit Kotlin (`android/app/src/test/...`)
Total **18 test**, semua lulus:
- `DeviceSpecHelperTest` (8): pemetaan RAM/versi Android, status `COCOK`/`BERAT`/`DI_BAWAH_SPEK`, aturan peringatan, urutan persyaratan sistem PC di atas Android, teks bilingual EN/ID.
- `FfmpegRunnerArgsTest` (3): stripping executable, rewriting path relatif (input, segment list, opsi ber-value), opsi `VALUE_OPTIONS`.
- `MediaStoreHelperTest` (5): URI dokumen folder (encoding path), helper path/fallback, dll.
- `YtDlpUpdaterTest` (2): normalisasi nama file wheel, format digest SHA-256.

### Validasi lain
- `node --check static/app.js` OK.
- `git diff --check` bersih.

---

## 7. Hasil Build Lokal & Verifikasi APK

Build menggunakan Gradle wrapper 8.9 + JDK 17 + Android SDK 35 + Python 3.11 lokal. Perintah yang berhasil:
```bash
cd android
export JAVA_HOME=$HOME/.cache/cliptool-android-setup/jdk17
export ANDROID_HOME=$HOME/.cache/cliptool-android-setup/sdk
export PATH=$JAVA_HOME/bin:$PATH
export CLIPTOOL_BUILD_PYTHON=$HOME/.local/share/uv/python/cpython-3.11-linux-x86_64-gnu/bin/python3.11
./gradlew testDebugUnitTest assembleDebug --no-daemon
# dan assembleRelease (tanpa keystore release -> debug-signed)
```

### Output APK
| ABI | Debug | Release |
|---|---|---|
| `arm64-v8a` | `android/app/build/outputs/apk/arm64/debug/app-arm64-debug.apk` (~70 MB) | `android/app/build/outputs/apk/arm64/release/app-arm64-release.apk` (~69 MB) |
| `armeabi-v7a` | `android/app/build/outputs/apk/armv7/debug/app-armv7-debug.apk` (~65 MB) | `android/app/build/outputs/apk/armv7/release/app-armv7-release.apk` (~65 MB) |

### Verifikasi artefak (keempat APK)
- `aapt2 dump badging`: `package name='io.github.mahansa.cliptool'`, `versionCode='1'`, `versionName='1.0.0'`, `minSdkVersion 24`, `targetSdkVersion 35`, `compileSdkVersion 35`; izin sesuai manifest.
- `zipalign -c -P 16 -v 4`: **OK** (selaras 16KB page size); native lib LOAD align `0x4000`.
- `apksigner verify`: signature v2 valid (debug/release debug-signed).
- Tiap APK hanya memuat native lib ABI tunggal (`arm64-v8a` atau `armeabi-v7a`).
- Aset `assets/index.html`, `app.js` (`?v=12`), `style.css`, `favicon.svg` ada di root assets.
- `assets/chaquopy/app.imy` berisi `core/*.pyc` termasuk `android_api.pyc`; `requirements-common.imy` berisi `yt_dlp` (1071 file).
- `libavcodec.so` memuat `h264_mediacodec` dan `libx264`.

---

## 8. Keputusan Desain / Deviasi dari Plan

1. **Product flavors, bukan `splits.abi`** — Chaquopy 17.2.0 mewajibkan `ndk.abiFilters`; AGP melarang `ndk.abiFilters` digabung dengan `splits.abi`. Flavor `arm64`/`armv7` menghasilkan APK per ABI dengan nama output standar, dan task agregat di root project menjaga perintah `testDebugUnitTest`/`assembleDebug`/`assembleRelease` tetap sama seperti plan.
2. **`download_section` Android via FFmpegKit** — jalur `yt-dlp` `download_ranges` memanggil binary `ffmpeg` eksternal yang tidak ada di APK, sehingga di Android URL stream di-resolve via `extract_info(download=False)` lalu dipotong dengan `runtime.run_media`. Desktop tetap memakai `download_ranges`.
3. **Rewriting argumen FFmpegKit** — FFmpegKit tidak mendukung `cwd`, sehingga argumen path relatif (input, `-segment_list`, positional output, opsi ber-value seperti `-ss`, `-headers`, `-user_agent`, `-cookies`, `-bsf:a`, `-protocol_whitelist`, `-muxdelay`, `-muxpreload`, dll) di-resolve terhadap `cwd` di `PythonBridge.FfmpegRunner.resolveArgs`.
4. **`org.gradle.parallel=false`** — build paralel memicu error Kotlin compile `Current thread does not hold the state lock for root project 'ClipTool'`.
5. **`/clips/{name}` hardening** — validasi nama file + `canonicalFile` harus berada langsung di bawah direktori clips (`parentFile == clipsRoot`) untuk mencegah path traversal.
6. **MediaStore duplicate naming** — setelah publish, `DISPLAY_NAME` aktual di-query ulang agar `display_path` akurat bila MediaStore mengganti nama duplikat (mis. `clip (1).mp4`).
7. **Service timeout API 34/35** — override `onTimeout` untuk menghentikan monitor dengan rapi alih-alih terkena ANR foreground-service.
8. **Signing release fallback** — bila env keystore release tidak diset, build release ditandatangani debug key agar tetap bisa dipasang untuk pengujian.
9. **Isolasi file chat in-process** — `ChatWatcher` dan `download_chat` in-process menulis `chat.live_chat.json`/`.part` di direktori kerja privat di dalam `outdir` (bukan langsung di root `outdir`) agar worker daemon yang tertunda setelah stop tidak menimpa job baru; parser dan alur desktop tidak berubah.

---

## 9. Yang Belum Diverifikasi (Butuh Perangkat Android Fisik)

Sesuai bagian *Manual Verification* di plan, hal berikut belum bisa dijalankan di lingkungan ini:
1. Instalasi APK 1 klik di HP Android 7–9 dan Android 14/15+.
2. Dialog pengaturan resolusi/preset + peringatan spek minimum pada perangkat nyata.
3. Share Intent dari aplikasi YouTube → URL terisi otomatis.
4. Pemotongan klip live/replay nyata, hasil tersimpan di Galeri `Movies/ClipTool`, file sementara terhapus.
5. Klik kartu klip/notifikasi membuka video; tombol "Buka lokasi" deep-link folder atau fallback dialog + Salin path.
6. Stabilitas background (layar mati 5–10 menit) dengan foreground service + wake lock.
7. Update yt-dlp in-app dari perangkat (unduh, verifikasi SHA-256, aktivasi override) dan Reset.

---

## 10. Daftar File yang Ditambah / Diubah

### Baru
- `core/runtime.py`
- `core/android_api.py`
- `tests/test_runtime.py`
- `tests/test_android_api.py`
- `.github/workflows/android-apk.yml`
- `android/` (proyek Gradle lengkap: `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, `gradlew`, `gradlew.bat`, `gradle/wrapper/*`, `.gitignore`, `app/build.gradle.kts`, `app/proguard-rules.pro`, `app/src/main/AndroidManifest.xml`, 8 file Kotlin, resource layout/drawable/mipmap/values/xml, 4 file test Kotlin)

### Diubah
- `core/clipper.py`
- `core/recorder.py`
- `core/chat.py`
- `core/manager.py`
- `core/subtitles.py`
- `static/index.html`
- `static/app.js`
- `static/style.css`
- `tests/test_chat.py`
- `tests/test_clipper.py`
- `tests/test_manager.py`

> Catatan: file untracked pra-eksisting (`.python-version`, `pyproject.toml`, `uv.lock`, `src/`, `development/plan/`) bukan bagian dari perubahan aplikasi ini. Semua perubahan implementasi Android masih belum di-commit.
