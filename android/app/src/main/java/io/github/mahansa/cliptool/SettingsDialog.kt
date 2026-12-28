package io.github.mahansa.cliptool

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/**
 * Native Android settings dialog: resolution & encoder preset pickers with
 * minimum-spec badges, mandatory warning before applying heavier choices,
 * locked-off subtitles and the in-app yt-dlp updater.
 */
object SettingsDialog {

    fun show(activity: Activity, bridge: PythonBridge) {
        val device = DeviceSpecHelper.deviceSpec(activity)
        var currentResolution = "720x1280"
        var currentPreset = "auto_mediacodec"
        try {
            val state = JSONObject(bridge.getState())
            currentResolution = state.optString("video_resolution", currentResolution)
            currentPreset = state.optString("video_preset", currentPreset)
        } catch (_: Throwable) {
        }
        if (DeviceSpecHelper.profile(currentResolution) == null) {
            currentResolution = "720x1280"
        }
        if (DeviceSpecHelper.preset(currentPreset) == null) {
            currentPreset = "auto_mediacodec"
        }

        val view = LayoutInflater.from(activity).inflate(R.layout.dialog_settings, null)
        val deviceSpecText = view.findViewById<TextView>(R.id.device_spec)
        val resSpinner = view.findViewById<Spinner>(R.id.res_spinner)
        val resStatus = view.findViewById<TextView>(R.id.res_status)
        val resHint = view.findViewById<TextView>(R.id.res_hint)
        val presetSpinner = view.findViewById<Spinner>(R.id.preset_spinner)
        val presetStatus = view.findViewById<TextView>(R.id.preset_status)
        val presetHint = view.findViewById<TextView>(R.id.preset_hint)
        val ytdlpVersionText = view.findViewById<TextView>(R.id.ytdlp_version)
        val ytdlpStatusText = view.findViewById<TextView>(R.id.ytdlp_status)
        val updateButton = view.findViewById<Button>(R.id.update_ytdlp)
        val resetButton = view.findViewById<Button>(R.id.reset_ytdlp)

        deviceSpecText.text = "Spek HP Anda: ${DeviceSpecHelper.specShortText(device)}"

        val profiles = DeviceSpecHelper.VIDEO_PROFILES
        val presets = DeviceSpecHelper.ENCODER_PRESETS
        val resAdapter = ArrayAdapter(
            activity,
            android.R.layout.simple_spinner_item,
            profiles.map { it.label },
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val presetAdapter = ArrayAdapter(
            activity,
            android.R.layout.simple_spinner_item,
            presets.map { it.label },
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        resSpinner.adapter = resAdapter
        presetSpinner.adapter = presetAdapter

        var acceptedResIndex = profiles.indexOfFirst { it.key == currentResolution }
            .coerceAtLeast(0)
        var acceptedPresetIndex = presets.indexOfFirst { it.key == currentPreset }
            .coerceAtLeast(0)
        resSpinner.setSelection(acceptedResIndex)
        presetSpinner.setSelection(acceptedPresetIndex)

        var suppressSelection = true

        fun refreshBadges() {
            val profile = profiles[resSpinner.selectedItemPosition.coerceIn(profiles.indices)]
            val preset = presets[presetSpinner.selectedItemPosition.coerceIn(presets.indices)]
            val resFit = DeviceSpecHelper.fitStatus(device, profile)
            val presetFit = DeviceSpecHelper.fitStatus(device, preset)
            renderBadge(resStatus, resFit)
            renderBadge(presetStatus, presetFit)
            resHint.text = DeviceSpecHelper.minSpecText(profile)
            presetHint.text = DeviceSpecHelper.minSpecText(preset)
        }

        fun selectSpinner(spinner: Spinner, index: Int) {
            suppressSelection = true
            spinner.setSelection(index, false)
            suppressSelection = false
        }

        fun showWarning(
            newResIndex: Int,
            newPresetIndex: Int,
            onConfirmed: () -> Unit,
            onCancelled: () -> Unit,
        ) {
            val newProfile = profiles[newResIndex]
            val newPreset = presets[newPresetIndex]
            AlertDialog.Builder(activity)
                .setTitle("Peringatan Spesifikasi")
                .setMessage(
                    DeviceSpecHelper.warningMessage(device, newProfile.key, newPreset.key)
                )
                .setNegativeButton("Batal") { _, _ -> onCancelled() }
                .setPositiveButton("Saya mengerti, gunakan pilihan ini") { _, _ ->
                    onConfirmed()
                }
                .setOnCancelListener { onCancelled() }
                .show()
        }

        val resListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSelection) return
                refreshBadges()
                if (position == acceptedResIndex) return
                val oldResolution = profiles[acceptedResIndex].key
                val oldPreset = presets[acceptedPresetIndex].key
                val newResolution = profiles[position].key
                val newPreset = presets[acceptedPresetIndex].key
                if (DeviceSpecHelper.requiresWarning(device, oldResolution, oldPreset, newResolution, newPreset)) {
                    showWarning(
                        position,
                        acceptedPresetIndex,
                        onConfirmed = {
                            acceptedResIndex = position
                            refreshBadges()
                        },
                        onCancelled = {
                            selectSpinner(resSpinner, acceptedResIndex)
                            refreshBadges()
                        },
                    )
                } else {
                    acceptedResIndex = position
                    refreshBadges()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        val presetListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressSelection) return
                refreshBadges()
                if (position == acceptedPresetIndex) return
                val oldResolution = profiles[acceptedResIndex].key
                val oldPreset = presets[acceptedPresetIndex].key
                val newResolution = profiles[acceptedResIndex].key
                val newPreset = presets[position].key
                if (DeviceSpecHelper.requiresWarning(device, oldResolution, oldPreset, newResolution, newPreset)) {
                    showWarning(
                        acceptedResIndex,
                        position,
                        onConfirmed = {
                            acceptedPresetIndex = position
                            refreshBadges()
                        },
                        onCancelled = {
                            selectSpinner(presetSpinner, acceptedPresetIndex)
                            refreshBadges()
                        },
                    )
                } else {
                    acceptedPresetIndex = position
                    refreshBadges()
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        resSpinner.onItemSelectedListener = resListener
        presetSpinner.onItemSelectedListener = presetListener
        refreshBadges()

        val mainHandler = Handler(Looper.getMainLooper())
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Pengaturan Video")
            .setView(view)
            .setPositiveButton("Simpan", null)
            .setNegativeButton("Batal", null)
            .create()

        dialog.setOnShowListener {
            suppressSelection = false
            refreshBadges()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newResolution = profiles[acceptedResIndex].key
                val newPreset = presets[acceptedPresetIndex].key
                val payload = JSONObject()
                    .put("video_resolution", newResolution)
                    .put("video_preset", newPreset)
                    .toString()
                val positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                positive.isEnabled = false
                Thread {
                    val raw = try {
                        bridge.saveConfig(payload)
                    } catch (t: Throwable) {
                        JSONObject().put("ok", false).put("error", t.message ?: "gagal menyimpan").toString()
                    }
                    mainHandler.post {
                        if (dialog.isShowing) {
                            positive.isEnabled = true
                        }
                        val obj = try {
                            JSONObject(raw)
                        } catch (e: Exception) {
                            JSONObject().put("ok", false).put("error", raw)
                        }
                        if (obj.optBoolean("ok", false)) {
                            Toast.makeText(activity, "Pengaturan disimpan", Toast.LENGTH_SHORT).show()
                            if (dialog.isShowing) dialog.dismiss()
                        } else {
                            val message = obj.optString("error", "gagal menyimpan pengaturan")
                            Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
        }
        dialog.show()

        // Load yt-dlp version + updater status off the UI thread.
        ytdlpVersionText.text = "yt-dlp: memuat versi..."
        Thread {
            val version = try {
                bridge.ytdlpVersion()
            } catch (t: Throwable) {
                "unknown"
            }
            mainHandler.post {
                if (!dialog.isShowing) return@post
                ytdlpVersionText.text = "Versi yt-dlp aktif: $version"
            }
        }.start()

        fun setUpdaterBusy(busy: Boolean) {
            updateButton.isEnabled = !busy
            resetButton.isEnabled = !busy
        }

        updateButton.setOnClickListener {
            setUpdaterBusy(true)
            ytdlpStatusText.text = "Memeriksa pembaruan yt-dlp..."
            Thread {
                val result = YtDlpUpdater.update(activity.applicationContext, bridge)
                mainHandler.post {
                    if (!dialog.isShowing) return@post
                    setUpdaterBusy(false)
                    ytdlpStatusText.text = result.message
                    val version = result.version
                    if (!version.isNullOrBlank()) {
                        ytdlpVersionText.text = "Versi yt-dlp aktif: $version"
                    }
                    if (result.ok && result.message.contains("diperbarui")) {
                        Toast.makeText(activity, result.message, Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }

        resetButton.setOnClickListener {
            setUpdaterBusy(true)
            ytdlpStatusText.text = "Mengembalikan yt-dlp bawaan APK..."
            Thread {
                val result = YtDlpUpdater.reset(activity.applicationContext, bridge)
                mainHandler.post {
                    if (!dialog.isShowing) return@post
                    setUpdaterBusy(false)
                    ytdlpStatusText.text = result.message
                    if (!result.version.isNullOrBlank()) {
                        ytdlpVersionText.text = "Versi yt-dlp aktif: ${result.version}"
                    }
                    Toast.makeText(activity, result.message, Toast.LENGTH_LONG).show()
                }
            }.start()
        }
    }

    private fun renderBadge(view: TextView, status: FitStatus) {
        val color = when (status) {
            FitStatus.COCOK -> Color.parseColor("#6EE7A8")
            FitStatus.BERAT -> Color.parseColor("#FFC857")
            FitStatus.DI_BAWAH_SPEK -> Color.parseColor("#FF6B6B")
        }
        view.text = status.label
        view.setTextColor(color)
        val background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f
            setColor(Color.TRANSPARENT)
            setStroke(2, color)
        }
        view.background = background
    }
}
