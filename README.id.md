# ClipTool

**Bahasa Indonesia** | [English](README.md)

![Banner ClipTool](assets/banner.webp)

**Momen terbaik live, terpotong otomatis.**

ClipTool memantau live chat YouTube, mendeteksi lonjakan, lalu merender klip
vertikal 9:16 dengan facecam di atas, gameplay di bawah, dan subtitle yang sudah
dibakar ke dalam video. Semua proses jalan lokal. Tanpa tim editor, tanpa upload
ke cloud.

## Download

### Windows

[Download ClipTool untuk Windows](https://github.com/019-Mahansa/ClipTool/releases/latest/download/ClipTool-windows-x64.zip)
(Windows 10/11, x64, portable `.zip`)

1. Ekstrak zip ke folder yang bisa ditulis, misalnya Downloads.
2. Buka folder `ClipTool`, lalu jalankan `run.bat`.
3. Dashboard terbuka di `http://127.0.0.1:8765`.

Windows SmartScreen bisa memberi peringatan karena build belum ditandatangani.
Pilih **More info**, lalu **Run anyway**.

### Linux

```bash
curl -fsSL https://github.com/019-Mahansa/ClipTool/releases/latest/download/install.sh | bash
cliptool
```

- Tanpa sudo.
- Terpasang di `~/.local/share/cliptool` dan membuat perintah `cliptool`.
- Butuh glibc 2.28+ (Ubuntu 20.04, Debian 11, atau lebih baru).
- Update tidak menghapus `config.json`, `channels.json`, dan folder `clips/`.

Atau unduh arsipnya manual:
[ClipTool-linux-x64.tar.gz](https://github.com/019-Mahansa/ClipTool/releases/latest/download/ClipTool-linux-x64.tar.gz).

### Bundle portable

Setiap rilis membawa Python dan ffmpeg. Kamu tidak perlu install Python, ffmpeg,
atau runtime lain. Lihat
[semua rilis](https://github.com/019-Mahansa/ClipTool/releases/latest) untuk
daftar aset dan `SHA256SUMS`.

## Fitur

- **Deteksi lonjakan chat.** Live chat jadi sensor momen. ClipTool membandingkan
  laju chat dengan baseline dan memotong saat percakapan meledak.
- **Vertikal 9:16.** Facecam di atas, gameplay di bawah. Posisi dan ukuran crop
  dikalibrasi per channel lewat dashboard.
- **Subtitle otomatis.** Transkripsi lokal dengan faster-whisper, posisi dan
  ukuran bisa diatur.
- **Live dan replay.** Pantau stream yang sedang berjalan, atau olah replay yang
  sudah selesai tanpa mengunduh seluruh video.
- **Encoder adaptif.** Coba NVENC dulu, lalu fallback ke libx264, openh264, atau
  mpeg4. GPU bukan syarat.
- **Dashboard lokal.** Grafik chat live, grid klip, preview kalibrasi crop, dan
  panel log.
- **Lokal dan privat.** Rekaman, chat, dan klip tidak pernah diunggah ke server.

## Cara pakai

1. Jalankan ClipTool dengan `run.bat` (Windows) atau `cliptool` (Linux).
   Dashboard terbuka di `http://127.0.0.1:8765`.
2. Tempel URL live YouTube: bisa live yang sedang jalan, atau replay live yang
   sudah selesai.
3. Start. Untuk live: ClipTool merekam ke `buffer/`, memantau chat, dan menyimpan
   klip di `clips/`. Untuk replay: ClipTool mengunduh chat replay dulu (grafik
   terisi sambil mengunduh), mendeteksi lonjakan, lalu hanya mengunduh bagian
   video di sekitar lonjakan.
4. Cek klip pertama. Kalau facecam atau gameplay kepotong, atur rect-nya di
   dashboard: klik **Grab frame** (di replay yang tampil adalah thumbnail video),
   lalu isi x/y/w/h (persen) sampai kotak hijau pas di webcam dan kotak biru pas
   di gameplay, lalu **Save crop**. Rect disimpan per channel.
5. Pilih bahasa subtitle di fieldset **Subtitle** (atau biarkan **Auto-detect**),
   atur posisi Y dan ukuran, lalu klik **Save subtitle**. Garis putus-putus kuning
   menandai posisi subtitle. Tombol **Subtitle: ON/OFF** mematikan atau menyalakan
   subtitle untuk klip berikutnya. **Save crop** juga menyimpan setelan subtitle
   yang belum di-save. Dashboard memakai bahasa Inggris.

## Setelan

`config.json`:

| key | arti |
|-----|------|
| `pre` | detik sebelum spike (default 20) |
| `post` | detik setelah spike (default 30) |
| `max_clip` | panjang klip maksimum, detik (default 50) |
| `window` | jendela hitung rate, detik |
| `baseline_window` | panjang baseline, detik |
| `k` | spike = k x baseline |
| `min_rate` | ambang minimum msg/detik |
| `cooldown` | jeda minimum antar klip, detik |
| `subtitles` | auto subtitle via faster-whisper (default `true`) |
| `subtitle_model` | ukuran model whisper (default `small`) |
| `subtitle_language` | `en`, `zh`, `id`, `ja`, `ar`; `null` = deteksi otomatis |
| `subtitle_y` | posisi vertikal subtitle, 0..1 dari atas (default `0.51` = tengah) |
| `subtitle_size` | ukuran font subtitle dalam px (default `76`) |

`channels.json` menyimpan rect webcam dan gameplay per channel (0..1, relatif
ke frame).

## Batasan

- Satu stream aktif dalam satu waktu.
- Stream publik saja. URL privat atau yang masa berlakunya terbatas tidak
  didukung.
- Video dengan batasan usia tidak didukung. yt-dlp gagal dengan
  `Sign in to confirm your age` dan butuh cookies (`--cookies-from-browser`).
- Live: buffer hanya menyimpan `pre + post + 60` detik; klip dibuat saat spike,
  bukan setelah live selesai. Panjang klip dibatasi `max_clip` (50 detik).
- Replay: chat replay harus tersedia (bisa dimatikan streamer). Video diunduh
  hanya pada rentang spike, jadi tidak perlu mengunduh seluruh replay.
- Klip pertama yang memakai subtitle mengunduh model faster-whisper dulu, jadi
  render bisa lama. Klip berikutnya memakai model yang sudah di-cache.
- Endpoint chat memakai fitur `live_chat` yt-dlp. Kalau YouTube mengubah
  protokol, chat rate akan 0 dan dashboard memberi peringatan.
- Bundle portable berukuran besar karena membawa Python, ffmpeg, dan runtime
  faster-whisper.
- Build Windows belum ditandatangani, jadi SmartScreen bisa memberi peringatan.

## Build rilis

Build portable membawa Python dan ffmpeg, jadi pengguna tidak perlu install
keduanya.

```bash
python packaging/build.py
```

Output per OS:

- Windows: `dist/ClipTool-windows-x64.zip`
- Linux: `dist/ClipTool-linux-x64.tar.gz`

Installer Linux ada di `packaging/install.sh`. Push tag `v*` untuk membangun
kedua bundle dan mengunggahnya ke GitHub Releases bersama `install.sh` dan
`SHA256SUMS`. Tombol download di website mengarah ke
`releases/latest/download/ClipTool-{windows-x64.zip,linux-x64.tar.gz}`.

## Dev

Butuh Python 3.12+ dan ffmpeg di `PATH`.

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

`tests/test_render.py` merender ~20 detik segmen terakhir dari `buffer/` ke
`clips/test_manual.mp4`, memakai rect channel yang terakhir disimpan dan setting
subtitle dari `config.json` (ON/OFF, `subtitle_y`, `subtitle_size`). Jalankan
saat dashboard sedang LIVE supaya buffer terisi.

`preview/index.html` adalah preview dashboard statis.
`.github/workflows/pages.yml` men-deploy-nya ke GitHub Pages saat push ke `main`
(aktifkan **Settings → Pages → Source: GitHub Actions**).

## Lisensi

ClipTool dilisensikan di bawah GPL-2.0. Lihat [LICENSE](LICENSE).

Komponen pihak ketiga yang dibawa di bundle portable ada di
[`packaging/THIRD_PARTY_NOTICES.txt`](packaging/THIRD_PARTY_NOTICES.txt).
