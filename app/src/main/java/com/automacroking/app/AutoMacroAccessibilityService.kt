package com.automacroking.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.automacroking.core.coordinate.BoundsRecalcResult
import com.automacroking.core.coordinate.CoordinateTransform
import com.automacroking.core.coordinate.NormalizedPoint
import com.automacroking.core.coordinate.PixelPoint
import com.automacroking.core.coordinate.PointStore
import com.automacroking.core.coordinate.ScreenBounds
import com.automacroking.core.engine.SessionEvent
import com.automacroking.core.engine.SessionState
import com.automacroking.core.engine.SessionStateMachine
import com.automacroking.core.gesture.CancellationToken
import com.automacroking.core.gesture.GestureBackend
import com.automacroking.core.gesture.SequentialGestureRunner

/**
 * S1 단일 AccessibilityService:
 * - TYPE_ACCESSIBILITY_OVERLAY 기반 플로팅 제어바 (시작/중지, 일시정지/재개, 닫기, 긴급 중지)
 * - 정규화 좌표(NormalizedPoint) 저장/복원 및 화면 회전 재계산
 * - dispatchGesture 실행 + CancellationToken 무효화 + 화면 잠금/해제 안전 중지
 */
class AutoMacroAccessibilityService : AccessibilityService(), GestureBackend {

    companion object {
        private const val PREFS_NAME = "automacroking_s1_prefs"
        private const val KEY_POINTS = "saved_points_json"

        @Volatile
        var instance: AutoMacroAccessibilityService? = null
            private set

        @Volatile
        var lastStopReason: String? = null
            private set
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var windowManager: WindowManager
    private val stateMachine = SessionStateMachine(SessionState.READY)
    private val gestureRunner = SequentialGestureRunner(this)
    private var activeToken: CancellationToken? = null

    private var controlBarView: View? = null
    private var statusTextView: TextView? = null
    private var startStopBtn: Button? = null
    private var pauseResumeBtn: Button? = null
    private var overlayVisible = false

    private var repeatCount = 1
    private var repeatCycleBtn: Button? = null
    private val savedPoints = mutableListOf<NormalizedPoint>()
    private var nextPointId = 1

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                emergencyStop("화면이 잠겨 실행을 안전 중지했습니다.")
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        loadPoints()
        registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // S1에서는 창 내용을 수집하지 않는다.
    }

    override fun onInterrupt() {
        emergencyStop("접근성 서비스가 중단되어 실행을 중지했습니다.")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        emergencyStop("접근성 권한이 해제되어 실행을 중지했습니다.")
        hideControlBar()
        try {
            unregisterReceiver(screenOffReceiver)
        } catch (_: Exception) {
        }
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (stateMachine.state == SessionState.RUNNING) {
            val bounds = currentBounds()
            when (val res = CoordinateTransform.recalculate(savedPoints, bounds)) {
                is BoundsRecalcResult.Ready -> updateStatus("회전 감지: 좌표 재계산 완료 (${res.pixels.size}점)")
                is BoundsRecalcResult.SafeStop -> emergencyStop(res.reason)
            }
        }
    }

    fun isOverlayShown(): Boolean = overlayVisible

    fun showControlBar() {
        if (overlayVisible) return
        val bar = buildControlBar()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 180
        }
        try {
            windowManager.addView(bar, params)
            controlBarView = bar
            overlayVisible = true
            refreshButtons()
        } catch (e: Exception) {
            Toast.makeText(this, "제어바 표시 실패: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun hideControlBar() {
        emergencyStop("제어바가 닫혀 실행을 중지했습니다.")
        controlBarView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        controlBarView = null
        overlayVisible = false
    }

    fun emergencyStop(reason: String) {
        lastStopReason = reason
        activeToken?.cancel()
        activeToken = null
        if (stateMachine.state == SessionState.RUNNING || stateMachine.state == SessionState.PAUSED) {
            stateMachine.dispatch(SessionEvent.REQUEST_STOP)
            stateMachine.dispatch(SessionEvent.FINISH_STOP)
            stateMachine.dispatch(SessionEvent.LOAD)
        }
        mainHandler.post {
            refreshButtons()
            updateStatus(reason)
        }
    }

    override fun dispatchTap(
        point: PixelPoint,
        token: CancellationToken,
        onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
    ) {
        if (token.isCancelled) {
            onFinished(false, false)
            return
        }
        val path = Path().apply { moveTo(point.xPx, point.yPx) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val accepted = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    onFinished(true, true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    onFinished(true, false)
                }
            },
            mainHandler,
        )
        if (!accepted) {
            onFinished(false, false)
        }
    }

    private fun startExecution() {
        if (savedPoints.isEmpty()) {
            addDefaultPoint()
        }
        val tr = stateMachine.dispatch(SessionEvent.START)
        if (!tr.accepted) {
            updateStatus("시작 거부: ${tr.reason}")
            return
        }
        val bounds = currentBounds()
        val recalc = CoordinateTransform.recalculate(savedPoints, bounds)
        if (recalc is BoundsRecalcResult.SafeStop) {
            emergencyStop(recalc.reason)
            return
        }
        val pixels = (recalc as BoundsRecalcResult.Ready).pixels
        val token = CancellationToken(tr.sessionId)
        activeToken = token
        refreshButtons()
        updateStatus("세션 #${tr.sessionId} 실행 중 (${pixels.size}점)")
        gestureRunner.runStep(
            points = pixels,
            index = 0,
            token = token,
            onAllDone = {
                mainHandler.post {
                    if (activeToken === token && !token.isCancelled) {
                        stateMachine.dispatch(SessionEvent.REQUEST_STOP)
                        stateMachine.dispatch(SessionEvent.FINISH_STOP)
                        stateMachine.dispatch(SessionEvent.LOAD)
                        activeToken = null
                        refreshButtons()
                        updateStatus("완료 (${gestureRunner.logsSnapshot().size}건 기록)")
                    }
                }
            },
        )
    }

