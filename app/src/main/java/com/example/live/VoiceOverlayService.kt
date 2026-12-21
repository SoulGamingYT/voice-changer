package com.example.live

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Foreground service hosting the low-latency live voice engine and a sleek
 * draggable floating overlay bubble/panel for switching voices while gaming.
 */
class VoiceOverlayService : Service() {

    companion object {
        const val CHANNEL_ID = "voxmod_live_channel"
        const val NOTIF_ID = 4201
        const val ACTION_START_OVERLAY = "com.example.action.START_OVERLAY"
        const val ACTION_START_LIVE_ONLY = "com.example.action.START_LIVE_ONLY"
        const val ACTION_TOGGLE_LIVE = "com.example.action.TOGGLE_LIVE"
        const val ACTION_STOP_ALL = "com.example.action.STOP_ALL"

        fun startOverlay(context: Context) {
            val intent = Intent(context, VoiceOverlayService::class.java).apply {
                action = ACTION_START_OVERLAY
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun startLiveService(context: Context) {
            val intent = Intent(context, VoiceOverlayService::class.java).apply {
                action = ACTION_START_LIVE_ONLY
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopAll(context: Context) {
            val intent = Intent(context, VoiceOverlayService::class.java).apply {
                action = ACTION_STOP_ALL
            }
            runCatching { context.startService(intent) }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var windowManager: WindowManager? = null
    private var overlayRoot: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var isExpanded = false
    private var wantOverlayVisible = false

    // View references for state updates without recreating the window
    private var bubbleContainer: FrameLayout? = null
    private var panelContainer: LinearLayout? = null
    private var bubbleDot: View? = null
    private var panelPresetLabel: TextView? = null
    private var panelStatusDot: View? = null
    private var panelLiveBtn: TextView? = null
    private val presetChips = mutableMapOf<String, TextView>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()

        scope.launch {
            LiveSessionManager.state.collectLatest { state ->
                updateNotification(state)
                updateOverlayVisuals(state)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_ALL -> {
                LiveSessionManager.stopLive()
                removeOverlay()
                LiveSessionManager.setOverlayShowing(false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_LIVE -> {
                startAsForeground(LiveSessionManager.state.value)
                LiveSessionManager.toggleLive()
            }

            ACTION_START_OVERLAY -> {
                startAsForeground(LiveSessionManager.state.value)
                wantOverlayVisible = true
                if (canDrawOverlay()) {
                    showOverlayIfNeeded()
                }
            }

            ACTION_START_LIVE_ONLY -> {
                startAsForeground(LiveSessionManager.state.value)
                if (!LiveSessionManager.state.value.isLiveRunning) {
                    LiveSessionManager.startLive()
                }
            }

            else -> {
                startAsForeground(LiveSessionManager.state.value)
            }
        }
        return START_STICKY
    }

    private fun startAsForeground(state: LiveSessionState) {
        val notif = buildNotification(state)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun canDrawOverlay(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.live_notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(state: LiveSessionState): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val toggleIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, VoiceOverlayService::class.java).apply { action = ACTION_TOGGLE_LIVE },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, VoiceOverlayService::class.java).apply { action = ACTION_STOP_ALL },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val liveStatus = if (state.isLiveRunning) "LIVE" else "Standby"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("${getString(R.string.live_notif_title)} ($liveStatus)")
            .setContentText(getString(R.string.live_notif_text, state.activePreset.name))
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.live_notif_toggle), toggleIntent)
            .addAction(0, getString(R.string.live_notif_stop), stopIntent)
            .build()
    }

    private fun updateNotification(state: LiveSessionState) {
        if (!wantOverlayVisible && !state.isLiveRunning) return
        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(NOTIF_ID, buildNotification(state))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlayIfNeeded() {
        if (overlayRoot != null || !canDrawOverlay()) return

        val wm = windowManager ?: return
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(18)
            y = dp(180)
        }
        layoutParams = lp

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Collapsed Floating Hardware Bubble (56dp)
        val bubble = FrameLayout(this).apply {
            val size = dp(56)
            layoutParams = LinearLayout.LayoutParams(size, size)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#E6161920"))
                setStroke(dp(2), Color.parseColor("#00E5C3"))
            }
            elevation = dp(10).toFloat()
        }

        val iconView = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            val pad = dp(11)
            setPadding(pad, pad, pad, pad)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            contentDescription = getString(R.string.app_name)
        }
        bubble.addView(iconView)

        val dot = View(this).apply {
            val ds = dp(12)
            layoutParams = FrameLayout.LayoutParams(ds, ds).apply {
                gravity = Gravity.TOP or Gravity.END
                setMargins(0, dp(3), dp(3), 0)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#667085"))
                setStroke(dp(2), Color.parseColor("#161920"))
            }
        }
        bubble.addView(dot)
        bubbleDot = dot
        bubbleContainer = bubble

        // Expanded Mini Voice Panel
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#F0161920"))
                setStroke(dp(1), Color.parseColor("#3E4659"))
            }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            elevation = dp(12).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(260), LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        // Top row: status dot + active preset + collapse + close
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val pDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#667085"))
            }
        }
        panelStatusDot = pDot
        header.addView(pDot)

        val presetTitle = TextView(this).apply {
            text = "VoxMod"
            setTextColor(Color.parseColor("#F0F3F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        panelPresetLabel = presetTitle
        header.addView(presetTitle)

        val liveToggle = TextView(this).apply {
            text = "MIC OFF"
            setTextColor(Color.parseColor("#F0F3F7"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#262B37"))
            }
            setOnClickListener {
                LiveSessionManager.toggleLive()
            }
        }
        panelLiveBtn = liveToggle
        header.addView(liveToggle)

        val closeBtn = TextView(this).apply {
            text = "×"
            setTextColor(Color.parseColor("#9AA4B5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(2), dp(4), dp(2))
            setOnClickListener {
                LiveSessionManager.stopLive()
                removeOverlay()
                LiveSessionManager.setOverlayShowing(false)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        header.addView(closeBtn)
        panel.addView(header)

        // Preset pills horizontal scroll
        val scroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }
        val chipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        presetChips.clear()
        for (preset in LiveSessionManager.quickOverlayPresets) {
            val chip = TextView(this).apply {
                text = preset.name
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(6)
                }
                setOnClickListener {
                    LiveSessionManager.selectPreset(preset)
                }
            }
            presetChips[preset.id] = chip
            chipsRow.addView(chip)
        }
        scroll.addView(chipsRow)
        panel.addView(scroll)

        // Bottom quick actions: Collapse | Open App
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }
        val collapseBtn = TextView(this).apply {
            text = "MINIMIZE"
            setTextColor(Color.parseColor("#9AA4B5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener {
                setExpanded(false)
            }
        }
        val openAppBtn = TextView(this).apply {
            text = "OPEN APP"
            setTextColor(Color.parseColor("#00E5C3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(10), dp(4), dp(4), dp(4))
            setOnClickListener {
                startActivity(
                    Intent(this@VoiceOverlayService, MainActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                    }
                )
                setExpanded(false)
            }
        }
        footer.addView(collapseBtn)
        footer.addView(openAppBtn)
        panel.addView(footer)

        panelContainer = panel
        root.addView(bubble)
        root.addView(panel)

        // Draggable touch listener on bubble + panel header
        val attachDrag = { target: View, toggleExpandOnTap: Boolean ->
            var startX = 0
            var startY = 0
            var touchX = 0f
            var touchY = 0f
            var moved = false

            target.setOnTouchListener { _, event ->
                val curLp = layoutParams ?: return@setOnTouchListener false
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = curLp.x
                        startY = curLp.y
                        touchX = event.rawX
                        touchY = event.rawY
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (event.rawX - touchX).toInt()
                        val dy = (event.rawY - touchY).toInt()
                        if (abs(dx) > 6 || abs(dy) > 6) moved = true
                        curLp.x = (startX + dx).coerceAtLeast(0)
                        curLp.y = (startY + dy).coerceAtLeast(dp(32))
                        runCatching { wm.updateViewLayout(root, curLp) }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (!moved && toggleExpandOnTap) {
                            setExpanded(!isExpanded)
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        attachDrag(bubble, true)
        attachDrag(header, false)

        runCatching {
            wm.addView(root, lp)
            overlayRoot = root
            LiveSessionManager.setOverlayShowing(true)
            updateOverlayVisuals(LiveSessionManager.state.value)
        }
    }

    private fun setExpanded(expanded: Boolean) {
        isExpanded = expanded
        bubbleContainer?.visibility = if (expanded) View.GONE else View.VISIBLE
        panelContainer?.visibility = if (expanded) View.VISIBLE else View.GONE
        overlayRoot?.let { root ->
            layoutParams?.let { lp ->
                runCatching { windowManager?.updateViewLayout(root, lp) }
            }
        }
    }

    private fun updateOverlayVisuals(state: LiveSessionState) {
        val accentInt = state.activePreset.accentHex.toInt()
        val liveColor = if (state.isLiveRunning) Color.parseColor("#FF4D5E") else Color.parseColor("#667085")

        (bubbleContainer?.background as? GradientDrawable)?.setStroke(
            dp(2),
            if (state.isLiveRunning) accentInt else Color.parseColor("#3E4659")
        )
        (bubbleDot?.background as? GradientDrawable)?.setColor(liveColor)
        (panelStatusDot?.background as? GradientDrawable)?.setColor(liveColor)

        val modeLabel = if (state.mode == LiveMode.CALL_ASSIST) "CALL" else "GAME"
        panelPresetLabel?.text = "${state.activePreset.name} • $modeLabel"

        panelLiveBtn?.apply {
            text = if (state.isLiveRunning) "LIVE" else "MIC OFF"
            setTextColor(if (state.isLiveRunning) Color.WHITE else Color.parseColor("#F0F3F7"))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(
                    if (state.isLiveRunning) Color.parseColor("#FF4D5E")
                    else Color.parseColor("#262B37")
                )
            }
        }

        presetChips.forEach { (id, view) ->
            val preset = LiveSessionManager.quickOverlayPresets.firstOrNull { it.id == id }
            val selected = id == state.activePreset.id
            val pColor = preset?.accentHex?.toInt() ?: accentInt
            view.setTextColor(if (selected) Color.parseColor("#071916") else Color.parseColor("#F0F3F7"))
            view.background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (selected) pColor else Color.parseColor("#262B37"))
            }
        }
    }

    private fun removeOverlay() {
        overlayRoot?.let { root ->
            runCatching { windowManager?.removeView(root) }
        }
        overlayRoot = null
        bubbleContainer = null
        panelContainer = null
        bubbleDot = null
        panelPresetLabel = null
        panelStatusDot = null
        panelLiveBtn = null
        presetChips.clear()
        wantOverlayVisible = false
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    override fun onDestroy() {
        removeOverlay()
        LiveSessionManager.setOverlayShowing(false)
        scope.cancel()
        super.onDestroy()
    }
}
