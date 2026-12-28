package io.github.mahansa.cliptool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSpecHelperTest {

    private fun device(ramGb: Int = 4, sdkInt: Int = 33) = DeviceSpec(
        ramGb = ramGb,
        availableRamGb = ramGb * 0.5,
        sdkInt = sdkInt,
        androidVersion = "13",
        cores = 8,
        abi = "arm64-v8a",
    )

    @Test
    fun ramRoundsToNearestGigabyte() {
        assertEquals(4, DeviceSpecHelper.ramGbFromBytes(3_700_000_000L))
        assertEquals(3, DeviceSpecHelper.ramGbFromBytes(2_700_000_000L))
        assertEquals(6, DeviceSpecHelper.ramGbFromBytes(5_600_000_000L))
        assertEquals(1, DeviceSpecHelper.ramGbFromBytes(0L))
    }

    @Test
    fun fitStatusReportsBelowMinimumLowSdkOrOk() {
        val fourGb = device(ramGb = 4, sdkInt = 33)
        assertEquals(
            FitStatus.COCOK,
            DeviceSpecHelper.fitStatus(fourGb, 4, 9),
        )
        assertEquals(
            FitStatus.DI_BAWAH_SPEK,
            DeviceSpecHelper.fitStatus(fourGb, 6, 10),
        )
        assertEquals(
            FitStatus.COCOK,
            DeviceSpecHelper.fitStatus(device(ramGb = 3, sdkInt = 34), 3, 8),
        )
        // RAM fits 540p but Android 7.1 (API 25) is below Android 8 (API 26).
        assertEquals(
            FitStatus.BERAT,
            DeviceSpecHelper.fitStatus(device(ramGb = 3, sdkInt = 25), 3, 8),
        )
        assertEquals(
            FitStatus.COCOK,
            DeviceSpecHelper.fitStatus(device(ramGb = 3, sdkInt = 26), 3, 8),
        )
        assertEquals(
            FitStatus.BERAT,
            DeviceSpecHelper.fitStatus(device(ramGb = 4, sdkInt = 27), 4, 9),
        )
        assertEquals(
            FitStatus.COCOK,
            DeviceSpecHelper.fitStatus(device(ramGb = 4, sdkInt = 28), 4, 9),
        )
    }

    @Test
    fun belowMinimumRamWinsOverLowAndroidVersion() {
        val oldSmall = device(ramGb = 2, sdkInt = 25)
        assertEquals(
            FitStatus.DI_BAWAH_SPEK,
            DeviceSpecHelper.fitStatus(oldSmall, 3, 8),
        )
    }

    @Test
    fun warningRequiresHeavierOrAboveDeviceSelection() {
        val fourGb = device(ramGb = 4, sdkInt = 33)
        // 720p -> 1080p is heavier and above spec on a 4GB phone.
        assertTrue(
            DeviceSpecHelper.requiresWarning(
                fourGb, "720x1280", "veryfast", "1080x1920", "veryfast",
            )
        )
        // 720p -> 540p is lighter and fits: no warning.
        assertFalse(
            DeviceSpecHelper.requiresWarning(
                fourGb, "720x1280", "veryfast", "540x960", "veryfast",
            )
        )
        // 540p -> 720p is heavier.
        assertTrue(
            DeviceSpecHelper.requiresWarning(
                fourGb, "540x960", "ultrafast", "720x1280", "ultrafast",
            )
        )
        // Preset veryfast needs 4GB; a 3GB phone must warn even from auto.
        assertTrue(
            DeviceSpecHelper.requiresWarning(
                device(ramGb = 3, sdkInt = 33),
                "540x960", "auto_mediacodec", "540x960", "veryfast",
            )
        )
        // Veryfast -> ultrafast is lighter and fits 3GB: no warning.
        assertFalse(
            DeviceSpecHelper.requiresWarning(
                device(ramGb = 3, sdkInt = 33),
                "540x960", "veryfast", "540x960", "ultrafast",
            )
        )
        // Switching to an option that does not fit always warns, even if
        // its rank is lower than the previous preset.
        assertTrue(
            DeviceSpecHelper.requiresWarning(
                device(ramGb = 3, sdkInt = 33),
                "540x960", "faster", "540x960", "veryfast",
            )
        )
        // Unchanged selection never warns.
        assertFalse(
            DeviceSpecHelper.requiresWarning(
                fourGb, "720x1280", "veryfast", "720x1280", "veryfast",
            )
        )
    }

    @Test
    fun warningMessageContainsDeviceAndMinimumSpecs() {
        val message = DeviceSpecHelper.warningMessage(
            device(ramGb = 4, sdkInt = 33), "1080x1920", "faster",
        )
        assertTrue(message.contains("RAM: 4 GB"))
        assertTrue(message.contains("1080p Tajam"))
        assertTrue(message.contains("RAM 6 GB"))
        assertTrue(message.contains("Out-of-Memory"))
    }

    @Test
    fun systemRequirementsListsPcBeforeAndroidAndAllOptions() {
        val text = DeviceSpecHelper.systemRequirementsText()
        val pcIndex = text.indexOf("PC (Windows / Linux)")
        val androidIndex = text.indexOf("\nAndroid\n")
        assertTrue(pcIndex >= 0)
        assertTrue(androidIndex > pcIndex)
        assertTrue(text.contains("Windows 10/11"))
        assertTrue(text.contains("Linux 64-bit"))
        assertTrue(text.contains("1080p Tajam"))
        assertTrue(text.contains("RAM 6 GB"))
        assertTrue(text.contains("Movies/ClipTool"))
    }

    @Test
    fun englishSystemRequirementsAndWarningAreLocalized() {
        val requirements = DeviceSpecHelper.systemRequirementsText("en")
        val warning = DeviceSpecHelper.warningMessage(
            device(ramGb = 4, sdkInt = 33), "1080x1920", "faster", "en",
        )
        assertTrue(requirements.contains("Output resolution:"))
        assertTrue(requirements.contains("540p Light (older phones)"))
        assertTrue(requirements.contains("Subtitles are disabled"))
        assertTrue(warning.contains("Your device:"))
        assertTrue(warning.contains("Continue with this selection?"))
        assertEquals("Fits device", DeviceSpecHelper.fitStatusLabel(FitStatus.COCOK, "en"))
        assertEquals("Cocok", DeviceSpecHelper.fitStatusLabel(FitStatus.COCOK, "id"))
    }

    @Test
    fun profileAndPresetMetadataMatchCoreContract() {
        assertEquals(
            listOf("540x960", "720x1280", "1080x1920"),
            DeviceSpecHelper.VIDEO_PROFILES.map { it.key },
        )
        assertEquals(
            listOf("auto_mediacodec", "ultrafast", "veryfast", "faster"),
            DeviceSpecHelper.ENCODER_PRESETS.map { it.key },
        )
        assertEquals(3, DeviceSpecHelper.profile("540x960")?.minRamGb)
        assertEquals(4, DeviceSpecHelper.profile("720x1280")?.minRamGb)
        assertEquals(6, DeviceSpecHelper.profile("1080x1920")?.minRamGb)
    }
}
