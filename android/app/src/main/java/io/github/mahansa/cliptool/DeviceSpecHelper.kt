package io.github.mahansa.cliptool

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import org.json.JSONObject
import kotlin.math.roundToInt

data class DeviceSpec(
    val ramGb: Int,
    val availableRamGb: Double,
    val sdkInt: Int,
    val androidVersion: String,
    val cores: Int,
    val abi: String,
)

data class VideoProfile(
    val key: String,
    val width: Int,
    val height: Int,
    val minRamGb: Int,
    val minAndroid: Int,
    val label: String,
)

data class EncoderPreset(
    val key: String,
    val minRamGb: Int,
    val minAndroid: Int,
    val label: String,
)

enum class FitStatus(val label: String, val badgeKey: String) {
    COCOK("Cocok", "cocok"),
    BERAT("Berat untuk HP ini", "berat"),
    DI_BAWAH_SPEK("Di bawah spek minimum", "bawah"),
}

object DeviceSpecHelper {

    val VIDEO_PROFILES = listOf(
        VideoProfile("540x960", 540, 960, 3, 8, "540p Ringan (HP lawas)"),
        VideoProfile("720x1280", 720, 1280, 4, 9, "720p Seimbang (Rekomendasi)"),
        VideoProfile("1080x1920", 1080, 1920, 6, 10, "1080p Tajam (Berat)"),
    )

    val ENCODER_PRESETS = listOf(
        EncoderPreset("auto_mediacodec", 3, 7, "Otomatis (MediaCodec → x264)"),
        EncoderPreset("ultrafast", 3, 7, "x264 Ultrafast (Paling cepat)"),
        EncoderPreset("veryfast", 4, 7, "x264 Veryfast (Seimbang)"),
        EncoderPreset("faster", 6, 7, "x264 Faster (Tajam & berat)"),
    )

    fun profile(key: String?): VideoProfile? =
        VIDEO_PROFILES.firstOrNull { it.key == key }

    fun preset(key: String?): EncoderPreset? =
        ENCODER_PRESETS.firstOrNull { it.key == key }

    fun ramGbFromBytes(totalBytes: Long): Int {
        if (totalBytes <= 0) return 1
        return (totalBytes / 1_000_000_000.0).roundToInt().coerceAtLeast(1)
    }

    /** Android version number (e.g. 8, 9, 10) to API level. */
    fun minAndroidSdk(minAndroid: Int): Int = when {
        minAndroid <= 7 -> 24
        minAndroid == 8 -> 26
        minAndroid == 9 -> 28
        minAndroid == 10 -> 29
        minAndroid == 11 -> 30
        minAndroid == 12 -> 31
        minAndroid == 13 -> 33
        minAndroid == 14 -> 34
        minAndroid == 15 -> 35
        else -> 35
    }

    fun fitStatus(device: DeviceSpec, minRamGb: Int, minAndroid: Int): FitStatus {
        if (device.ramGb < minRamGb) return FitStatus.DI_BAWAH_SPEK
        if (device.sdkInt < minAndroidSdk(minAndroid)) return FitStatus.BERAT
        return FitStatus.COCOK
    }

    fun fitStatus(device: DeviceSpec, profile: VideoProfile): FitStatus =
        fitStatus(device, profile.minRamGb, profile.minAndroid)

    fun fitStatus(device: DeviceSpec, preset: EncoderPreset): FitStatus =
        fitStatus(device, preset.minRamGb, preset.minAndroid)

    fun resolutionRank(key: String?): Int = when (key) {
        "540x960" -> 0
        "720x1280" -> 1
        "1080x1920" -> 2
        else -> -1
    }

    fun presetRank(key: String?): Int = when (key) {
        "auto_mediacodec", "ultrafast" -> 0
        "veryfast" -> 1
        "faster" -> 2
        else -> -1
    }

    /**
     * True when applying the changed choices should show the mandatory warning
     * dialog: the new choice is heavier than the previous one, or it does not
     * fit the device spec.
     */
    fun requiresWarning(
        device: DeviceSpec,
        oldResolution: String,
        oldPreset: String,
        newResolution: String,
        newPreset: String,
    ): Boolean {
        if (newResolution != oldResolution) {
            val selected = profile(newResolution) ?: return true
            val heavier = resolutionRank(newResolution) > resolutionRank(oldResolution)
            if (heavier || fitStatus(device, selected) != FitStatus.COCOK) {
                return true
            }
        }
        if (newPreset != oldPreset) {
            val selected = preset(newPreset) ?: return true
            val heavier = presetRank(newPreset) > presetRank(oldPreset)
            if (heavier || fitStatus(device, selected) != FitStatus.COCOK) {
                return true
            }
        }
        return false
    }

