package com.deep509.voxpilot.services

import android.app.Notification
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.deep509.voxpilot.R
import com.deep509.voxpilot.VoxPilotApp
import com.deep509.voxpilot.core.AgentPhase
import com.deep509.voxpilot.core.CrashLogger
import com.deep509.voxpilot.ui.MainActivity
import com.deep509.voxpilot.ui.VoiceCaptureActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Draggable translucent floating mic bubble that stays over ANY app.
 * Combines PR #1 edge-anchoring (status pill never pushes bubble off-screen)
 * with v1.1.0 crash hardening, monochrome notification icon, and phase drawable caching.
 */
class FloatingBubbleService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private var rootContainer: LinearLayout? = null
    private var bubbleIcon: ImageView? = null
    private var statusPill: TextView? = null
    private var lastPhase: AgentPhase? = null
    private var bubbleSizePx: Int = 0
    private var snappedToRight: Boolean = true
    private lateinit var layoutParams: WindowManager.LayoutParams

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val startedFgs = startForegroundSafe()
        if (!startedFgs) {
            stopSelf()
            return
        }
        try {
            windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            createBubbleView()
            observeAgentState()
            _isRunning.value = true
        } catch (t: Throwable) {
            CrashLogger.logNonFatal(this, "FloatingBubbleService.onCreate", t)
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        rootContainer?.let {
            runCatching { windowManager.removeView(it) }
        }
        rootContainer = null
        _isRunning.value = false
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafe(): Boolean = runCatching {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, FloatingBubbleService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(this, VoxPilotApp.BUBBLE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_vox)
            .setContentTitle(getString(R.string.bubble_notif_title))
            .setContentText(getString(R.string.bubble_notif_text))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, "Stop Bubble", stopIntent)
            .build()

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIF_ID, notification, fgsType)
        true
    }.getOrElse { err ->
        CrashLogger.logNonFatal(this, "FloatingBubbleService.startForeground", err)
        false
    }

    private fun createBubbleView() {
        val dm = resources.displayMetrics
        bubbleSizePx = dp(58)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = false
            isFocusable = false
        }
        rootContainer = container

        val pill = TextView(this).apply {
            visibility = View.GONE
            maxLines = 2
            maxWidth = dp(215)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#E6101526"))
                setStroke(dp(1), Color.parseColor("#6622D3EE"))
            }
        }
        statusPill = pill

        val icon = ImageView(this).apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setImageResource(R.drawable.ic_stat_vox)
            setColorFilter(Color.WHITE)
            elevation = dp(10).toFloat()
            background = createOrbDrawable(AgentPhase.IDLE)
        }
        bubbleIcon = icon
        lastPhase = AgentPhase.IDLE

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            y = clampY((dm.heightPixels * 0.42f).toInt(), dm.heightPixels)
        }
        applyEdgeAnchor(toRight = true)

        setupDragAndTap(container, icon)
        windowManager.addView(container, layoutParams)
    }

    /**
     * Anchors the bubble to the nearest screen edge using START or END gravity so that
     * expanding/collapsing the status pill never pushes the bubble icon off-screen.
     */
    private fun applyEdgeAnchor(toRight: Boolean) {
        val container = rootContainer ?: return
        val icon = bubbleIcon ?: return
        val pill = statusPill ?: return
        snappedToRight = toRight

        container.removeAllViews()
        val gap = dp(6)
        val iconParams = LinearLayout.LayoutParams(bubbleSizePx, bubbleSizePx)
        if (toRight) {
            iconParams.marginStart = gap
            iconParams.marginEnd = 0
            container.addView(pill)
            container.addView(icon, iconParams)
            layoutParams.gravity = Gravity.TOP or Gravity.END
        } else {
            iconParams.marginStart = 0
            iconParams.marginEnd = gap
            container.addView(icon, iconParams)
            container.addView(pill)
            layoutParams.gravity = Gravity.TOP or Gravity.START
        }
        layoutParams.x = dp(10)
    }

    private fun clampY(rawY: Int, screenHeight: Int): Int {
        val maxY = (screenHeight - bubbleSizePx - dp(48)).coerceAtLeast(dp(36))
        return rawY.coerceIn(dp(36), maxY)
    }

    private fun setupDragAndTap(container: View, icon: View) {
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var downTime = 0L
        var moved = false

        icon.setOnTouchListener { _, event ->
            val dm = resources.displayMetrics
            val screenWidth = dm.widthPixels
            val screenHeight = dm.heightPixels

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    touchX = event.rawX
                    touchY = event.rawY
                    downTime = System.currentTimeMillis()
                    moved = false
                    val loc = IntArray(2)
                    icon.getLocationOnScreen(loc)
                    startX = loc[0]
                    startY = layoutParams.y
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (!moved && (abs(dx) > 10 || abs(dy) > 10)) {
                        moved = true
                        statusPill?.visibility = View.GONE
                        layoutParams.gravity = Gravity.TOP or Gravity.START
                    }
                    if (moved) {
                        val maxX = (screenWidth - bubbleSizePx).coerceAtLeast(0)
                        layoutParams.x = (startX + dx).coerceIn(0, maxX)
                        layoutParams.y = clampY(startY + dy, screenHeight)
                        runCatching { windowManager.updateViewLayout(container, layoutParams) }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    val elapsed = System.currentTimeMillis() - downTime
                    if (!moved) {
                        if (elapsed > 550L) {
                            onBubbleLongPress()
                        } else {
                            onBubbleTap()
                        }
                    } else {
                        val snapRight = (layoutParams.x + bubbleSizePx / 2) >= (screenWidth / 2)
                        applyEdgeAnchor(toRight = snapRight)
                        runCatching { windowManager.updateViewLayout(container, layoutParams) }
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    if (moved) {
                        val snapRight = (layoutParams.x + bubbleSizePx / 2) >= (screenWidth / 2)
                        applyEdgeAnchor(toRight = snapRight)
                        runCatching { windowManager.updateViewLayout(container, layoutParams) }
                    }
                    true
                }

                else -> false
            }
        }
    }

    private fun onBubbleTap() {
        val app = application as VoxPilotApp
        when (app.orchestrator.uiState.value.phase) {
            AgentPhase.LISTENING, AgentPhase.THINKING, AgentPhase.ACTING -> {
                app.orchestrator.cancelActiveTask()
            }
            AgentPhase.AWAITING_CONFIRMATION -> {
                openMainApp()
            }
            else -> {
                val captureIntent = Intent(this, VoiceCaptureActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                runCatching { startActivity(captureIntent) }.onFailure { err ->
                    CrashLogger.logNonFatal(this, "FloatingBubbleService.openCapture", err)
                }
            }
        }
    }

    private fun onBubbleLongPress() {
        val app = application as VoxPilotApp
        if (app.orchestrator.uiState.value.phase != AgentPhase.IDLE) {
            app.orchestrator.cancelActiveTask()
        } else {
            openMainApp()
        }
    }

    private fun openMainApp() {
        val openApp = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { startActivity(openApp) }.onFailure { err ->
            CrashLogger.logNonFatal(this, "FloatingBubbleService.openMain", err)
        }
    }

    private fun observeAgentState() {
        val app = application as VoxPilotApp
        scope.launch {
            app.orchestrator.uiState.collect { state ->
                if (state.phase != lastPhase) {
                    lastPhase = state.phase
                    bubbleIcon?.background = createOrbDrawable(state.phase)
                }
                val pillText = when (state.phase) {
                    AgentPhase.IDLE -> ""
                    AgentPhase.LISTENING -> state.liveTranscript.ifBlank { "Listening..." }
                    AgentPhase.THINKING -> "Thinking..."
                    AgentPhase.ACTING -> state.activeStepText.ifBlank { "Acting..." }
                    AgentPhase.SPEAKING -> state.statusBanner
                    AgentPhase.AWAITING_CONFIRMATION -> "Tap to confirm"
                    AgentPhase.ERROR -> state.statusBanner
                }
                statusPill?.apply {
                    if (pillText.isBlank()) {
                        visibility = View.GONE
                    } else {
                        visibility = View.VISIBLE
                        text = pillText.take(90)
                    }
                }
            }
        }
    }

    private fun createOrbDrawable(phase: AgentPhase): GradientDrawable {
        val colors = when (phase) {
            AgentPhase.IDLE -> intArrayOf(Color.parseColor("#FF13B6D4"), Color.parseColor("#FF7C3AED"))
            AgentPhase.LISTENING -> intArrayOf(Color.parseColor("#FF22D3EE"), Color.parseColor("#FF06B6D4"))
            AgentPhase.THINKING -> intArrayOf(Color.parseColor("#FF8B5CF6"), Color.parseColor("#FFEC4899"))
            AgentPhase.ACTING -> intArrayOf(Color.parseColor("#FF10B981"), Color.parseColor("#FF06B6D4"))
            AgentPhase.SPEAKING -> intArrayOf(Color.parseColor("#FF38BDF8"), Color.parseColor("#FF6366F1"))
            AgentPhase.AWAITING_CONFIRMATION -> intArrayOf(Color.parseColor("#FFF59E0B"), Color.parseColor("#FFEF4444"))
            AgentPhase.ERROR -> intArrayOf(Color.parseColor("#FFEF4444"), Color.parseColor("#FF991B1B"))
        }
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(2), Color.parseColor("#BBFFFFFF"))
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }

    companion object {
        private const val NOTIF_ID = 4091
        private const val ACTION_STOP = "com.deep509.voxpilot.ACTION_STOP_BUBBLE"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context): Boolean = runCatching {
            val intent = Intent(context, FloatingBubbleService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
            true
        }.getOrElse { err ->
            CrashLogger.logNonFatal(context, "FloatingBubbleService.start", err)
            false
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, FloatingBubbleService::class.java)) }
        }
    }
}
