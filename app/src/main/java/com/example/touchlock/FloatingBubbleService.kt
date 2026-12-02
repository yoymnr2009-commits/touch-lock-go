package com.example.touchlock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class FloatingBubbleService : Service() {

    companion object {
        const val ACTION_LOCK_STATE_CHANGED = "com.example.touchlock.ACTION_LOCK_STATE_CHANGED"
        const val EXTRA_IS_LOCKED = "extra_is_locked"
    }

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: SharedPreferences
    private var bubbleView: FrameLayout? = null
    private var bubbleIcon: ImageView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var isOverlayLocked = false

    private val lockStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_LOCK_STATE_CHANGED) {
                isOverlayLocked = intent.getBooleanExtra(EXTRA_IS_LOCKED, false)
                applyVisibilityState()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences("touch_lock_prefs", Context.MODE_PRIVATE)
        createNotificationChannel()
        startForeground(102, buildNotification())

        val filter = IntentFilter(ACTION_LOCK_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(lockStateReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(lockStateReceiver, filter)
        }

        showBubble()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.hasExtra(EXTRA_IS_LOCKED) == true) {
            isOverlayLocked = intent.getBooleanExtra(EXTRA_IS_LOCKED, false)
        }
        if (bubbleView != null && bubbleParams != null) {
            applyBubbleStyleSizeAndPosition()
            applyVisibilityState()
            try {
                windowManager.updateViewLayout(bubbleView, bubbleParams)
            } catch (_: Exception) {
            }
        } else if (Settings.canDrawOverlays(this)) {
            showBubble()
        }
        return START_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (bubbleView != null && bubbleParams != null) {
            applyBubbleStyleSizeAndPosition()
            applyVisibilityState()
            try {
                windowManager.updateViewLayout(bubbleView, bubbleParams)
            } catch (_: Exception) {
            }
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt().coerceAtLeast(24)
    }

    private fun isLandscape(): Boolean {
        return resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }

    private fun applyVisibilityState() {
        val hideWhenLocked = prefs.getBoolean("hide_bubble_when_locked", true)
        val shouldHide = isOverlayLocked && hideWhenLocked
        bubbleView?.visibility = if (shouldHide) View.GONE else View.VISIBLE
    }

    private fun applyBubbleStyleSizeAndPosition() {
        val params = bubbleParams ?: return
        val sizeDp = prefs.getInt("bubble_size_dp", 48).coerceIn(32, 96)
        val px = dpToPx(sizeDp)
        params.width = px
        params.height = px

        val opacityPct = prefs.getInt("bubble_opacity_pct", 90).coerceIn(15, 100)
        bubbleIcon?.alpha = opacityPct / 100f

        val iconStyle = prefs.getString("bubble_icon_style", "gb_lock") ?: "gb_lock"
        val resId = if (iconStyle == "classic_lock") R.drawable.ic_lock else R.drawable.ic_gb_lock
        bubbleIcon?.setImageResource(resId)

        val keyX = if (isLandscape()) "bubble_x_land" else "bubble_x_port"
        val keyY = if (isLandscape()) "bubble_y_land" else "bubble_y_port"

        val defaultX = dpToPx(12)
        val defaultY = if (isLandscape()) dpToPx(72) else dpToPx(240)

        params.x = prefs.getInt(keyX, defaultX)
        params.y = prefs.getInt(keyY, defaultY)
    }

    private fun saveCurrentPosition(x: Int, y: Int) {
        val keyX = if (isLandscape()) "bubble_x_land" else "bubble_x_port"
        val keyY = if (isLandscape()) "bubble_y_land" else "bubble_y_port"
        prefs.edit().putInt(keyX, x).putInt(keyY, y).apply()
    }

    private fun showBubble() {
        if (bubbleView != null) return
        if (!Settings.canDrawOverlays(this)) return

        val params = WindowManager.LayoutParams(
            dpToPx(48),
            dpToPx(48),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        bubbleParams = params

        val container = FrameLayout(this).apply {
            background = null
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
        }

        val icon = ImageView(this).apply {
            setImageResource(R.drawable.ic_gb_lock)
            val pad = dpToPx(8)
            setPadding(pad, pad, pad, pad)
        }
        bubbleIcon = icon

        container.addView(
            icon,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        applyBubbleStyleSizeAndPosition()
        applyVisibilityState()

        var downRawX = 0f
        var downRawY = 0f
        var initialX = 0
        var initialY = 0
        var moved = false

        container.setOnTouchListener { v, event ->
            val locked = prefs.getBoolean("bubble_position_locked", false)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    initialX = params.x
                    initialY = params.y
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (locked) {
                        true
                    } else {
                        val dx = (event.rawX - downRawX).toInt()
                        val dy = (event.rawY - downRawY).toInt()
                        if (abs(dx) > 8 || abs(dy) > 8) {
                            moved = true
                        }
                        if (moved) {
                            params.x = initialX + dx
                            params.y = initialY + dy
                            try {
                                windowManager.updateViewLayout(container, params)
                            } catch (_: Exception) {
                            }
                        }
                        true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (moved && !locked) {
                        saveCurrentPosition(params.x, params.y)
                    } else {
                        v.performClick()
                    }
                    true
                }
                else -> false
            }
        }

        container.setOnClickListener {
            val intent = Intent(this, LockOverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        }

        bubbleView = container
        windowManager.addView(container, params)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "touch_bubble_channel",
                "כפתור נעילת מגע",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, "touch_bubble_channel")
            .setContentTitle("כפתור נעילת מגע פעיל")
            .setContentText("נגיעה מפעילה נעילת מגע")
            .setSmallIcon(R.drawable.ic_gb_lock)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(lockStateReceiver)
        } catch (_: Exception) {
        }
        bubbleView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        bubbleView = null
        bubbleIcon = null
        bubbleParams = null
        super.onDestroy()
    }
}
