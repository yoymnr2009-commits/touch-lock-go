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
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.app.NotificationCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot

class LockOverlayService : Service() {

    private enum class ActiveControl { NONE, BRIGHTNESS, OPACITY, TIMEOUT }

    private lateinit var windowManager: WindowManager
    private lateinit var prefs: SharedPreferences
    private var overlayView: View? = null
    private var activeControl = ActiveControl.NONE

    private val brightnessSteps = listOf(0, 25, 50, 75, 100)

    private val handler = Handler(Looper.getMainLooper())
    private val clockRunnable = object : Runnable {
        override fun run() {
            updateClockAndDate()
            handler.postDelayed(this, 1000L)
        }
    }

    private val timeoutOptions = listOf(
        0 to "אף פעם",
        15_000 to "15 שניות",
        30_000 to "30 שניות",
        120_000 to "2 דקות",
        180_000 to "3 דקות",
        600_000 to "10 דקות"
    )

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateBattery(intent)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        prefs = getSharedPreferences("touch_lock_prefs", Context.MODE_PRIVATE)
        createNotificationChannel()
        startForeground(101, buildNotification())
        notifyBubbleLockState(true)
        showOverlay()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlayView?.let { applyOrientationLayout(it, newConfig.orientation) }
    }

    private fun notifyBubbleLockState(locked: Boolean) {
        val broadcast = Intent(FloatingBubbleService.ACTION_LOCK_STATE_CHANGED).apply {
            putExtra(FloatingBubbleService.EXTRA_IS_LOCKED, locked)
            setPackage(packageName)
        }
        sendBroadcast(broadcast)
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun isAutoBrightnessEnabled(): Boolean {
        return try {
            Settings.System.getInt(
                contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            ) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        } catch (_: Exception) {
            false
        }
    }

    private fun applyOrientationLayout(rootView: View, orientation: Int) {
        val topStatus = rootView.findViewById<LinearLayout>(R.id.topStatusContainer) ?: return
        val lockArea = rootView.findViewById<FrameLayout>(R.id.lockDragArea) ?: return
        val bottomBar = rootView.findViewById<LinearLayout>(R.id.bottomControlsContainer) ?: return
        val sliderPanel = rootView.findViewById<LinearLayout>(R.id.sliderPanel) ?: return
        val tvClock = rootView.findViewById<TextView>(R.id.tvClock)

        val isLandscape = orientation == Configuration.ORIENTATION_LANDSCAPE

        val topParams = topStatus.layoutParams as FrameLayout.LayoutParams
        val lockParams = lockArea.layoutParams as FrameLayout.LayoutParams
        val bottomParams = bottomBar.layoutParams as FrameLayout.LayoutParams
        val sliderParams = sliderPanel.layoutParams as FrameLayout.LayoutParams

        if (isLandscape) {
            topParams.gravity = Gravity.TOP or Gravity.START
            topParams.width = FrameLayout.LayoutParams.WRAP_CONTENT
            topStatus.gravity = Gravity.START
            topStatus.setPadding(dpToPx(36), dpToPx(24), dpToPx(16), dpToPx(8))
            tvClock?.textSize = 38f

            lockParams.gravity = Gravity.CENTER_VERTICAL or Gravity.END
            lockParams.marginEnd = dpToPx(44)
            lockParams.bottomMargin = dpToPx(12)

            bottomParams.gravity = Gravity.BOTTOM or Gravity.START
            bottomParams.width = FrameLayout.LayoutParams.WRAP_CONTENT
            bottomBar.setPadding(dpToPx(28), dpToPx(4), dpToPx(16), dpToPx(18))

            sliderParams.width = dpToPx(320)
            sliderParams.gravity = Gravity.BOTTOM or Gravity.START
            sliderParams.marginStart = dpToPx(28)
            sliderParams.bottomMargin = dpToPx(84)
        } else {
            topParams.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topParams.width = FrameLayout.LayoutParams.MATCH_PARENT
            topStatus.gravity = Gravity.CENTER_HORIZONTAL
            topStatus.setPadding(dpToPx(24), dpToPx(52), dpToPx(24), dpToPx(8))
            tvClock?.textSize = 54f

            lockParams.gravity = Gravity.CENTER
            lockParams.marginEnd = 0
            lockParams.bottomMargin = 0

            bottomParams.gravity = Gravity.BOTTOM
            bottomParams.width = FrameLayout.LayoutParams.MATCH_PARENT
            bottomBar.setPadding(dpToPx(16), dpToPx(4), dpToPx(16), dpToPx(44))

            sliderParams.width = FrameLayout.LayoutParams.MATCH_PARENT
            sliderParams.gravity = Gravity.BOTTOM
            sliderParams.marginStart = dpToPx(20)
            sliderParams.bottomMargin = dpToPx(132)
        }

        topStatus.layoutParams = topParams
        lockArea.layoutParams = lockParams
        bottomBar.layoutParams = bottomParams
        sliderPanel.layoutParams = sliderParams
    }

    private fun showOverlay() {
        if (overlayView != null) return

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        val view = LayoutInflater.from(this).inflate(R.layout.overlay_lock, null)
        overlayView = view
        applyOrientationLayout(view, resources.configuration.orientation)

        val root = view.findViewById<View>(R.id.overlayRoot)
        val tvClock = view.findViewById<TextView>(R.id.tvClock)
        val tvDate = view.findViewById<TextView>(R.id.tvDate)
        val lockDragArea = view.findViewById<View>(R.id.lockDragArea)
        val dragRing = view.findViewById<View>(R.id.dragRing)
        val ivLockIcon = view.findViewById<ImageView>(R.id.ivLockIcon)

        val sliderPanel = view.findViewById<LinearLayout>(R.id.sliderPanel)
        val tvSliderTitle = view.findViewById<TextView>(R.id.tvSliderTitle)
        val tvSliderValue = view.findViewById<TextView>(R.id.tvSliderValue)
        val seekBar = view.findViewById<SeekBar>(R.id.seekBarControl)

        val btnBrightness = view.findViewById<View>(R.id.btnBrightness)
        val btnOpacity = view.findViewById<View>(R.id.btnOpacity)
        val btnTimeout = view.findViewById<View>(R.id.btnTimeout)

        val tvBrightnessVal = view.findViewById<TextView>(R.id.tvBrightnessVal)
        val tvOpacityVal = view.findViewById<TextView>(R.id.tvOpacityVal)
        val tvTimeoutVal = view.findViewById<TextView>(R.id.tvTimeoutVal)

        val adaptiveToggleBtn = Button(this).apply {
            textSize = 12f
            setAllCaps(false)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpToPx(10)
            }
            layoutParams = lp
        }
        if (adaptiveToggleBtn.parent == null) {
            sliderPanel.addView(adaptiveToggleBtn)
        }

        val savedOpacityPct = prefs.getInt("overlay_opacity_pct", 100).coerceIn(10, 100)
        applyOverlayOpacity(root, tvOpacityVal, savedOpacityPct)

        val initialStepIdx = findClosestBrightnessStepIndex(readBrightnessPct())
        tvBrightnessVal.text = formatBrightnessLabel(brightnessSteps[initialStepIdx])
        tvTimeoutVal.text = timeoutOptions[findClosestTimeoutIndex(readScreenTimeoutMs())].second

        root.setOnClickListener {
            if (sliderPanel.visibility == View.VISIBLE) {
                sliderPanel.visibility = View.GONE
                activeControl = ActiveControl.NONE
            }
        }

        fun refreshAdaptiveButtonText() {
            val autoOn = isAutoBrightnessEnabled()
            adaptiveToggleBtn.text = if (autoOn) {
                "בהירות דינמית: פעילה (לחץ לכיבוי)"
            } else {
                "בהירות דינמית: כבויה (לחץ להפעלה)"
            }
        }

        fun openControl(control: ActiveControl) {
            if (activeControl == control && sliderPanel.visibility == View.VISIBLE) {
                sliderPanel.visibility = View.GONE
                activeControl = ActiveControl.NONE
                return
            }
            activeControl = control
            sliderPanel.visibility = View.VISIBLE
            seekBar.setOnSeekBarChangeListener(null)

            when (control) {
                ActiveControl.BRIGHTNESS -> {
                    val idx = findClosestBrightnessStepIndex(readBrightnessPct())
                    val pct = brightnessSteps[idx]
                    tvSliderTitle.text = "רמת בהירות (קפיצות של 25%)"
                    tvSliderValue.text = formatBrightnessLabel(pct)
                    seekBar.max = brightnessSteps.lastIndex
                    seekBar.progress = idx
                    adaptiveToggleBtn.visibility = View.VISIBLE
                    refreshAdaptiveButtonText()

                    adaptiveToggleBtn.setOnClickListener {
                        setAutoBrightnessEnabled(!isAutoBrightnessEnabled())
                        refreshAdaptiveButtonText()
                        val currentPct = brightnessSteps[seekBar.progress.coerceIn(0, brightnessSteps.lastIndex)]
                        tvBrightnessVal.text = formatBrightnessLabel(currentPct)
                        tvSliderValue.text = formatBrightnessLabel(currentPct)
                    }

                    seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                            val chosenPct = brightnessSteps[progress.coerceIn(0, brightnessSteps.lastIndex)]
                            tvSliderValue.text = formatBrightnessLabel(chosenPct)
                            tvBrightnessVal.text = formatBrightnessLabel(chosenPct)
                            if (fromUser) {
                                applyBrightnessStepPct(chosenPct)
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }

                ActiveControl.OPACITY -> {
                    adaptiveToggleBtn.visibility = View.GONE
                    val pct = prefs.getInt("overlay_opacity_pct", 100).coerceIn(10, 100)
                    tvSliderTitle.text = "סמיכות החלון השחור"
                    tvSliderValue.text = "$pct%"
                    seekBar.max = 90
                    seekBar.progress = pct - 10
                    seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                            val newPct = progress + 10
                            tvSliderValue.text = "$newPct%"
                            if (fromUser) {
                                prefs.edit().putInt("overlay_opacity_pct", newPct).apply()
                                applyOverlayOpacity(root, tvOpacityVal, newPct)
                            }
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }

                ActiveControl.TIMEOUT -> {
                    adaptiveToggleBtn.visibility = View.GONE
                    val idx = findClosestTimeoutIndex(readScreenTimeoutMs())
                    tvSliderTitle.text = "זמן קצוב לכיבוי מסך"
                    tvSliderValue.text = timeoutOptions[idx].second
                    seekBar.max = timeoutOptions.lastIndex
                    seekBar.progress = idx
                    seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                            val label = timeoutOptions[progress].second
                            tvSliderValue.text = label
                            tvTimeoutVal.text = label
                            if (fromUser) applyScreenTimeout(timeoutOptions[progress].first)
                        }
                        override fun onStartTrackingTouch(sb: SeekBar?) {}
                        override fun onStopTrackingTouch(sb: SeekBar?) {}
                    })
                }

                ActiveControl.NONE -> sliderPanel.visibility = View.GONE
            }
        }

        btnBrightness.setOnClickListener { openControl(ActiveControl.BRIGHTNESS) }
        btnOpacity.setOnClickListener { openControl(ActiveControl.OPACITY) }
        btnTimeout.setOnClickListener { openControl(ActiveControl.TIMEOUT) }

        var downX = 0f
        var downY = 0f
        lockDragArea.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    dragRing.animate().scaleX(1.38f).scaleY(1.38f).alpha(0.75f).setDuration(120).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downX).coerceIn(-95f, 95f)
                    val dy = (event.rawY - downY).coerceIn(-95f, 95f)
                    ivLockIcon.translationX = dx
                    ivLockIcon.translationY = dy
                    val dist = hypot(dx, dy)
                    val scale = 1.38f + (dist / 120f).coerceIn(0f, 0.55f)
                    dragRing.scaleX = scale
                    dragRing.scaleY = scale
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dist = hypot(ivLockIcon.translationX, ivLockIcon.translationY)
                    if (dist >= 65f) {
                        stopSelf()
                    } else {
                        ivLockIcon.animate().translationX(0f).translationY(0f).setDuration(150).start()
                        dragRing.animate().scaleX(1f).scaleY(1f).alpha(0.45f).setDuration(150).start()
                    }
                    v.performClick()
                    true
                }
                else -> false
            }
        }

        windowManager.addView(view, params)
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        updateBattery(registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
        handler.post(clockRunnable)
        updateClockAndDate(tvClock, tvDate)
    }

    private fun formatBrightnessLabel(pct: Int): String {
        return if (isAutoBrightnessEnabled()) "$pct% (דינמית)" else "$pct%"
    }

    private fun readBrightnessPct(): Int {
        return try {
            val raw = Settings.System.getInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            ((raw / 255f) * 100f).toInt().coerceIn(0, 100)
        } catch (_: Exception) {
            50
        }
    }

    private fun findClosestBrightnessStepIndex(currentPct: Int): Int {
        var bestIdx = 0
        var bestDiff = Int.MAX_VALUE
        brightnessSteps.forEachIndexed { idx, step ->
            val diff = kotlin.math.abs(step - currentPct)
            if (diff < bestDiff) {
                bestDiff = diff
                bestIdx = idx
            }
        }
        return bestIdx
    }

    private fun setAutoBrightnessEnabled(enabled: Boolean) {
        if (!Settings.System.canWrite(this)) return
        try {
            val mode = if (enabled) {
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            } else {
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            }
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, mode)
        } catch (_: Exception) {
        }
    }

    private fun applyBrightnessStepPct(pct: Int) {
        if (!Settings.System.canWrite(this)) return
        try {
            val wasAuto = isAutoBrightnessEnabled()
            val rawValue = ((pct.coerceIn(0, 100) / 100f) * 255f).toInt()
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, rawValue)
            if (wasAuto) {
                Settings.System.putInt(
                    contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                )
            }
        } catch (_: Exception) {
        }
    }

    private fun applyOverlayOpacity(root: View, tvOpacityVal: TextView, pct: Int) {
        val alphaByte = ((pct / 100f) * 255f).toInt().coerceIn(25, 255)
        root.setBackgroundColor(Color.argb(alphaByte, 0, 0, 0))
        tvOpacityVal.text = "$pct%"
    }

    private fun readScreenTimeoutMs(): Int {
        return try {
            Settings.System.getInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT)
        } catch (_: Exception) {
            180_000
        }
    }

    private fun applyScreenTimeout(timeoutMs: Int) {
        if (!Settings.System.canWrite(this)) return
        try {
            val effective = if (timeoutMs == 0) Int.MAX_VALUE else timeoutMs
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, effective)
        } catch (_: Exception) {
        }
    }

    private fun findClosestTimeoutIndex(currentMs: Int): Int {
        if (currentMs <= 0 || currentMs > 1_000_000) return 0
        var bestIdx = 0
        var bestDiff = Int.MAX_VALUE
        timeoutOptions.forEachIndexed { idx, pair ->
            if (pair.first > 0) {
                val diff = kotlin.math.abs(pair.first - currentMs)
                if (diff < bestDiff) {
                    bestDiff = diff
                    bestIdx = idx
                }
            }
        }
        return bestIdx
    }

    private fun updateClockAndDate(
        clockView: TextView? = overlayView?.findViewById(R.id.tvClock),
        dateView: TextView? = overlayView?.findViewById(R.id.tvDate)
    ) {
        val now = Date()
        val heLocale = Locale("he", "IL")
        val timeFmt = SimpleDateFormat("HH:mm", heLocale)
        val dateFmt = SimpleDateFormat("EEEE, d בMMMM", heLocale)
        clockView?.text = timeFmt.format(now)
        dateView?.text = dateFmt.format(now)
    }

    private fun updateBattery(intent: Intent?) {
        val tvBattery = overlayView?.findViewById<TextView>(R.id.tvBattery) ?: return
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        if (level >= 0 && scale > 0) {
            val pct = (level * 100) / scale
            tvBattery.text = if (charging) "סוללה $pct% ⚡" else "סוללה $pct%"
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "touch_lock_channel",
                "נעילת מגע",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, "touch_lock_channel")
            .setContentTitle("נעילת מגע פעילה")
            .setContentText("גרור את העיגול כדי לבטל נעילה")
            .setSmallIcon(R.drawable.ic_gb_lock)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        handler.removeCallbacks(clockRunnable)
        notifyBubbleLockState(false)
        try {
            unregisterReceiver(batteryReceiver)
        } catch (_: Exception) {
        }
        overlayView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        overlayView = null
        super.onDestroy()
    }
}
