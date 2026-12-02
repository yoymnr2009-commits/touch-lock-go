package com.example.touchlock

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        val btnOverlayPerm = findViewById<Button>(R.id.btnOverlayPerm)
        val btnSettingsPerm = findViewById<Button>(R.id.btnSettingsPerm)
        val btnStartLock = findViewById<Button>(R.id.btnStartLock)

        btnOverlayPerm.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }

        btnSettingsPerm.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        }

        btnStartLock.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
                return@setOnClickListener
            }
            ContextCompat.startForegroundService(
                this,
                Intent(this, LockOverlayService::class.java)
            )
        }
    }

    override fun onResume() {
        super.onResume()
        val overlayOk = Settings.canDrawOverlays(this)
        val writeOk = Settings.System.canWrite(this)
        val opacityPct = getSharedPreferences("touch_lock_prefs", Context.MODE_PRIVATE)
            .getInt("overlay_opacity_pct", 100)

        tvStatus.text = buildString {
            append("הצגה מעל אפליקציות: ")
            append(if (overlayOk) "מאושר" else "נדרש אישור")
            append("\nשינוי בהירות וזמן מסך: ")
            append(if (writeOk) "מאושר" else "נדרש אישור")
            append("\nסמיכות החלון השחור: $opacityPct%")
        }
    }
}
