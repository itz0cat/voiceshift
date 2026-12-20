package com.voiceshift.mod.ui

import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import com.voiceshift.mod.R
import com.voiceshift.mod.config.ConfigContract
import com.voiceshift.mod.config.ConfigProvider
import com.voiceshift.mod.config.VoicePreset
import com.voiceshift.mod.config.VoiceShiftConfig

class MainActivity : AppCompatActivity() {

    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var statusDetail: TextView
    private lateinit var masterSwitch: SwitchMaterial
    private lateinit var presetSpinner: Spinner
    private lateinit var pitchValue: TextView
    private lateinit var pitchSeekBar: SeekBar
    private lateinit var formantValue: TextView
    private lateinit var formantSeekBar: SeekBar

    private val handler = Handler(Looper.getMainLooper())
    private var suppressCallbacks = false

    private val heartbeatObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            updateHeartbeatUi()
        }
    }

    private val statusRefreshRunnable = object : Runnable {
        override fun run() {
            updateHeartbeatUi()
            handler.postDelayed(this, 2_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusDot = findViewById(R.id.statusDot)
        statusText = findViewById(R.id.statusText)
        statusDetail = findViewById(R.id.statusDetail)
        masterSwitch = findViewById(R.id.masterSwitch)
        presetSpinner = findViewById(R.id.presetSpinner)
        pitchValue = findViewById(R.id.pitchValue)
        pitchSeekBar = findViewById(R.id.pitchSeekBar)
        formantValue = findViewById(R.id.formantValue)
        formantSeekBar = findViewById(R.id.formantSeekBar)

        val presets = VoicePreset.entries
        presetSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            presets.map { it.label }
        )

        loadInitialConfig()
        bindListeners()
        updateHeartbeatUi()
    }

    override fun onStart() {
        super.onStart()
        contentResolver.registerContentObserver(
            ConfigContract.HEARTBEAT_URI,
            false,
            heartbeatObserver
        )
        handler.post(statusRefreshRunnable)
    }

    override fun onStop() {
        super.onStop()
        contentResolver.unregisterContentObserver(heartbeatObserver)
        handler.removeCallbacks(statusRefreshRunnable)
    }

    private fun loadInitialConfig() {
        val cfg = ConfigProvider.readSettingsLocal(this)
        suppressCallbacks = true
        masterSwitch.isChecked = cfg.enabled
        val presetIndex = VoicePreset.entries.indexOfFirst { it.id == cfg.presetId }.coerceAtLeast(0)
        presetSpinner.setSelection(presetIndex)
        pitchSeekBar.progress = pitchToProgress(cfg.pitchSemitones)
        formantSeekBar.progress = formantToProgress(cfg.formantShift)
        updateLabels(cfg.pitchSemitones, cfg.formantShift)
        suppressCallbacks = false
    }

    private fun bindListeners() {
        masterSwitch.setOnCheckedChangeListener { _, _ ->
            if (!suppressCallbacks) saveCurrentConfig()
        }

        presetSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressCallbacks) return
                val preset = VoicePreset.entries[position]
                suppressCallbacks = true
                pitchSeekBar.progress = pitchToProgress(preset.defaultPitch)
                formantSeekBar.progress = formantToProgress(preset.defaultFormant)
                updateLabels(preset.defaultPitch, preset.defaultFormant)
                suppressCallbacks = false
                saveCurrentConfig()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        pitchSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (suppressCallbacks) return
                updateLabels(progressToPitch(progress), progressToFormant(formantSeekBar.progress))
                if (fromUser) saveCurrentConfig()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (!suppressCallbacks) saveCurrentConfig()
            }
        })

        formantSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (suppressCallbacks) return
                updateLabels(progressToPitch(pitchSeekBar.progress), progressToFormant(progress))
                if (fromUser) saveCurrentConfig()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (!suppressCallbacks) saveCurrentConfig()
            }
        })
    }

    private fun saveCurrentConfig() {
        val preset = VoicePreset.entries[presetSpinner.selectedItemPosition]
        val cfg = VoiceShiftConfig(
            enabled = masterSwitch.isChecked,
            presetId = preset.id,
            pitchSemitones = progressToPitch(pitchSeekBar.progress),
            formantShift = progressToFormant(formantSeekBar.progress)
        )
        ConfigProvider.writeSettings(this, cfg)
    }

    private fun updateHeartbeatUi() {
        val (ts, detail) = ConfigProvider.readHeartbeatLocal(this)
        val active = ts > 0L && (System.currentTimeMillis() - ts) <= ConfigContract.HEARTBEAT_TIMEOUT_MS
        if (active) {
            statusDot.setBackgroundColor(ContextCompat.getColor(this, R.color.status_ok))
            statusText.setText(R.string.status_active)
            if (detail.isNotBlank()) {
                statusDetail.text = detail
                statusDetail.visibility = View.VISIBLE
            } else {
                statusDetail.visibility = View.GONE
            }
        } else {
            statusDot.setBackgroundColor(ContextCompat.getColor(this, R.color.status_wait))
            statusText.setText(R.string.status_waiting)
            statusDetail.visibility = View.GONE
        }
    }

    private fun updateLabels(pitch: Float, formant: Float) {
        pitchValue.text = String.format("%+.1f st", pitch)
        formantValue.text = String.format("%+.1f", formant)
    }

    private fun pitchToProgress(pitch: Float): Int = ((pitch + 12f) * 2f).toInt().coerceIn(0, 48)
    private fun progressToPitch(progress: Int): Float = (progress / 2f) - 12f

    private fun formantToProgress(formant: Float): Int = ((formant + 6f) * 2f).toInt().coerceIn(0, 24)
    private fun progressToFormant(progress: Int): Float = (progress / 2f) - 6f
}
