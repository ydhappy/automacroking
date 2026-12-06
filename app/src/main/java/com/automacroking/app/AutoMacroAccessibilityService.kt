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
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.automacroking.core.condition.ScreenTextMatcher
import com.automacroking.core.condition.ScreenTextNode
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
import com.automacroking.core.macro.MacroScript
import com.automacroking.core.macro.MacroScriptCodec
import com.automacroking.core.macro.MacroStep
import com.automacroking.core.macro.StepKind

/**
 * S1~S3 단일 AccessibilityService:
 * - TYPE_ACCESSIBILITY_OVERLAY 기반 플로팅 제어바 + 드래그 가능한 스텝 마커
 * - 다중 스텝(TAP / SWIPE / WAIT) + 스텝별 지연/지속시간 + repeatCount(1회/5회/무한) 실제 실행
 * - 일시정지 후 해당 스텝·반복 회차에서 정확한 재개 지원
 * - 화면 잠금/권한 해제 시 즉시 안전 중지
 */
class AutoMacroAccessibilityService : AccessibilityService(), GestureBackend {

    companion object {
        private const val PREFS_NAME = "automacroking_s1_prefs"
        private const val KEY_POINTS = "saved_points_json"
        private const val KEY_SCRIPT = "saved_script_json"
        const val KEY_TARGET_TEXT = "s4_target_text"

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
    private var repeatCycleBtn: Button? = null
    private var overlayVisible = false

    private var repeatCount = 1
    private val steps = mutableListOf<MacroStep>()
    private var nextStepId = 1

    private var currentIteration = 1
    private var currentStepIndex = 0
    private var pausedIteration = 1
    private var pausedStepIndex = 0

    private val markerViews = mutableListOf<View>()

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
        loadScript()
        registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // S3에서는 창 내용을 수집하지 않는다.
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
        if (overlayVisible) {
            rebuildStepMarkers()
        }
        if (stateMachine.state == SessionState.RUNNING) {
            updateStatus("회전 감지: 스텝 ${steps.size}개 좌표 재계산")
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
            x = 24
            y = 160
        }
        try {
            windowManager.addView(bar, params)
            controlBarView = bar
            overlayVisible = true
            rebuildStepMarkers()
            refreshButtons()
        } catch (e: Exception) {
            Toast.makeText(this, "제어바 표시 실패: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    fun hideControlBar() {
        emergencyStop("제어바가 닫혀 실행을 중지했습니다.")
        clearStepMarkers()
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
        mainHandler.removeCallbacksAndMessages(null)
        if (stateMachine.state == SessionState.RUNNING || stateMachine.state == SessionState.PAUSED) {
            stateMachine.dispatch(SessionEvent.REQUEST_STOP)
            stateMachine.dispatch(SessionEvent.FINISH_STOP)
            stateMachine.dispatch(SessionEvent.LOAD)
        }
        mainHandler.post {
            setMarkersTouchable(true)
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

    override fun dispatchSwipe(
        start: PixelPoint,
        end: PixelPoint,
        durationMs: Long,
        token: CancellationToken,
        onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
    ) {
        if (token.isCancelled) {
            onFinished(false, false)
            return
        }
        val path = Path().apply {
            moveTo(start.xPx, start.yPx)
            lineTo(end.xPx, end.yPx)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(50L, 2000L))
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

    override fun scheduleDelay(
        delayMs: Long,
        token: CancellationToken,
        onElapsed: () -> Unit,
    ) {
        if (token.isCancelled) return
        mainHandler.postDelayed({
            if (!token.isCancelled) {
                onElapsed()
            }
        }, delayMs)
    }

    override fun findTextCenter(
        targetText: String,
        stepId: Int,
        bounds: ScreenBounds,
    ): PixelPoint? {
        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return null

        val collected = mutableListOf<ScreenTextNode>()
        fun collect(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 32) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val txt = node.text?.toString() ?: ""
            val desc = node.contentDescription?.toString() ?: ""
            if (txt.isNotBlank() || desc.isNotBlank()) {
                collected.add(
                    ScreenTextNode(
                        text = txt,
                        contentDesc = desc,
                        centerX = rect.exactCenterX(),
                        centerY = rect.exactCenterY(),
                        visibleToUser = node.isVisibleToUser,
                    ),
                )
            }
            for (i in 0 until node.childCount) {
                collect(node.getChild(i), depth + 1)
            }
        }
        collect(root, 0)
        return ScreenTextMatcher.findMatch(targetText, collected, bounds, stepId)
    }

    private fun startExecution(fromIteration: Int = 1, fromIndex: Int = 0) {
        if (steps.isEmpty()) {
            addTapStep()
        }
        val tr = if (stateMachine.state == SessionState.PAUSED) {
            stateMachine.dispatch(SessionEvent.RESUME)
        } else {
            stateMachine.dispatch(SessionEvent.START)
        }
        if (!tr.accepted) {
            updateStatus("시작 거부: ${tr.reason}")
            return
        }

        val token = CancellationToken(tr.sessionId)
        activeToken = token
        setMarkersTouchable(false)
        refreshButtons()

        val bounds = currentBounds()
        val snapshot = steps.toList()
        val targetRepeat = repeatCount

        gestureRunner.runScript(
            steps = snapshot,
            bounds = bounds,
            repeatCount = targetRepeat,
            startIteration = fromIteration,
            startIndex = fromIndex,
            token = token,
            onProgress = { progress ->
                currentIteration = progress.iteration
                currentStepIndex = progress.stepIndex
                val repeatText = if (progress.repeatCount == 0) {
                    "무한 #${progress.iteration}"
                } else {
                    "${progress.iteration}/${progress.repeatCount}회"
                }
                mainHandler.post {
                    updateStatus("실행 중 ($repeatText · 스텝 ${progress.stepIndex + 1}/${progress.totalSteps})")
                }
            },
            onAllDone = {
                mainHandler.post {
                    if (activeToken === token && !token.isCancelled) {
                        stateMachine.dispatch(SessionEvent.REQUEST_STOP)
                        stateMachine.dispatch(SessionEvent.FINISH_STOP)
                        stateMachine.dispatch(SessionEvent.LOAD)
                        activeToken = null
                        setMarkersTouchable(true)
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
                pausedIteration = currentIteration
                pausedStepIndex = currentStepIndex
                stateMachine.dispatch(SessionEvent.PAUSE)
                activeToken?.cancel()
                activeToken = null
                mainHandler.removeCallbacksAndMessages(null)
                setMarkersTouchable(true)
                updateStatus("일시정지 (${pausedIteration}회차 스텝 ${pausedStepIndex + 1})")
            }
            SessionState.PAUSED -> {
                startExecution(fromIteration = pausedIteration, fromIndex = pausedStepIndex)
            }
            else -> {}
        }
        refreshButtons()
    }

    private fun addTapStep() {
        val bounds = currentBounds()
        val idx = steps.size
        val id = nextStepId++
        val pt = CoordinateTransform.fromPixel(
            id = id,
            order = idx,
            xPx = bounds.widthPx * 0.5f,
            yPx = bounds.heightPx * (0.30f + (idx % 5) * 0.09f),
            bounds = bounds,
        )
        steps.add(MacroStep(id = id, order = idx, kind = StepKind.TAP, start = pt, durationMs = 60L, delayAfterMs = 350L))
        persistScript()
        rebuildStepMarkers()
        updateStatus("+탭 #$id 추가 (총 ${steps.size}개)")
    }

    private fun addSwipeStep() {
        val bounds = currentBounds()
        val idx = steps.size
        val id = nextStepId++
        val start = CoordinateTransform.fromPixel(
            id = id,
            order = idx,
            xPx = bounds.widthPx * 0.5f,
            yPx = bounds.heightPx * 0.68f,
            bounds = bounds,
        )
        val end = CoordinateTransform.fromPixel(
            id = id,
            order = idx,
            xPx = bounds.widthPx * 0.5f,
            yPx = bounds.heightPx * 0.32f,
            bounds = bounds,
        )
        steps.add(
            MacroStep(
                id = id,
                order = idx,
                kind = StepKind.SWIPE,
                start = start,
                end = end,
                durationMs = 350L,
                delayAfterMs = 350L,
            ),
        )
        persistScript()
        rebuildStepMarkers()
        updateStatus("+스와이프 #$id 추가 (총 ${steps.size}개)")
    }

    private fun addWaitStep() {
        val idx = steps.size
        val id = nextStepId++
        steps.add(
            MacroStep(
                id = id,
                order = idx,
                kind = StepKind.WAIT,
                durationMs = 1000L,
                delayAfterMs = 0L,
            ),
        )
        persistScript()
        updateStatus("+대기 1초 #$id 추가 (총 ${steps.size}개)")
    }

    private fun addFindTapStep() {
        val target = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(KEY_TARGET_TEXT, "확인")
            ?.trim()
            ?.ifEmpty { "확인" } ?: "확인"
        val idx = steps.size
        val id = nextStepId++
        steps.add(
            MacroStep(
                id = id,
                order = idx,
                kind = StepKind.FIND_TAP,
                durationMs = 60L,
                delayAfterMs = 350L,
                targetText = target,
            ),
        )
        persistScript()
        updateStatus("+글자탭 '$target' #$id 추가 (총 ${steps.size}개)")
    }

    private fun removeLastStep() {
        if (steps.isEmpty()) {
            updateStatus("삭제할 스텝이 없습니다.")
            return
        }
        val removed = steps.removeAt(steps.lastIndex)
        persistScript()
        rebuildStepMarkers()
        updateStatus("스텝 #${removed.id} 삭제 (남은 ${steps.size}개)")
    }

    private fun currentBounds(): ScreenBounds {
        val metrics = resources.displayMetrics
        return ScreenBounds(
            widthPx = metrics.widthPixels,
            heightPx = metrics.heightPixels,
            rotation = resources.configuration.orientation,
        )
    }

    private fun loadScript() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val scriptRaw = prefs.getString(KEY_SCRIPT, "") ?: ""
        val parsed = MacroScriptCodec.deserialize(scriptRaw)
        steps.clear()
        if (parsed != null) {
            steps.addAll(parsed.steps)
            repeatCount = parsed.repeatCount
        } else {
            val legacyRaw = prefs.getString(KEY_POINTS, "") ?: ""
            val legacyPoints = PointStore.deserialize(legacyRaw)
            legacyPoints.forEachIndexed { idx, pt ->
                steps.add(MacroStep(id = pt.id, order = idx, kind = StepKind.TAP, start = pt, durationMs = 60L, delayAfterMs = 350L))
            }
            repeatCount = 1
        }
        nextStepId = (steps.maxOfOrNull { it.id } ?: 0) + 1
    }

    private fun persistScript() {
        val script = MacroScript(
            id = "default",
            name = "기본 매크로",
            steps = steps.mapIndexed { idx, s -> s.copy(order = idx) },
            repeatCount = repeatCount,
        )
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString(KEY_SCRIPT, MacroScriptCodec.serialize(script))
            .apply()
    }

    private fun rebuildStepMarkers() {
        clearStepMarkers()
        if (!overlayVisible) return
        val bounds = currentBounds()
        steps.forEachIndexed { index, step ->
            when (step.kind) {
                StepKind.TAP -> {
                    val norm = step.start ?: return@forEachIndexed
                    val px = CoordinateTransform.toPixel(norm, bounds)
                    addMarkerBadge(
                        label = "${index + 1}",
                        colorInt = Color.argb(225, 14, 165, 233),
                        xPx = px.xPx.toInt(),
                        yPx = px.yPx.toInt(),
                    ) { newX, newY ->
                        val updated = CoordinateTransform.fromPixel(step.id, index, newX.toFloat(), newY.toFloat(), currentBounds())
                        steps[index] = step.copy(start = updated)
                        persistScript()
                    }
                }
                StepKind.SWIPE -> {
                    val sNorm = step.start ?: return@forEachIndexed
                    val eNorm = step.end ?: return@forEachIndexed
                    val sPx = CoordinateTransform.toPixel(sNorm, bounds)
                    val ePx = CoordinateTransform.toPixel(eNorm, bounds)
                    addMarkerBadge(
                        label = "${index + 1}S",
                        colorInt = Color.argb(225, 245, 158, 11),
                        xPx = sPx.xPx.toInt(),
                        yPx = sPx.yPx.toInt(),
                    ) { newX, newY ->
                        val updated = CoordinateTransform.fromPixel(step.id, index, newX.toFloat(), newY.toFloat(), currentBounds())
                        steps[index] = step.copy(start = updated)
                        persistScript()
                    }
                    addMarkerBadge(
                        label = "${index + 1}E",
                        colorInt = Color.argb(225, 234, 88, 12),
                        xPx = ePx.xPx.toInt(),
                        yPx = ePx.yPx.toInt(),
                    ) { newX, newY ->
                        val updated = CoordinateTransform.fromPixel(step.id, index, newX.toFloat(), newY.toFloat(), currentBounds())
                        steps[index] = step.copy(end = updated)
                        persistScript()
                    }
                }
                StepKind.WAIT, StepKind.FIND_TAP -> {}
            }
        }
    }

    private fun addMarkerBadge(
        label: String,
        colorInt: Int,
        xPx: Int,
        yPx: Int,
        onMoved: (centerX: Int, centerY: Int) -> Unit,
    ) {
        val size = (resources.displayMetrics.density * 36f).toInt().coerceAtLeast(72)
        val badge = TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 12f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorInt)
                setStroke(3, Color.WHITE)
            }
        }
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (xPx - size / 2).coerceAtLeast(0)
            y = (yPx - size / 2).coerceAtLeast(0)
        }
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        badge.setOnTouchListener { v, ev ->
            val lp = v.layoutParams as? WindowManager.LayoutParams ?: return@setOnTouchListener false
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y; touchX = ev.rawX; touchY = ev.rawY; true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (startX + (ev.rawX - touchX).toInt()).coerceAtLeast(0)
                    lp.y = (startY + (ev.rawY - touchY).toInt()).coerceAtLeast(0)
                    try {
                        windowManager.updateViewLayout(v, lp)
                    } catch (_: Exception) {
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    onMoved(lp.x + size / 2, lp.y + size / 2)
                    true
                }
                else -> false
            }
        }
        try {
            windowManager.addView(badge, params)
            markerViews.add(badge)
        } catch (_: Exception) {
        }
    }

