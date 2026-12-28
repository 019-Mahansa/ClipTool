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

    fun specShortText(device: DeviceSpec): String =
        "RAM ${device.ramGb} GB (tersedia ${device.availableRamGb} GB) • " +
            "Android ${device.androidVersion} (API ${device.sdkInt}) • " +
            "${device.cores} core • ${device.abi}"

    fun minSpecText(profile: VideoProfile): String =
        "Min. RAM ${profile.minRamGb} GB • Android ${profile.minAndroid}+ " +
            "(API ${minAndroidSdk(profile.minAndroid)}+)"

    fun minSpecText(preset: EncoderPreset): String =
        "Min. RAM ${preset.minRamGb} GB • Android ${preset.minAndroid}+ " +
            "(API ${minAndroidSdk(preset.minAndroid)}+)"

    fun warningMessage(
        device: DeviceSpec,
        resolutionKey: String,
        presetKey: String,
    ): String {
        val profile = profile(resolutionKey)
        val preset = preset(presetKey)
        val minimumLines = buildList {
            if (profile != null) {
                add("• Resolusi: ${profile.label} — RAM ${profile.minRamGb} GB, Android ${profile.minAndroid}+")
            }
            if (preset != null) {
                add("• Preset: ${preset.label} — RAM ${preset.minRamGb} GB")
            }
        }.joinToString("\n")
        return buildString {
            appendLine("Pilihan ini lebih berat atau melebihi spesifikasi HP Anda.")
            appendLine()
            appendLine("Spek HP Anda:")
            appendLine("• RAM: ${device.ramGb} GB")
            appendLine("• Android: ${device.androidVersion} (API ${device.sdkInt})")
            appendLine()
            appendLine("Spek minimum pilihan:")
            appendLine(minimumLines)
            appendLine()
            appendLine("Dampak yang mungkin terjadi:")
            appendLine("• Render klip lebih lambat")
            appendLine("• HP cepat panas dan baterai lebih boros")
            appendLine("• Berisiko gagal (Out-of-Memory) pada HP lawas")
            appendLine()
            append("Tetap gunakan pilihan ini?")
        }
    }
}
