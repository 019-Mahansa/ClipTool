(() => {
  const messages = {
    en: {
      language: "Language", metaDefault: "Paste a YouTube live URL then Start", videoSettings: "Video Settings",
      start: "Start", stop: "Stop", urlHelpLink: "How to get a live stream URL",
      statusIdle: "idle", statusStarting: "connecting", statusLive: "live", statusVod: "replay", statusDone: "done", statusError: "error",
      statBaseline: "baseline", statTrigger: "trigger", statMessages: "messages", statScheduled: "clips scheduled",
      spikeSensitivity: "Spike sensitivity", spikeSensitivityHint: "Higher = more sensitive. 5.0 is the default and changes apply immediately while live.", reset: "Reset",
      clipsHeading: "Clips", openFolder: "Open Clips Folder", noClips: "No clips yet.", cropHeading: "Crop",
      noFrame: "no frame yet", webcamTop: "Webcam (top)", gameplayBottom: "Gameplay (bottom)",
      subtitleLegend: "Subtitle", languageLabel: "language", autoDetect: "Auto-detect", langEnglish: "English",
      langChinese: "Chinese", langIndonesian: "Indonesian", langJapanese: "Japanese", langArabic: "Arabic",
      sizeLabel: "size", subtitleOn: "Subtitle: ON", subtitleOff: "Subtitle: OFF", saveSubtitle: "Save subtitle",
      subtitleAndroidNote: "Subtitles are disabled in the Android version to keep clipping fast, light, and RAM-efficient.",
      saveCrop: "Save crop", grabFrame: "Grab frame", cropHint: "Drag a box to move it or drag a corner to resize it. Green = webcam, blue = gameplay. Values are percentages of the source frame. Subtitle: y % of output height, size in px. Click Grab frame once the stream is running to calibrate.",
      logHeading: "Log", copyLog: "Copy logs", logCopied: "Copied!", copyLogFailed: "Copy failed", guideLabel: "Guide", closeLabel: "Close", guideUrl: "<h3>How to get a live stream URL</h3><ol><li>Open the live stream you want to clip on youtube.com or in the YouTube app.</li><li>On a computer, click <b>Share</b> below the player, then click <b>Copy</b>.</li><li>On mobile, tap <b>Share</b> below the player, then tap <b>Copy link</b>.</li><li>Paste the URL into the field above and click <b>Start</b>.</li></ol><p class=\"hint\">youtu.be and youtube.com/watch?v= links both work; the ?si= parameter can stay. If Share is unavailable, copy the video page URL from the browser address bar. Use the video/live URL, not the channel URL. A finished replay works too when available.</p>",
      guideCrop: "<h3>How to set crop and framing</h3><ol><li>Start a stream or open a replay, then click <b>Grab frame</b>. For replays the preview is the video thumbnail.</li><li>The green box is the webcam; the blue box is the gameplay.</li><li><b>x</b>/<b>y</b> set the top-left corner and <b>w</b>/<b>h</b> set the size, all as percentages of the source frame. Drag a box to move it or drag a corner to resize it. You can also adjust the number fields.</li><li>Match the boxes to the real webcam and gameplay areas, then click <b>Save crop</b>. Crop settings are saved per channel.</li><li>Output is vertical 9:16: webcam on top, gameplay below. Crop values only choose the source area; the layout is fixed.</li><li>Subtitle <b>y %</b> is measured from the top of the output and <b>size</b> is font size in px. The yellow dashed line marks the subtitle position.</li><li><b>Save crop</b> also saves unsaved subtitle changes.</li></ol>",
      outputResolution: "Output Resolution", encoderPresetLabel: "Encoder / Speed Preset", save: "Save", cancel: "Cancel",
      systemRequirementsLink: "System requirements (PC & Android)", systemRequirementsTitle: "System Requirements",
      systemRequirements: "<h4>System Requirements</h4><div class=\"sysreqblock\"><h5>PC (Windows / Linux)</h5><ul><li>Windows 10/11 64-bit, or Linux 64-bit (glibc 2.28+; Ubuntu 20.04+ / Debian 11+).</li><li>Python 3.12, FFmpeg, and yt-dlp are bundled in the portable build — no separate install needed.</li><li>GPU optional: NVENC is used when available; automatic fallback to libx264/openh264/mpeg4.</li><li>Multilingual subtitles (faster-whisper) available; the model downloads on the first subtitled clip.</li></ul></div><div class=\"sysreqblock\"><h5>Android</h5><ul><li>Android 7.0+ (API 24), arm64-v8a or armeabi-v7a (install the APK matching your phone's ABI).</li><li>Output resolution: 540p min. RAM 3 GB / Android 8+; 720p min. RAM 4 GB / Android 9+; 1080p min. RAM 6 GB / Android 10+.</li><li>Encoder preset: Auto &amp; Ultrafast min. RAM 3 GB; Veryfast min. RAM 4 GB; Faster min. RAM 6 GB.</li><li>Subtitles are disabled on Android. Clips are saved automatically to the Movies/ClipTool gallery album.</li></ul></div>",
      deviceSpecNext: "These settings apply to the next clip.", deviceSpec: "Device: RAM {ram} GB • Android {version} (API {api}) • {cores} cores • {abi}",
      profile540: "540p Light (older phones)", profile720: "720p Balanced (Recommended)", profile1080: "1080p Sharp (Heavy)",
      presetAuto: "Auto (MediaCodec → x264)", presetUltra: "x264 Ultrafast (Fastest)", presetVery: "x264 Veryfast (Balanced)", presetFaster: "x264 Faster (Sharper, heavier)",
      fitGood: "Fits device", fitHeavy: "Heavy for this device", fitBelow: "Below minimum specs",
      clipTitle: "ClipTool Clip", score: "score", playInGallery: "Play in Gallery", openLocation: "Open location",
      failedOpenClip: "Could not open clip", failedOpenFolder: "Could not open folder", httpError: "HTTP {status}",
      errorAnotherStream: "Another stream is already active", errorEmptyUrl: "The URL is empty", errorNotAndroid: "This action is only available on Android.", errorInvalidConfig: "Invalid configuration", noVideoPlayer: "No video player app is available to open this clip.", failedSaveClip: "Could not save the clip to Gallery.",
      subtitleCanvas: "Subtitle", settingSaved: "Settings saved", settingsNext: "Changes apply to the next clip.",
    },
    id: {
      language: "Bahasa", metaDefault: "Tempel URL YouTube Live lalu tekan Mulai", videoSettings: "Pengaturan Video",
      start: "Mulai", stop: "Berhenti", urlHelpLink: "Cara mendapatkan URL live stream",
      statusIdle: "siap", statusStarting: "menghubungkan", statusLive: "live", statusVod: "siaran ulang", statusDone: "selesai", statusError: "galat",
      statBaseline: "rata-rata dasar", statTrigger: "pemicu", statMessages: "pesan", statScheduled: "klip dijadwalkan",
      spikeSensitivity: "Sensitivitas spike", spikeSensitivityHint: "Lebih tinggi = lebih sensitif. 5.0 adalah bawaan dan perubahan langsung berlaku saat live.", reset: "Reset",
      clipsHeading: "Klip", openFolder: "Buka Folder Klip", noClips: "Belum ada klip.", cropHeading: "Potongan",
      noFrame: "belum ada frame", webcamTop: "Webcam (atas)", gameplayBottom: "Gameplay (bawah)",
      subtitleLegend: "Subtitle", languageLabel: "bahasa", autoDetect: "Deteksi otomatis", langEnglish: "Inggris",
      langChinese: "Mandarin", langIndonesian: "Indonesia", langJapanese: "Jepang", langArabic: "Arab",
      sizeLabel: "ukuran", subtitleOn: "Subtitle: AKTIF", subtitleOff: "Subtitle: NONAKTIF", saveSubtitle: "Simpan subtitle",
      subtitleAndroidNote: "Subtitle dinonaktifkan di versi Android agar pemotongan klip cepat, ringan, dan hemat RAM.",
      saveCrop: "Simpan potongan", grabFrame: "Ambil frame", cropHint: "Seret kotak untuk memindahkannya atau seret sudut untuk mengubah ukuran. Hijau = webcam, biru = gameplay. Nilai menggunakan persentase frame sumber. Subtitle: y % dihitung dari tinggi hasil, ukuran dalam px. Tekan Ambil frame setelah stream berjalan untuk mengatur posisi.",
      logHeading: "Log", copyLog: "Salin log", logCopied: "Tersalin!", copyLogFailed: "Gagal menyalin", guideLabel: "Panduan", closeLabel: "Tutup", guideUrl: "<h3>Cara mendapatkan URL live stream</h3><ol><li>Buka live stream yang ingin dipotong di youtube.com atau aplikasi YouTube.</li><li>Di komputer, klik <b>Bagikan</b> di bawah pemutar, lalu klik <b>Salin</b>.</li><li>Di ponsel, ketuk <b>Bagikan</b> di bawah video, lalu ketuk <b>Salin link</b>.</li><li>Tempel URL ke kolom di atas, lalu tekan <b>Mulai</b>.</li></ol><p class=\"hint\">Link youtu.be dan youtube.com/watch?v= sama-sama bisa digunakan; parameter ?si= boleh disertakan. Jika tombol Bagikan tidak tersedia, salin URL halaman video dari bilah alamat browser. Gunakan URL video/live, bukan URL kanal. Replay yang sudah selesai juga bisa digunakan jika tersedia.</p>",
      guideCrop: "<h3>Cara mengatur area potong</h3><ol><li>Mulai stream atau buka replay, lalu tekan <b>Ambil frame</b>. Untuk replay, pratinjau menggunakan thumbnail video.</li><li>Kotak hijau adalah webcam; kotak biru adalah gameplay.</li><li><b>x</b>/<b>y</b> mengatur sudut kiri atas, sedangkan <b>w</b>/<b>h</b> mengatur ukuran, semuanya dalam persentase frame sumber. Seret kotak untuk memindahkannya atau seret sudut untuk mengubah ukuran. Anda juga dapat mengubah angka secara langsung.</li><li>Sesuaikan kotak dengan area webcam dan gameplay, lalu tekan <b>Simpan potongan</b>. Pengaturan disimpan per kanal.</li><li>Hasil video vertikal 9:16: webcam di atas, gameplay di bawah. Nilai potong hanya menentukan area sumber; tata letak tetap.</li><li><b>y %</b> subtitle dihitung dari atas video hasil dan <b>ukuran</b> adalah ukuran font dalam px. Garis putus-putus kuning menandai posisi subtitle.</li><li><b>Simpan potongan</b> juga menyimpan perubahan subtitle yang belum disimpan.</li></ol>",
      outputResolution: "Resolusi Output", encoderPresetLabel: "Encoder / Preset Kecepatan", save: "Simpan", cancel: "Batal",
      systemRequirementsLink: "Persyaratan sistem (PC & Android)", systemRequirementsTitle: "Persyaratan Sistem",
      systemRequirements: "<h4>Persyaratan Sistem</h4><div class=\"sysreqblock\"><h5>PC (Windows / Linux)</h5><ul><li>Windows 10/11 64-bit, atau Linux 64-bit (glibc 2.28+; Ubuntu 20.04+ / Debian 11+).</li><li>Python 3.12, FFmpeg, dan yt-dlp sudah termasuk dalam paket portable — tidak perlu instalasi terpisah.</li><li>GPU opsional: NVENC digunakan jika tersedia; otomatis beralih ke libx264/openh264/mpeg4 jika tidak tersedia.</li><li>Subtitle multibahasa (faster-whisper) tersedia; model diunduh saat membuat klip dengan subtitle untuk pertama kali.</li></ul></div><div class=\"sysreqblock\"><h5>Android</h5><ul><li>Android 7.0+ (API 24), arm64-v8a atau armeabi-v7a (pasang APK yang sesuai dengan ABI HP).</li><li>Resolusi output: 540p min. RAM 3 GB / Android 8+; 720p min. RAM 4 GB / Android 9+; 1080p min. RAM 6 GB / Android 10+.</li><li>Preset encoder: Otomatis &amp; Ultrafast min. RAM 3 GB; Veryfast min. RAM 4 GB; Faster min. RAM 6 GB.</li><li>Subtitle dinonaktifkan di Android. Klip otomatis tersimpan di album Galeri Movies/ClipTool.</li></ul></div>",
      deviceSpecNext: "Pengaturan ini berlaku untuk klip berikutnya.", deviceSpec: "Perangkat: RAM {ram} GB • Android {version} (API {api}) • {cores} core • {abi}",
      profile540: "540p Ringan (HP lawas)", profile720: "720p Seimbang (Rekomendasi)", profile1080: "1080p Tajam (Berat)",
      presetAuto: "Otomatis (MediaCodec → x264)", presetUltra: "x264 Ultrafast (Paling cepat)", presetVery: "x264 Veryfast (Seimbang)", presetFaster: "x264 Faster (Lebih tajam, berat)",
      fitGood: "Sesuai spek", fitHeavy: "Berat untuk perangkat ini", fitBelow: "Di bawah spek minimum",
      clipTitle: "Klip ClipTool", score: "skor", playInGallery: "Putar di Galeri", openLocation: "Buka lokasi",
      failedOpenClip: "Tidak dapat membuka klip", failedOpenFolder: "Tidak dapat membuka folder", httpError: "HTTP {status}",
      errorAnotherStream: "Stream lain sedang aktif", errorEmptyUrl: "URL belum diisi", errorNotAndroid: "Aksi ini hanya tersedia di Android.", errorInvalidConfig: "Konfigurasi tidak valid", noVideoPlayer: "Tidak ada aplikasi pemutar video untuk membuka klip ini.", failedSaveClip: "Tidak dapat menyimpan klip ke Galeri.",
      subtitleCanvas: "Subtitle", settingSaved: "Pengaturan disimpan", settingsNext: "Perubahan berlaku untuk klip berikutnya.",
    },
  };

  let language = "en";
  try {
    language = localStorage.getItem("cliptool-language") === "id" ? "id" : "en";
  } catch (_) {}

  function t(key, vars = {}) {
    let value = (messages[language] && messages[language][key]) || messages.en[key] || key;
    for (const [name, replacement] of Object.entries(vars)) {
      value = value.replaceAll(`{${name}}`, String(replacement));
    }
    return value;
  }

  function apply(nextLanguage, notifyNative = true) {
    language = nextLanguage === "id" ? "id" : "en";
    document.documentElement.lang = language;
    document.querySelectorAll("[data-i18n]").forEach((el) => {
      el.textContent = t(el.dataset.i18n);
    });
    document.querySelectorAll("[data-i18n-html]").forEach((el) => {
      el.innerHTML = t(el.dataset.i18nHtml);
    });
    document.querySelectorAll("[data-i18n-aria]").forEach((el) => {
      el.setAttribute("aria-label", t(el.dataset.i18nAria));
    });
    const group = document.querySelector(".langswitch");
    if (group) group.setAttribute("aria-label", t("language"));
    for (const code of ["en", "id"]) {
      const button = document.getElementById(`lang-${code}`);
      if (!button) continue;
      const selected = code === language;
      button.classList.toggle("active", selected);
      button.setAttribute("aria-pressed", String(selected));
    }
    try { localStorage.setItem("cliptool-language", language); } catch (_) {}
    if (notifyNative && window.ClipToolAndroid && typeof window.ClipToolAndroid.setLanguage === "function") {
      window.ClipToolAndroid.setLanguage(language);
    }
    window.dispatchEvent(new CustomEvent("cliptool-language-change", { detail: { language } }));
  }

  window.ClipToolI18n = { t, apply, get language() { return language; } };
  document.addEventListener("DOMContentLoaded", () => apply(language));
})();
