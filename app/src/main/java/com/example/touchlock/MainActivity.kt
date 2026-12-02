package com.example.touchlock

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        prefs = getSharedPreferences("touch_lock_prefs", Context.MODE_PRIVATE)

        val btnToggleLock = findViewById<Button>(R.id.btnToggleLock)
        val switchBubble = findViewById<Switch>(R.id.switchFloatingBubble)
        val switchLockPos = findViewById<Switch>(R.id.switchLockBubblePos)
        val switchBubbleLockHint = findViewById<Switch>(R.id.switchBubbleLockHint)
        val switchHideWhenLocked = findViewById<Switch>(R.id.switchHideBubbleWhenLocked)
        val switchRestoreOnUnlock = findViewById<Switch>(R.id.switchRestoreOnUnlock)
        val tvSizeLabel = findViewById<TextView>(R.id.tvBubbleSizeLabel)
        val seekSize = findViewById<SeekBar>(R.id.seekBubbleSize)
        val btnResetPos = findViewById<Button>(R.id.btnResetBubblePos)
        val btnOverlayPerm = findViewById<Button>(R.id.btnOverlayPerm)
        val btnWriteSettingsPerm = findViewById<Button>(R.id.btnWriteSettingsPerm)

        val savedSize = prefs.getInt("bubble_size_dp", 52).coerceIn(36, 96)
        tvSizeLabel.text = "גודל כפתור צף: ${savedSize}dp"
        seekSize.progress = savedSize - 36

        switchBubble.isChecked = prefs.getBoolean("bubble_enabled", false)
        switchLockPos.isChecked = prefs.getBoolean("bubble_position_locked", false)
        switchBubbleLockHint.isChecked = prefs.getBoolean("bubble_lock_visual_hint", true)
        switchHideWhenLocked.isChecked = prefs.getBoolean("hide_bubble_when_locked", true)
        switchRestoreOnUnlock.isChecked = prefs.getBoolean("restore_system_on_unlock", false)

        btnToggleLock.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                requestOverlayPermission()
                return@setOnClickListener
            }
            val intent = Intent(this, LockOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }

        switchBubble.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked && !Settings.canDrawOverlays(this)) {
                switchBubble.isChecked = false
                requestOverlayPermission()
                return@setOnCheckedChangeListener
            }
            prefs.edit().putBoolean("bubble_enabled", isChecked).apply()
            val intent = Intent(this, FloatingBubbleService::class.java)
            if (isChecked) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(intent)
                } else {
                    startService(intent)
                }
            } else {
                stopService(intent)
            }
        }

        switchLockPos.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("bubble_position_locked", isChecked).apply()
            notifyBubbleUpdated()
            Toast.makeText(
                this,
                if (isChecked) "מיקום הכפתור הצף ננעל" else "מיקום הכפתור הצף שוחרר לגרירה",
                Toast.LENGTH_SHORT
            ).show()
        }

        switchBubbleLockHint.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("bubble_lock_visual_hint", isChecked).apply()
            notifyBubbleUpdated()
        }

        switchHideWhenLocked.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("hide_bubble_when_locked", isChecked).apply()
        }

        switchRestoreOnUnlock.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("restore_system_on_unlock", isChecked).apply()
        }

        seekSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                val sizeDp = progress + 36
                tvSizeLabel.text = "גודל כפתור צף: ${sizeDp}dp"
                prefs.edit().putInt("bubble_size_dp", sizeDp).apply()
                if (prefs.getBoolean("bubble_enabled", false)) {
                    notifyBubbleUpdated()
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        btnResetPos.setOnClickListener {
            prefs.edit()
                .remove("bubble_x_port")
                .remove("bubble_y_port")
                .remove("bubble_x_land")
                .remove("bubble_y_land")
                .apply()
            notifyBubbleUpdated()
            Toast.makeText(this, "מיקום הכפתור הצף אופס", Toast.LENGTH_SHORT).show()
        }

        btnOverlayPerm.setOnClickListener { requestOverlayPermission() }
        btnWriteSettingsPerm.setOnClickListener { requestWriteSettingsPermission() }
    }

    private fun notifyBubbleUpdated() {
        if (!prefs.getBoolean("bubble_enabled", false)) return
        val intent = Intent(this, FloatingBubbleService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun requestOverlayPermission() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun requestWriteSettingsPermission() {
        val intent = Intent(
            Settings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }
}
