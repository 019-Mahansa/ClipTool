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

    fun show(activity: Activity, bridge: PythonBridge, language: String = "en") {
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
        val resolutionLabel = view.findViewById<TextView>(R.id.resolution_label)
        val presetLabel = view.findViewById<TextView>(R.id.preset_label)
        val subtitleNote = view.findViewById<TextView>(R.id.subtitle_android_note)
        val ytdlpHeading = view.findViewById<TextView>(R.id.ytdlp_heading)
        val resSpinner = view.findViewById<Spinner>(R.id.res_spinner)
        val resStatus = view.findViewById<TextView>(R.id.res_status)
        val presetSpinner = view.findViewById<Spinner>(R.id.preset_spinner)
        val presetStatus = view.findViewById<TextView>(R.id.preset_status)
        val sysreqLink = view.findViewById<TextView>(R.id.sysreq_link)
        val saveSettingsButton = view.findViewById<Button>(R.id.save_settings)
        val ytdlpVersionText = view.findViewById<TextView>(R.id.ytdlp_version)
        val ytdlpStatusText = view.findViewById<TextView>(R.id.ytdlp_status)
        val updateButton = view.findViewById<Button>(R.id.update_ytdlp)
        val resetButton = view.findViewById<Button>(R.id.reset_ytdlp)
        val appUpdateHeading = view.findViewById<TextView>(R.id.app_update_heading)
        val appVersionText = view.findViewById<TextView>(R.id.app_version_text)
        val appUpdateStatus = view.findViewById<TextView>(R.id.app_update_status)
        val checkAppUpdateButton = view.findViewById<Button>(R.id.check_app_update)
        val installAppUpdateButton = view.findViewById<Button>(R.id.install_app_update)

        fun text(key: String) = UiStrings.text(key, language)

        resolutionLabel.text = text("resolution_label")
        presetLabel.text = text("preset_label")
        subtitleNote.text = text("subtitle_android_note")
        ytdlpHeading.text = text("ytdlp_heading")
        resetButton.text = text("ytdlp_reset")
        appUpdateHeading.text = text("update_app_heading")
        appVersionText.text = String.format(
            text("app_version"),
            AppUpdateManager.installedVersion(activity),
        )
        checkAppUpdateButton.text = text("check_app_update")
        saveSettingsButton.text = text("save")
        sysreqLink.text = text("system_requirements_link")
        sysreqLink.paintFlags = sysreqLink.paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
        sysreqLink.setOnClickListener {
            AlertDialog.Builder(activity)
                .setTitle(text("system_requirements_title"))
                .setMessage(DeviceSpecHelper.systemRequirementsText(language))
                .setPositiveButton(text("close"), null)
                .show()
        }

        deviceSpecText.text = String.format(
            text("device_specs"), DeviceSpecHelper.specShortText(device, language),
        )

        val profiles = DeviceSpecHelper.VIDEO_PROFILES
        val presets = DeviceSpecHelper.ENCODER_PRESETS
        val resAdapter = ArrayAdapter(
            activity,
            android.R.layout.simple_spinner_item,
            profiles.map { UiStrings.profileLabel(it, language) },
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        val presetAdapter = ArrayAdapter(
            activity,
            android.R.layout.simple_spinner_item,
            presets.map { UiStrings.presetLabel(it, language) },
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
            renderBadge(resStatus, resFit, language)
            renderBadge(presetStatus, presetFit, language)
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
                .setTitle(text("warning_title"))
                .setMessage(
                    DeviceSpecHelper.warningMessage(device, newProfile.key, newPreset.key, language)
                )
                .setNegativeButton(text("cancel")) { _, _ -> onCancelled() }
                .setPositiveButton(text("warning_confirm")) { _, _ ->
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
            .setTitle(text("settings_title"))
            .setView(view)
            .setNegativeButton(text("cancel"), null)
            .create()

        fun showUpdateButton(info: AppUpdateInfo) {
            appUpdateStatus.text = String.format(text("app_update_available"), info.version)
            installAppUpdateButton.visibility = View.VISIBLE
            installAppUpdateButton.text = String.format(text("update_to_version"), info.version)
            installAppUpdateButton.setOnClickListener {
                if (dialog.isShowing) dialog.dismiss()
                (activity as? MainActivity)?.beginAppUpdate(info)
            }
        }

        AppUpdateManager.cachedUpdate(activity)?.let { showUpdateButton(it) }

        checkAppUpdateButton.setOnClickListener {
            checkAppUpdateButton.isEnabled = false
            appUpdateStatus.text = text("checking_app_update")
            installAppUpdateButton.visibility = View.GONE
            Thread {
                var info: AppUpdateInfo? = null
                var failed = false
                try {
                    info = AppUpdateManager.fetchUpdate(activity.applicationContext)
                } catch (_: Throwable) {
                    failed = true
                }
                mainHandler.post {
                    if (!dialog.isShowing) return@post
                    checkAppUpdateButton.isEnabled = true
                    if (failed) {
                        appUpdateStatus.text = text("app_update_failed")
                        installAppUpdateButton.visibility = View.GONE
                    } else if (info == null) {
                        appUpdateStatus.text = String.format(
                            text("app_up_to_date"),
                            AppUpdateManager.installedVersion(activity),
                        )
                        installAppUpdateButton.visibility = View.GONE
                    } else {
                        AppUpdateManager.savePending(activity.applicationContext, info)
                        (activity as? MainActivity)?.presentAppUpdate(info)
                        showUpdateButton(info)
                    }
                }
            }.start()
        }

        dialog.setOnShowListener {
            suppressSelection = false
            refreshBadges()
            saveSettingsButton.setOnClickListener {
                val newResolution = profiles[acceptedResIndex].key
                val newPreset = presets[acceptedPresetIndex].key
                val payload = JSONObject()
                    .put("video_resolution", newResolution)
                    .put("video_preset", newPreset)
                    .toString()
                saveSettingsButton.isEnabled = false
                Thread {
                    val raw = try {
                        bridge.saveConfig(payload)
                    } catch (t: Throwable) {
                        JSONObject().put("ok", false).put("error", t.message ?: text("saving_error")).toString()
                    }
                    mainHandler.post {
                        if (dialog.isShowing) {
                            saveSettingsButton.isEnabled = true
                        }
                        val obj = try {
                            JSONObject(raw)
                        } catch (e: Exception) {
                            JSONObject().put("ok", false).put("error", raw)
                        }
                        if (obj.optBoolean("ok", false)) {
                            Toast.makeText(activity, text("saved"), Toast.LENGTH_SHORT).show()
                            if (dialog.isShowing) dialog.dismiss()
                        } else {
                            val message = obj.optString("error").ifBlank { text("saving_error") }
                            Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
        }
        dialog.show()

        // Load yt-dlp version + updater status off the UI thread.
        ytdlpVersionText.text = text("loading_version")
        Thread {
            val version = try {
                bridge.ytdlpVersion()
            } catch (t: Throwable) {
                "unknown"
            }
            mainHandler.post {
                if (!dialog.isShowing) return@post
                ytdlpVersionText.text = String.format(text("active_version"), version)
            }
        }.start()

        fun setUpdaterBusy(busy: Boolean) {
            updateButton.isEnabled = !busy
            resetButton.isEnabled = !busy
        }

        updateButton.setOnClickListener {
            setUpdaterBusy(true)
            ytdlpStatusText.text = text("checking_update")
            Thread {
                val result = YtDlpUpdater.update(activity.applicationContext, bridge, language)
                mainHandler.post {
                    if (!dialog.isShowing) return@post
                    setUpdaterBusy(false)
                    ytdlpStatusText.text = result.message
                    val version = result.version
                    if (!version.isNullOrBlank()) {
                        ytdlpVersionText.text = String.format(text("active_version"), version)
                    }
                    if (result.ok && (result.message.contains("diperbarui") || result.message.contains("updated"))) {
                        Toast.makeText(activity, result.message, Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }

        resetButton.setOnClickListener {
            setUpdaterBusy(true)
            ytdlpStatusText.text = text("resetting_ytdlp")
            Thread {
                val result = YtDlpUpdater.reset(activity.applicationContext, bridge, language)
                mainHandler.post {
                    if (!dialog.isShowing) return@post
                    setUpdaterBusy(false)
                    ytdlpStatusText.text = result.message
                    if (!result.version.isNullOrBlank()) {
                        ytdlpVersionText.text = String.format(text("active_version"), result.version)
                    }
                    Toast.makeText(activity, result.message, Toast.LENGTH_LONG).show()
                }
            }.start()
        }
    }

    private fun renderBadge(view: TextView, status: FitStatus, language: String) {
        val color = when (status) {
            FitStatus.COCOK -> Color.parseColor("#6EE7A8")
            FitStatus.BERAT -> Color.parseColor("#FFC857")
            FitStatus.DI_BAWAH_SPEK -> Color.parseColor("#FF6B6B")
        }
        view.text = DeviceSpecHelper.fitStatusLabel(status, language)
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