    fun deviceSpec(context: Context): DeviceSpec {
        val activityManager =
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memoryInfo = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memoryInfo)
        val total = if (memoryInfo.totalMem > 0) memoryInfo.totalMem else 1L
        val available = if (memoryInfo.availMem > 0) memoryInfo.availMem else 0L
        val abi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown"
        return DeviceSpec(
            ramGb = ramGbFromBytes(total),
            availableRamGb = ((available / 1_000_000_000.0) * 10).roundToInt() / 10.0,
            sdkInt = Build.VERSION.SDK_INT,
            androidVersion = Build.VERSION.RELEASE ?: "?",
            cores = Runtime.getRuntime().availableProcessors(),
            abi = abi,
        )
    }

    fun deviceSpecJson(context: Context): String {
        val spec = deviceSpec(context)
        return JSONObject()
            .put("ram_gb", spec.ramGb)
            .put("ram_available_gb", spec.availableRamGb)
            .put("android_version", spec.androidVersion)
            .put("sdk_int", spec.sdkInt)
            .put("cores", spec.cores)
            .put("abi", spec.abi)
            .toString()
    }

    fun specShortText(device: DeviceSpec, language: String = "id"): String =
        if (language == "en") {
            "RAM ${device.ramGb} GB (${device.availableRamGb} GB available) • " +
                "Android ${device.androidVersion} (API ${device.sdkInt}) • " +
                "${device.cores} cores • ${device.abi}"
        } else {
            "RAM ${device.ramGb} GB (tersedia ${device.availableRamGb} GB) • " +
                "Android ${device.androidVersion} (API ${device.sdkInt}) • " +
                "${device.cores} core • ${device.abi}"
        }

    fun fitStatusLabel(status: FitStatus, language: String): String = when (status) {
        FitStatus.COCOK -> UiStrings.text("status_good", language)
        FitStatus.BERAT -> UiStrings.text("status_heavy", language)
        FitStatus.DI_BAWAH_SPEK -> UiStrings.text("status_below", language)
    }

    fun systemRequirementsText(language: String = "id"): String {
        val english = language == "en"
        val profileLines = VIDEO_PROFILES.joinToString("\n") { profile ->
            val label = UiStrings.profileLabel(profile, language)
            "• ${profile.width}x${profile.height} $label: min. RAM ${profile.minRamGb} GB, Android ${profile.minAndroid}+"
        }
        val presetLines = ENCODER_PRESETS.joinToString("\n") { preset ->
            "• ${UiStrings.presetLabel(preset, language)}: min. RAM ${preset.minRamGb} GB, Android ${preset.minAndroid}+"
        }
        return buildString {
            appendLine("PC (Windows / Linux)")
            if (english) {
                appendLine("• Windows 10/11 64-bit, or Linux 64-bit (glibc 2.28+; Ubuntu 20.04+ / Debian 11+).")
                appendLine("• Python 3.12, FFmpeg, and yt-dlp are included in the portable bundle.")
                appendLine("• GPU optional: NVENC is used when available; fallback to libx264/openh264/mpeg4.")
                appendLine("• Multilingual subtitles (faster-whisper) are available; the model downloads on the first clip.")
            } else {
                appendLine("• Windows 10/11 64-bit, atau Linux 64-bit (glibc 2.28+; Ubuntu 20.04+ / Debian 11+).")
                appendLine("• Python 3.12, FFmpeg, dan yt-dlp sudah termasuk dalam bundle portable.")
                appendLine("• GPU opsional: NVENC dipakai bila tersedia; fallback libx264/openh264/mpeg4.")
                appendLine("• Subtitle multilingual (faster-whisper) tersedia; model diunduh saat klip pertama.")
            }
            appendLine()
            appendLine("Android")
            if (english) {
                appendLine("• Android 7.0+ (API 24), arm64-v8a or armeabi-v7a architecture.")
                appendLine("• Output resolution:")
            } else {
                appendLine("• Android 7.0+ (API 24), arsitektur arm64-v8a atau armeabi-v7a.")
                appendLine("• Resolusi output:")
            }
            appendLine(profileLines)
            appendLine(if (english) "• Encoder presets:" else "• Preset encoder:")
            appendLine(presetLines)
            appendLine(if (english) "• Subtitles are disabled; clips are saved to Gallery Movies/ClipTool." else "• Subtitle dinonaktifkan; klip tersimpan di Galeri Movies/ClipTool.")
        }
    }

    fun warningMessage(
        device: DeviceSpec,
        resolutionKey: String,
        presetKey: String,
        language: String = "id",
    ): String {
        val english = language == "en"
        val selectedProfile = profile(resolutionKey)
        val selectedPreset = preset(presetKey)
        val minimumLines = buildList {
            if (selectedProfile != null) {
                val label = UiStrings.profileLabel(selectedProfile, language)
                add("• ${if (english) "Resolution" else "Resolusi"}: $label — RAM ${selectedProfile.minRamGb} GB, Android ${selectedProfile.minAndroid}+")
            }
            if (selectedPreset != null) {
                val label = UiStrings.presetLabel(selectedPreset, language)
                add("• ${if (english) "Preset" else "Preset"}: $label — RAM ${selectedPreset.minRamGb} GB")
            }
        }.joinToString("\n")
        return buildString {
            appendLine(if (english) "This selection is demanding or exceeds your device specifications." else "Pilihan ini lebih berat atau melebihi spesifikasi HP Anda.")
            appendLine()
            appendLine(if (english) "Your device:" else "Spek HP Anda:")
            appendLine("• RAM: ${device.ramGb} GB")
            appendLine("• Android: ${device.androidVersion} (API ${device.sdkInt})")
            appendLine()
            appendLine(if (english) "Selection minimum requirements:" else "Spek minimum pilihan:")
            appendLine(minimumLines)
            appendLine()
            appendLine(if (english) "Possible impact:" else "Dampak yang mungkin terjadi:")
            appendLine(if (english) "• Clip rendering may be slower" else "• Render klip lebih lambat")
            appendLine(if (english) "• The phone may heat up and use more battery" else "• HP cepat panas dan baterai lebih boros")
            appendLine(if (english) "• May fail with an out-of-memory error on older phones" else "• Berisiko gagal (Out-of-Memory) pada HP lawas")
            appendLine()
            append(if (english) "Continue with this selection?" else "Tetap gunakan pilihan ini?")
        }
    }
}