    private fun togglePauseResume() {
        when (stateMachine.state) {
            SessionState.RUNNING -> {
                stateMachine.dispatch(SessionEvent.PAUSE)
                activeToken?.cancel()
                updateStatus("일시정지됨")
            }
            SessionState.PAUSED -> {
                val tr = stateMachine.dispatch(SessionEvent.RESUME)
                if (tr.accepted) {
                    updateStatus("재개 준비 — 다시 시작을 누르세요")
                }
            }
            else -> {}
        }
        refreshButtons()
    }

    private fun addDefaultPoint() {
        val bounds = currentBounds()
        val idx = savedPoints.size
        val pt = CoordinateTransform.fromPixel(
            id = nextPointId++,
            order = idx,
            xPx = (bounds.widthPx * 0.5f),
            yPx = (bounds.heightPx * (0.3f + (idx % 5) * 0.1f)),
            bounds = bounds,
        )
        savedPoints.add(pt)
        persistPoints()
        updateStatus("지점 #${pt.id} 추가 (총 ${savedPoints.size}개)")
    }

    private fun currentBounds(): ScreenBounds {
        val metrics = resources.displayMetrics
        return ScreenBounds(
            widthPx = metrics.widthPixels,
            heightPx = metrics.heightPixels,
            rotation = resources.configuration.orientation,
        )
    }

    private fun loadPoints() {
        val raw = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_POINTS, "") ?: ""
        savedPoints.clear()
        savedPoints.addAll(PointStore.deserialize(raw))
        nextPointId = (savedPoints.maxOfOrNull { it.id } ?: 0) + 1
    }

    private fun persistPoints() {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(KEY_POINTS, PointStore.serialize(savedPoints))
            .apply()
    }

    private fun buildControlBar(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 18, 24, 18)
            background = GradientDrawable().apply {
                setColor(Color.argb(232, 18, 24, 38))
                cornerRadius = 28f
                setStroke(2, Color.argb(140, 56, 189, 248))
            }
        }

        val status = TextView(this).apply {
            text = "대기 중 (지점 ${savedPoints.size}개)"
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        statusTextView = status
        root.addView(status)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        val btnStartStop = Button(this).apply {
            text = "시작"
            setOnClickListener {
                if (stateMachine.state == SessionState.RUNNING || stateMachine.state == SessionState.PAUSED) {
                    emergencyStop("사용자 중지")
                } else {
                    startExecution()
                }
            }
        }
        val btnPause = Button(this).apply {
            text = "일시정지"
            setOnClickListener { togglePauseResume() }
        }
        val btnAdd = Button(this).apply {
            text = "+지점"
            setOnClickListener { addDefaultPoint() }
        }
        val btnRemove = Button(this).apply {
            text = "-지점"
            setOnClickListener { removeLastPoint() }
        }
        val btnRepeat = Button(this).apply {
            text = repeatLabel()
            setOnClickListener { cycleRepeatCount() }
        }
        val btnEmergency = Button(this).apply {
            text = "긴급중지"
            setOnClickListener { emergencyStop("긴급 중지 실행됨") }
        }
        val btnClose = Button(this).apply {
            text = "✕"
            setOnClickListener { hideControlBar() }
        }

        startStopBtn = btnStartStop
        pauseResumeBtn = btnPause
        repeatCycleBtn = btnRepeat
        listOf(btnStartStop, btnPause, btnAdd, btnRemove, btnRepeat, btnEmergency, btnClose).forEach { row.addView(it) }
        root.addView(row)

        // 드래그 이동 지원
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        status.setOnTouchListener { _, ev ->
            val lp = root.layoutParams as? WindowManager.LayoutParams ?: return@setOnTouchListener false
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y; touchX = ev.rawX; touchY = ev.rawY; true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = startX + (ev.rawX - touchX).toInt()
                    lp.y = startY + (ev.rawY - touchY).toInt()
                    windowManager.updateViewLayout(root, lp)
                    true
                }
                else -> false
            }
        }
        return root
    }

    private fun refreshButtons() {
        val running = stateMachine.state == SessionState.RUNNING
        val paused = stateMachine.state == SessionState.PAUSED
        startStopBtn?.text = if (running || paused) "중지" else "시작"
        pauseResumeBtn?.text = if (paused) "재개" else "일시정지"
        pauseResumeBtn?.isEnabled = running || paused
    }

    private fun updateStatus(msg: String) {
        statusTextView?.text = msg
    }

    private fun removeLastPoint() {
        if (savedPoints.isEmpty()) {
            updateStatus("삭제할 지점이 없습니다.")
            return
        }
        val removed = savedPoints.removeAt(savedPoints.lastIndex)
        persistPoints()
        updateStatus("지점 #${removed.id} 삭제 (남은 ${savedPoints.size}개)")
    }

    private fun repeatLabel(): String = when (repeatCount) {
        0 -> "반복 ∞"
        else -> "반복 ${repeatCount}회"
    }

    private fun cycleRepeatCount() {
        repeatCount = when (repeatCount) {
            1 -> 5
            5 -> 0
            else -> 1
        }
        repeatCycleBtn?.text = repeatLabel()
        updateStatus("${repeatLabel()} 설정됨")
    }
}