    private fun setMarkersTouchable(touchable: Boolean) {
        markerViews.forEach { view ->
            val lp = view.layoutParams as? WindowManager.LayoutParams ?: return@forEach
            lp.flags = if (touchable) {
                lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            try {
                windowManager.updateViewLayout(view, lp)
            } catch (_: Exception) {
            }
        }
    }

    private fun clearStepMarkers() {
        markerViews.forEach { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        markerViews.clear()
    }

    private fun buildControlBar(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 14, 20, 14)
            background = GradientDrawable().apply {
                setColor(Color.argb(232, 18, 24, 38))
                cornerRadius = 28f
                setStroke(2, Color.argb(140, 56, 189, 248))
            }
        }

        val status = TextView(this).apply {
            text = "대기 중 (스텝 ${steps.size}개 · ${repeatLabel()})"
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        statusTextView = status
        root.addView(status)

        val scroller = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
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
        val btnAddTap = Button(this).apply {
            text = "+탭"
            setOnClickListener { addTapStep() }
        }
        val btnAddSwipe = Button(this).apply {
            text = "+스와이프"
            setOnClickListener { addSwipeStep() }
        }
        val btnAddWait = Button(this).apply {
            text = "+대기"
            setOnClickListener { addWaitStep() }
        }
        val btnAddFindTap = Button(this).apply {
            text = "+글자탭"
            setOnClickListener { addFindTapStep() }
        }
        val btnRemove = Button(this).apply {
            text = "-삭제"
            setOnClickListener { removeLastStep() }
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
        listOf(btnStartStop, btnPause, btnAddTap, btnAddSwipe, btnAddWait, btnAddFindTap, btnRemove, btnRepeat, btnEmergency, btnClose)
            .forEach { row.addView(it) }
        scroller.addView(row)
        root.addView(scroller)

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
                    try {
                        windowManager.updateViewLayout(root, lp)
                    } catch (_: Exception) {
                    }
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
        persistScript()
        repeatCycleBtn?.text = repeatLabel()
        updateStatus("${repeatLabel()} 설정됨")
    }
}
