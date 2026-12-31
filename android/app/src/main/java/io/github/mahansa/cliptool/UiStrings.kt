package io.github.mahansa.cliptool

/** Small user-facing Android UI strings selected by the dashboard EN/ID switch. */
object UiStrings {
    fun text(key: String, language: String): String {
        val english = language == "en"
        return when (key) {
            "system_requirements_link" -> if (english) "System requirements (PC & Android)" else "Persyaratan sistem (PC & Android)"
            "system_requirements_title" -> if (english) "System Requirements" else "Persyaratan Sistem"
            "subtitle_android_note" -> if (english) "Subtitles are disabled on Android to keep clipping fast, lightweight, and RAM-efficient." else "Subtitle dinonaktifkan di Android agar pemotongan klip cepat, ringan, dan hemat RAM."
            "settings_title" -> if (english) "Video Settings" else "Pengaturan Video"
            "resolution_label" -> if (english) "Output Resolution" else "Resolusi Output"
            "preset_label" -> if (english) "Encoder / Speed Preset" else "Encoder / Preset Kecepatan"
            "save" -> if (english) "Save" else "Simpan"
            "cancel" -> if (english) "Cancel" else "Batal"
            "close" -> if (english) "Close" else "Tutup"
            "warning_title" -> if (english) "Device Requirements Warning" else "Peringatan Spesifikasi"
            "warning_confirm" -> if (english) "I understand, use this selection" else "Saya mengerti, gunakan pilihan ini"
            "device_specs" -> if (english) "Your device: %s" else "Spek HP Anda: %s"
            "saved" -> if (english) "Settings saved" else "Pengaturan disimpan"
            "saving_error" -> if (english) "Could not save settings" else "Gagal menyimpan pengaturan"
            "loading_version" -> if (english) "Loading yt-dlp version..." else "Memuat versi yt-dlp..."
            "active_version" -> if (english) "Active yt-dlp version: %s" else "Versi yt-dlp aktif: %s"
            "checking_update" -> if (english) "Checking for yt-dlp updates..." else "Memeriksa pembaruan yt-dlp..."
            "resetting_ytdlp" -> if (english) "Restoring bundled yt-dlp..." else "Mengembalikan yt-dlp bawaan APK..."
            "status_good" -> if (english) "Fits device" else "Cocok"
            "status_heavy" -> if (english) "Heavy for this device" else "Berat untuk HP ini"
            "status_below" -> if (english) "Below minimum specs" else "Di bawah spek minimum"
            "profile_540" -> if (english) "540p Light (older phones)" else "540p Ringan (HP lawas)"
            "profile_720" -> if (english) "720p Balanced (Recommended)" else "720p Seimbang (Rekomendasi)"
            "profile_1080" -> if (english) "1080p Sharp (Heavy)" else "1080p Tajam (Berat)"
            "preset_auto" -> if (english) "Auto (MediaCodec → x264)" else "Otomatis (MediaCodec → x264)"
            "preset_ultrafast" -> if (english) "x264 Ultrafast (Fastest)" else "x264 Ultrafast (Paling cepat)"
            "preset_veryfast" -> if (english) "x264 Veryfast (Balanced)" else "x264 Veryfast (Seimbang)"
            "preset_faster" -> if (english) "x264 Faster (Sharper, heavier)" else "x264 Faster (Tajam & berat)"
            "ytdlp_heading" -> "Update yt-dlp"
            "ytdlp_reset" -> if (english) "Reset to APK version" else "Reset ke bawaan APK"
            "device_not_ready" -> if (english) "ClipTool is still starting. Please try again in a moment." else "ClipTool masih disiapkan, coba lagi sebentar"
            "clips_location_title" -> if (english) "Clip Location" else "Lokasi Klip"
            "folder_fallback" -> if (english) "Clips are saved here:\n\n%s\n\nIf your file manager cannot open folder links, open Gallery → Movies album → ClipTool." else "Folder klip tersimpan di:\n\n%s\n\nJika File Manager perangkat tidak mendukung tautan folder, buka Galeri → album Movies → ClipTool."
            "copy_path" -> if (english) "Copy path" else "Salin path"
            "path_copied" -> if (english) "Path copied: %s" else "Path disalin: %s"
            "service_preparing" -> if (english) "Preparing ClipTool..." else "Menyiapkan ClipTool..."
            "service_timeout" -> if (english) "Background service time limit reached — monitoring stopped" else "Waktu layanan latar habis — pemantauan dihentikan"
            "service_start_error" -> if (english) "Could not start ClipTool: %s" else "Gagal memulai ClipTool: %s"
            "service_connecting" -> if (english) "Connecting to stream..." else "Menghubungkan ke stream..."
            "service_live" -> if (english) "Monitoring live — %.1f msg/s • %d clips saved" else "Memantau live — %.1f msg/s • %d klip tersimpan"
            "service_replay_processing" -> if (english) "Processing replay — %d clips saved" else "Memproses replay — %d klip tersimpan"
            "service_replay_done" -> if (english) "Replay finished — %d clips saved" else "Replay selesai — %d klip tersimpan"
            "service_error" -> if (english) "Error: %s" else "Galat: %s"
            "service_ready" -> if (english) "Ready — paste a YouTube URL to start" else "Siap — tempel tautan YouTube untuk mulai"
            "notification_channel" -> if (english) "ClipTool status" else "Status ClipTool"
            "notification_description" -> if (english) "Live monitoring status and clip progress" else "Status pemantauan live dan progres klip"
            "stop" -> if (english) "Stop" else "Berhenti"
            "update_app_heading" -> if (english) "Update App" else "Update Aplikasi"
            "app_version" -> if (english) "Installed version: %s" else "Versi terpasang: %s"
            "check_app_update" -> if (english) "Check for updates" else "Cek update"
            "checking_app_update" -> if (english) "Checking for updates..." else "Memeriksa update..."
            "app_up_to_date" -> if (english) "ClipTool is up to date (%s)" else "ClipTool sudah versi terbaru (%s)"
            "app_update_available" -> if (english) "Update available: v%s" else "Update tersedia: v%s"
            "app_update_failed" -> if (english) "Could not check for updates" else "Gagal memeriksa update"
            "update_to_version" -> if (english) "Update to v%s" else "Update ke v%s"
            "update_button" -> if (english) "Update" else "Update"
            "release_page" -> if (english) "Release page" else "Halaman rilis"
            "update_banner_title" -> if (english) "Update available: v%s" else "Update tersedia: v%s"
            "update_banner_body" -> if (english) "Installed v%s. Download and install the new version." else "Terpasang v%s. Unduh dan pasang versi baru."
            "update_downloading" -> if (english) "Downloading update... %d%%" else "Mengunduh update... %d%%"
            "update_opening_installer" -> if (english) "Opening installer..." else "Membuka installer..."
            "update_permission_needed" -> if (english) "Allow ClipTool to install unknown apps, then tap Update again." else "Izinkan ClipTool memasang aplikasi dari sumber tidak dikenal, lalu ketuk Update lagi."
            "update_notification_title" -> if (english) "ClipTool update available" else "Update ClipTool tersedia"
            "update_notification_body" -> if (english) "Version %s is ready. Tap to update." else "Versi %s tersedia. Ketuk untuk update."
            "update_channel_name" -> if (english) "App updates" else "Update aplikasi"
            "update_channel_description" -> if (english) "Notifications when a new ClipTool version is released" else "Notifikasi saat versi baru ClipTool dirilis"
            else -> key
        }
    }

    fun profileLabel(profile: VideoProfile, language: String): String = when (profile.key) {
        "540x960" -> text("profile_540", language)
        "720x1280" -> text("profile_720", language)
        else -> text("profile_1080", language)
    }

    fun presetLabel(preset: EncoderPreset, language: String): String = when (preset.key) {
        "auto_mediacodec" -> text("preset_auto", language)
        "ultrafast" -> text("preset_ultrafast", language)
        "veryfast" -> text("preset_veryfast", language)
        else -> text("preset_faster", language)
    }
}
