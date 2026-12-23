package com.automacroking.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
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
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.automacroking.core.condition.ScreenTextMatcher
import com.automacroking.core.condition.ScreenTextNode
import com.automacroking.core.coordinate.CoordinateTransform
import com.automacroking.core.coordinate.PixelPoint
import com.automacroking.core.coordinate.PointStore
import com.automacroking.core.coordinate.ScreenBounds
import com.automacroking.core.engine.ResultStatus
import com.automacroking.core.engine.SessionEvent
import com.automacroking.core.engine.SessionState
import com.automacroking.core.engine.SessionStateMachine
import com.automacroking.core.gesture.CancellationToken
import com.automacroking.core.gesture.GestureBackend
import com.automacroking.core.gesture.GestureLogEntry
import com.automacroking.core.gesture.SequentialGestureRunner
import com.automacroking.core.macro.MacroLibrary
import com.automacroking.core.macro.MacroLibraryCodec
import com.automacroking.core.macro.MacroScript
import com.automacroking.core.macro.MacroScriptCodec
import com.automacroking.core.macro.MacroStep
import com.automacroking.core.macro.StepKind
import com.automacroking.core.text.TextEditMode
import com.automacroking.core.text.TextTransform
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * S1~S3 단일 AccessibilityService:
 * - TYPE_ACCESSIBILITY_OVERLAY 기반 플로팅 제어바 + 드래그 가능한 스텝 마커
 * - 다중 스텝(TAP / SWIPE / WAIT) + 스텝별 지연/지속시간 + repeatCount(1회/5회/무한) 실제 실행
 * - 일시정지 후 해당 스텝·반복 회차에서 정확한 재개 지원
 * - 화면 잠금/권한 해제 시 즉시 안전 중지
 */
class AutoMacroAccessibilityService : AccessibilityService(), GestureBackend {

    companion object {
        const val PREFS_NAME = "automacroking_s1_prefs"
        private const val KEY_POINTS = "saved_points_json"
        private const val KEY_SCRIPT = "saved_script_json"
        const val KEY_LIBRARY = "saved_macros_json"
        const val KEY_TARGET_TEXT = "s4_target_text"

        @Volatile
        var instance: AutoMacroAccessibilityService? = null
            private set

        @Volatile
        var lastStopReason: String? = null
            private set
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 실행 중 예약(제스처·대기·녹화 터치 복원)만 모아 지우는 핸들러. UI 갱신 콜백과 분리한다. */
    private val runnerHandler = Handler(Looper.getMainLooper())
    private lateinit var windowManager: WindowManager
    private val stateMachine = SessionStateMachine(SessionState.READY)
    private val gestureRunner = SequentialGestureRunner(this)
    private var activeToken: CancellationToken? = null

    private var controlBarView: View? = null
    private var statusTextView: TextView? = null
    private var editRowView: LinearLayout? = null
    private var collapseBtn: TextView? = null
    private var startStopBtn: TextView? = null
    private var pauseResumeBtn: TextView? = null
    private var recordBtn: TextView? = null
    private var repeatCycleBtn: TextView? = null
    private var editPopupView: View? = null
    private var recordOverlayView: View? = null
    private var recordOverlayParams: WindowManager.LayoutParams? = null
    private var isForwardingRecordedTouch = false
    private var recordOcrEnabled = true
    private var recordOcrBtn: TextView? = null
    private var pixelOcrHelper: PixelOcrHelper? = null

    private fun ocrHelper(): PixelOcrHelper = pixelOcrHelper ?: PixelOcrHelper().also { pixelOcrHelper = it }
    private var overlayVisible = false
    private var barCollapsed = false
    private var markersVisible = true
    private var markersToggleBtn: TextView? = null
    private var isRecording = false
    private var lastRecordAtMs = 0L
    private var lastRecordX = -1f
    private var lastRecordY = -1f
    private var lastGlobalRecordAtMs = 0L
    private var lastGlobalRecordAction = ""

    private var repeatCount = 1
    private var activeMacroId = "default"
    private var activeMacroName = "기본 매크로"
    private val steps = mutableListOf<MacroStep>()
    private var nextStepId = 1

    private var currentIteration = 1
    private var currentStepIndex = 0
    private var pausedIteration = 1
    private var pausedStepIndex = 0

    /** 일시정지 시 재개할 지점. 스텝 실행 중에는 현재 스텝, 스텝 사이 대기 중에는 다음 스텝을 가리킨다. */
    private var resumeIteration = 1
    private var resumeIndex = 0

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
        if (!isRecording || event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return

        // Capture keyboard / text input during recording even while recordOverlayView is attached
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
            val src = event.source
            if (src?.isPassword == true) return
            if (event.addedCount == 0 && event.removedCount == 0) return
            val typed = event.text?.joinToString("")?.trim()?.ifEmpty {
                src?.text?.toString()?.trim().orEmpty()
            }.orEmpty()
            if (typed.isEmpty()) return

            val now = SystemClock.elapsedRealtime()
            val gap = if (lastRecordAtMs > 0L) (now - lastRecordAtMs).coerceIn(100L, 60_000L) else 450L
            val last = steps.lastOrNull()
            if (last != null && last.kind == StepKind.SET_TEXT && (now - lastRecordAtMs) < 3000L) {
                steps[steps.lastIndex] = last.copy(targetText = typed)
            } else {
                if (steps.isNotEmpty()) {
                    steps[steps.lastIndex] = steps.last().copy(delayAfterMs = gap)
                }
                val id = nextStepId++
                steps.add(
                    MacroStep(
                        id = id,
                        order = steps.size,
                        kind = StepKind.SET_TEXT,
                        durationMs = 60L,
                        delayAfterMs = 450L,
                        textMode = "REPLACE_ALL",
                        targetText = typed,
                    ),
                )
            }
            lastRecordAtMs = now
            persistScript()
            updateStatus("녹화 중 (${steps.size}스텝 · 입력[$typed])")
            return
        }

        val isClick = event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        val isLongClick = event.eventType == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
        if (!isClick && !isLongClick) return

        // Capture system NavigationBar clicks even when OS handles the touch above recordOverlayView
        if (pkg == "com.android.systemui" && isClick) {
            val src = event.source
            val viewId = src?.viewIdResourceName?.lowercase().orEmpty()
            val desc = (event.contentDescription?.toString()
                ?: src?.contentDescription?.toString()
                ?: event.text?.joinToString(" ")
                ?: "").lowercase()
            val sysAction = when {
                viewId.endsWith(":id/back") || desc.contains("뒤로") || desc.contains("이전") || desc == "back" -> "BACK"
                viewId.endsWith(":id/home") || desc == "홈" || desc.contains("홈 화면") || desc == "home" -> "HOME"
                viewId.endsWith(":id/recent_apps") || desc.contains("최근") || desc.contains("recent") || desc.contains("overview") -> "RECENTS"
                else -> null
            }
            if (sysAction != null) {
                recordGlobalActionFromSystem(sysAction, executeNow = false)
                return
            }
        }

        if (recordOverlayView != null) return
        if (pkg == packageName) return
        val src = event.source ?: return
        if (src.isPassword) return

        val rect = Rect()
        var node: AccessibilityNodeInfo? = src
        var depth = 0
        while (node != null && depth < 4) {
            node.getBoundsInScreen(rect)
            if (!rect.isEmpty) break
            node = node.parent
            depth += 1
        }
        if (rect.isEmpty) return

        val cx = rect.exactCenterX()
        val cy = rect.exactCenterY()
        val now = SystemClock.elapsedRealtime()
        if (lastRecordAtMs > 0L && (now - lastRecordAtMs) < 250L &&
            kotlin.math.abs(cx - lastRecordX) < 24f && kotlin.math.abs(cy - lastRecordY) < 24f
        ) {
            return
        }
        val gap = if (lastRecordAtMs > 0L) (now - lastRecordAtMs).coerceIn(100L, 10000L) else 350L
        lastRecordAtMs = now
        lastRecordX = cx
        lastRecordY = cy

        val bounds = currentBounds()
        val id = nextStepId++
        val idx = steps.size
        val pt = CoordinateTransform.fromPixel(
            id = id,
            order = idx,
            xPx = cx,
            yPx = cy,
            bounds = bounds,
        )
        val kind = if (isLongClick) StepKind.LONG_PRESS else StepKind.TAP
        val dur = if (isLongClick) 800L else 60L
        steps.add(MacroStep(id = id, order = idx, kind = kind, start = pt, durationMs = dur, delayAfterMs = gap))
        persistScript()
        mainHandler.post {
            rebuildStepMarkers()
            val label = if (isLongClick) "롱탭" else "탭"
            updateStatus("녹화 중 (${steps.size}스텝 · $label)")
        }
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
        pixelOcrHelper?.close()
        pixelOcrHelper = null
        runnerHandler.removeCallbacksAndMessages(null)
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

    fun logsSnapshot(): List<GestureLogEntry> = gestureRunner.logsSnapshot()

    fun reloadActiveLibrary() {
        loadScript()
        if (overlayVisible) {
            rebuildStepMarkers()
            repeatCycleBtn?.text = repeatLabel()
            updateStatus("$activeMacroName (${steps.size}스텝 · ${repeatLabel()})")
        }
    }

    fun showControlBar() {
        if (overlayVisible) return
        val bar = buildControlBar()
        val topOffset = (resources.displayMetrics.density * 48f).toInt()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (resources.displayMetrics.density * 8f).toInt()
            y = topOffset
        }.also { applyFullDisplayOverlayParams(it) }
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
        isRecording = false
        removeRecordOverlay()
        emergencyStop("제어바가 닫혀 실행을 중지했습니다.")
        dismissStepEditPopup()
        clearStepMarkers()
        controlBarView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        // 제거한 뷰 계층이 서비스에 남아 메모리 누수가 되지 않도록 참조를 끊는다.
        controlBarView = null
        statusTextView = null
        editRowView = null
        collapseBtn = null
        startStopBtn = null
        pauseResumeBtn = null
        recordBtn = null
        repeatCycleBtn = null
        markersToggleBtn = null
        recordOcrBtn = null
        overlayVisible = false
    }

    fun emergencyStop(reason: String) {
        lastStopReason = reason
        activeToken?.cancel()
        activeToken = null
        // 실행 예약만 지운다. UI 갱신(mainHandler)과 마커 롱프레스 감지는 건드리지 않는다.
        runnerHandler.removeCallbacksAndMessages(null)
        if (isForwardingRecordedTouch) {
            restoreRecordOverlayTouchable()
        }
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
        dispatchTap(point, 60L, token, onFinished)
    }

    override fun dispatchTap(
        point: PixelPoint,
        durationMs: Long,
        token: CancellationToken,
        onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
    ) {
        if (token.isCancelled) {
            onFinished(false, false)
            return
        }
        val path = Path().apply { moveTo(point.xPx, point.yPx) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(20L, 10000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val accepted = try {
            dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        onFinished(true, true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        onFinished(true, false)
                    }
                },
                runnerHandler,
            )
        } catch (_: Exception) {
            false
        }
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
        val accepted = try {
            dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        onFinished(true, true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        onFinished(true, false)
                    }
                },
                runnerHandler,
            )
        } catch (_: Exception) {
            false
        }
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
        runnerHandler.postDelayed({
            if (!token.isCancelled) {
                onElapsed()
            }
        }, delayMs)
    }

    override fun findTextCenterAsync(
        targetText: String,
        stepId: Int,
        bounds: ScreenBounds,
        onResult: (PixelPoint?) -> Unit,
    ) {
        val uiHit = findTextCenter(targetText, stepId, bounds)
        if (uiHit != null) {
            onResult(uiHit)
            return
        }
        ocrHelper().findTextCenterOnScreen(this, targetText) { pt ->
            onResult(pt?.let { PixelPoint(stepId, it.first, it.second) })
        }
    }

    override fun findTextCenter(
        targetText: String,
        stepId: Int,
        bounds: ScreenBounds,
    ): PixelPoint? {
        try {
            val root = rootInActiveWindow ?: return null
            val collected = mutableListOf<ScreenTextNode>()
            fun collect(node: AccessibilityNodeInfo?, depth: Int) {
                if (node == null || depth > 32) return
                val rect = Rect()
                node.getBoundsInScreen(rect)
                val txt = node.text?.toString() ?: ""
                val desc = node.contentDescription?.toString() ?: ""
                // 글자가 있어도 경계가 비어 있으면 누를 수 없는 노드이므로 제외한다.
                if (!rect.isEmpty && (txt.isNotBlank() || desc.isNotBlank())) {
                    collected.add(
                        ScreenTextNode(
                            text = txt,
                            contentDesc = desc,
                            centerX = rect.exactCenterX(),
                            centerY = rect.exactCenterY(),
                            visibleToUser = node.isVisibleToUser,
                            areaPx = rect.width().toLong() * rect.height().toLong(),
                        ),
                    )
                }
                for (i in 0 until node.childCount) {
                    collect(node.getChild(i), depth + 1)
                }
            }
            collect(root, 0)
            return ScreenTextMatcher.findMatch(targetText, collected, bounds, stepId)
        } catch (_: Exception) {
            // 화면 전환 중 사라진 노드를 읽다가 예외가 나도 매크로를 죽이지 않는다.
            return null
        }
    }

    override fun performSetText(
        step: MacroStep,
        iteration: Int,
    ): ResultStatus {
        return try {
            val root = rootInActiveWindow ?: return ResultStatus.FAILED
            // 포커스가 비밀번호 입력창에 있을 때는 다른 입력창을 찾아 대신 쓰지 않고 즉시 중단한다.
            val focusedInput = try {
                root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            } catch (_: Exception) {
                null
            }
            if (focusedInput?.isPassword == true) return ResultStatus.FAILED

            val node = findEditableNode(root) ?: return ResultStatus.FAILED
            if (node.isPassword) return ResultStatus.FAILED

            val existing = node.text?.toString() ?: ""
            val now = Date()
            val vars = mapOf(
                "count" to iteration.toString(),
                "date" to SimpleDateFormat("yyyy-MM-dd", Locale.KOREA).format(now),
                "time" to SimpleDateFormat("HH:mm:ss", Locale.KOREA).format(now),
            )
            val mode = TextEditMode.fromNameOrDefault(step.textMode)
            val nextText = TextTransform.apply(
                existing = existing,
                mode = mode,
                payload = step.targetText,
                findText = step.findText,
                vars = vars,
            )
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, nextText)
            }
            val accepted = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (!accepted) return ResultStatus.FAILED
            node.refresh()
            val after = node.text?.toString()
            if (after == nextText) ResultStatus.SUCCESS else ResultStatus.UNVERIFIED
        } catch (_: Exception) {
            // 화면 전환으로 사라진 노드에 접근하면 예외가 날 수 있다. 매크로를 죽이지 않고 실패로 기록한다.
            ResultStatus.FAILED
        }
    }

    private fun findEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable && !focused.isPassword && focused.isVisibleToUser) {
            return focused
        }
        fun walk(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
            if (node == null || depth > 32) return null
            if (node.isEditable && !node.isPassword && node.isVisibleToUser) return node
            for (i in 0 until node.childCount) {
                val found = walk(node.getChild(i), depth + 1)
                if (found != null) return found
            }
            return null
        }
        return walk(root, 0)
    }

    override fun launchApp(packageName: String): Boolean {
        if (packageName.isBlank()) return false
        return try {
            val intent = packageManager.getLaunchIntentForPackage(packageName) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun applyFullDisplayOverlayParams(params: WindowManager.LayoutParams) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            params.fitInsetsTypes = 0
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }

    override fun performGlobalActionStep(actionName: String): Boolean {
        val code = when (actionName.uppercase()) {
            "BACK" -> GLOBAL_ACTION_BACK
            "HOME" -> GLOBAL_ACTION_HOME
            "RECENTS" -> GLOBAL_ACTION_RECENTS
            "NOTIFICATIONS" -> GLOBAL_ACTION_NOTIFICATIONS
            "QUICK_SETTINGS" -> GLOBAL_ACTION_QUICK_SETTINGS
            else -> return false
        }
        return performGlobalAction(code)
    }

    private fun recordGlobalActionFromSystem(
        actionName: String,
        executeNow: Boolean,
        gapOverrideMs: Long? = null,
    ) {
        val now = SystemClock.elapsedRealtime()
        if (actionName == lastGlobalRecordAction && (now - lastGlobalRecordAtMs) < 450L) {
            if (executeNow) performGlobalActionStep(actionName)
            return
        }
        val gap = gapOverrideMs ?: if (lastRecordAtMs > 0L) (now - lastRecordAtMs).coerceIn(100L, 60_000L) else 450L
        lastRecordAtMs = now
        lastGlobalRecordAtMs = now
        lastGlobalRecordAction = actionName
        if (steps.isNotEmpty()) {
            steps[steps.lastIndex] = steps.last().copy(delayAfterMs = gap)
        }
        val id = nextStepId++
        steps.add(
            MacroStep(
                id = id,
                order = steps.size,
                kind = StepKind.GLOBAL_ACTION,
                durationMs = 60L,
                delayAfterMs = 450L,
                targetText = actionName,
            ),
        )
        persistScript()
        updateStatus("녹화 중 (${steps.size}스텝 · 시스템[$actionName] · 지연 ${gap}ms)")
        if (executeNow) {
            performGlobalActionStep(actionName)
        }
    }

    private fun toggleRecording() {
        if (stateMachine.state == SessionState.RUNNING || stateMachine.state == SessionState.PAUSED) return
        isRecording = !isRecording
        lastRecordAtMs = if (isRecording) SystemClock.elapsedRealtime() else 0L
        lastRecordX = -1f
        lastRecordY = -1f
        if (isRecording) {
            dismissStepEditPopup()
            clearStepMarkers()
            attachRecordOverlay()
        } else {
            removeRecordOverlay()
            rebuildStepMarkers()
        }
        recordBtn?.text = if (isRecording) "■ 녹화중" else "● 녹화"
        (recordBtn?.background as? GradientDrawable)?.setColor(
            if (isRecording) Color.rgb(220, 38, 38) else Color.rgb(88, 28, 135),
        )
        updateStatus(
            if (isRecording) "녹화 중 — 화면 어디든 터치·길게누르기·스와이프 기록 (제어바 제외)"
            else "녹화 종료 (총 ${steps.size}개)",
        )
    }

    private fun attachRecordOverlay() {
        if (recordOverlayView != null) return
        val density = resources.displayMetrics.density
        val view = View(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.argb(14, 220, 38, 38))
                setStroke((density * 2f).toInt().coerceAtLeast(2), Color.argb(140, 220, 38, 38))
            }
            var downX = 0f
            var downY = 0f
            var downTime = 0L
            setOnTouchListener { _, ev ->
                if (!isRecording || isForwardingRecordedTouch) return@setOnTouchListener false
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX
                        downY = ev.rawY
                        downTime = ev.eventTime
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val upX = ev.rawX
                        val upY = ev.rawY
                        val holdMs = (ev.eventTime - downTime).coerceIn(40L, 10000L)
                        val dist = Math.hypot((upX - downX).toDouble(), (upY - downY).toDouble()).toFloat()
                        val swipeThreshold = density * 24f
                        val now = SystemClock.elapsedRealtime()
                        val gap = if (lastRecordAtMs > 0L) (now - lastRecordAtMs).coerceIn(100L, 60000L) else 350L
                        val bounds = currentBounds()
                        val isSwipe = dist > swipeThreshold
                        val isLongPress = !isSwipe && holdMs >= 450L

                        // Detect system bar touches -> GLOBAL_ACTION (3-button nav bar only, no edge swipe)
                        val insets = windowManager.currentWindowMetrics.windowInsets
                        val statusInsets = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
                        val cutoutInsets = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
                        val navInsets = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())
                        val statusBarZone = maxOf(statusInsets.top, cutoutInsets.top).toFloat().coerceAtLeast(dp(24).toFloat())
                        val navBarZone = navInsets.bottom.toFloat()
                        val systemBarAction: String? = when {
                            downY <= statusBarZone -> {
                                if (isSwipe && (upY - downY) > bounds.heightPx * 0.35f) "QUICK_SETTINGS" else "NOTIFICATIONS"
                            }
                            navBarZone > 0f && downY >= (bounds.heightPx - navBarZone) -> {
                                when {
                                    downX < bounds.widthPx * 0.37f -> "RECENTS"
                                    downX > bounds.widthPx * 0.63f -> "BACK"
                                    else -> "HOME"
                                }
                            }
                            else -> null
                        }
                        if (systemBarAction != null) {
                            // 이전 기록 시각을 먼저 덮지 않고 넘겨야 실제 터치 간격이 그대로 지연으로 저장된다.
                            recordGlobalActionFromSystem(systemBarAction, executeNow = true, gapOverrideMs = gap)
                            return@setOnTouchListener true
                        }

                        lastRecordAtMs = now
                        lastRecordX = downX
                        lastRecordY = downY
                        if (steps.isNotEmpty()) {
                            steps[steps.lastIndex] = steps.last().copy(delayAfterMs = gap)
                        }
                        val id = nextStepId++
                        val idx = steps.size

                        val startPt = CoordinateTransform.fromPixel(id, idx, downX, downY, bounds)
                        val detectedText = if (recordOcrEnabled && !isSwipe && !isLongPress) findTextAtPoint(downX, downY) else null

                        val (step, label, forwardDur) = when {
                            isSwipe -> {
                                val endPt = CoordinateTransform.fromPixel(id, idx, upX, upY, bounds)
                                val swipeDur = holdMs.coerceIn(150L, 2000L)
                                Triple(
                                    MacroStep(
                                        id = id,
                                        order = idx,
                                        kind = StepKind.SWIPE,
                                        start = startPt,
                                        end = endPt,
                                        durationMs = swipeDur,
                                        delayAfterMs = 350L,
                                    ),
                                    "스와이프",
                                    swipeDur,
                                )
                            }
                            isLongPress -> Triple(
                                MacroStep(
                                    id = id,
                                    order = idx,
                                    kind = StepKind.LONG_PRESS,
                                    start = startPt,
                                    durationMs = holdMs,
                                    delayAfterMs = 350L,
                                ),
                                "롱탭",
                                holdMs,
                            )
                            !detectedText.isNullOrBlank() -> Triple(
                                MacroStep(
                                    id = id,
                                    order = idx,
                                    kind = StepKind.FIND_TAP,
                                    start = startPt,
                                    durationMs = 60L,
                                    delayAfterMs = 350L,
                                    targetText = detectedText,
                                ),
                                "글자[$detectedText]",
                                55L,
                            )
                            else -> Triple(
                                MacroStep(
                                    id = id,
                                    order = idx,
                                    kind = StepKind.TAP,
                                    start = startPt,
                                    durationMs = 60L,
                                    delayAfterMs = 350L,
                                ),
                                "탭",
                                55L,
                            )
                        }
                        steps.add(step)
                        persistScript()
                        updateStatus("녹화 중 (${steps.size}스텝 · $label · 지연 ${gap}ms)")
                        if (recordOcrEnabled && !isSwipe && !isLongPress && detectedText.isNullOrBlank()) {
                            val recordedId = id
                            ocrHelper().recognizeNearPoint(this@AutoMacroAccessibilityService, downX, downY) { ocrText ->
                                if (!ocrText.isNullOrBlank()) {
                                    val idxToUpdate = steps.indexOfFirst { it.id == recordedId }
                                    if (idxToUpdate >= 0) {
                                        steps[idxToUpdate] = steps[idxToUpdate].copy(
                                            kind = StepKind.FIND_TAP,
                                            targetText = ocrText,
                                        )
                                        persistScript()
                                        if (isRecording) {
                                            updateStatus("녹화 중 (${steps.size}스텝 · OCR[$ocrText] · 지연 ${gap}ms)")
                                        }
                                    }
                                }
                            }
                        }
                        forwardRecordedTouch(downX, downY, upX, upY, isSwipe, forwardDur)
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> true
                    else -> true
                }
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).also { applyFullDisplayOverlayParams(it) }
        try {
            windowManager.addView(view, params)
            recordOverlayView = view
            recordOverlayParams = params
            // Keep control bar above the recording capture layer so ■ 녹화중 stays clickable
            controlBarView?.let { bar ->
                val barParams = bar.layoutParams as? WindowManager.LayoutParams
                if (barParams != null) {
                    try {
                        windowManager.removeView(bar)
                        windowManager.addView(bar, barParams)
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (e: Exception) {
            Toast.makeText(this, "녹화 레이어 표시 실패: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun forwardRecordedTouch(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        isSwipe: Boolean,
        durationMs: Long,
    ) {
        val overlay = recordOverlayView ?: return
        val params = recordOverlayParams ?: return
        isForwardingRecordedTouch = true
        // Hide + untouchable so injected gesture NEVER hits our own capture overlay on Android 12~16
        overlay.visibility = View.GONE
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        try {
            windowManager.updateViewLayout(overlay, params)
        } catch (_: Exception) {
        }

        val restoreRunnable = Runnable { restoreRecordOverlayTouchable() }
        runnerHandler.postDelayed(restoreRunnable, durationMs + 550L)

        runnerHandler.postDelayed({
            val path = Path().apply {
                moveTo(startX, startY)
                if (isSwipe) {
                    lineTo(endX, endY)
                }
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceAtLeast(40L))
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val dispatched = try {
                dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            runnerHandler.removeCallbacks(restoreRunnable)
                            restoreRecordOverlayTouchable()
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            runnerHandler.removeCallbacks(restoreRunnable)
                            restoreRecordOverlayTouchable()
                        }
                    },
                    runnerHandler,
                )
            } catch (_: Exception) {
                false
            }
            if (!dispatched) {
                runnerHandler.removeCallbacks(restoreRunnable)
                restoreRecordOverlayTouchable()
            }
        }, 55L)
    }

    private fun restoreRecordOverlayTouchable() {
        isForwardingRecordedTouch = false
        val overlay = recordOverlayView ?: return
        val params = recordOverlayParams ?: return
        if (!isRecording) return
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        overlay.visibility = View.VISIBLE
        try {
            windowManager.updateViewLayout(overlay, params)
        } catch (_: Exception) {
        }
    }

    private fun findTextAtPoint(xPx: Float, yPx: Float): String? {
        val px = xPx.toInt()
        val py = yPx.toInt()
        var bestText: String? = null
        var bestArea = Long.MAX_VALUE

        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null) return
            if (node.isPassword) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (rect.contains(px, py)) {
                val raw = (node.text?.toString() ?: node.contentDescription?.toString()).orEmpty()
                    .replace('\n', ' ')
                    .trim()
                if (raw.isNotEmpty() && raw.length <= 30) {
                    val area = rect.width().toLong() * rect.height().toLong()
                    if (area in 1 until bestArea) {
                        bestArea = area
                        bestText = raw
                    }
                }
            }
            for (i in 0 until node.childCount) {
                visit(node.getChild(i))
            }
        }

        try {
            windows?.forEach { win ->
                val root = win.root ?: return@forEach
                if (root.packageName?.toString() == packageName) return@forEach
                visit(root)
            }
            if (bestText == null) {
                val root = rootInActiveWindow
                if (root != null && root.packageName?.toString() != packageName) {
                    visit(root)
                }
            }
        } catch (_: Exception) {
        }
        return bestText
    }

    private fun removeRecordOverlay() {
        isForwardingRecordedTouch = false
        recordOverlayView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        recordOverlayView = null
        recordOverlayParams = null
    }

    private fun startExecution(fromIteration: Int = 1, fromIndex: Int = 0) {
        if (isRecording) {
            toggleRecording()
        }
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
        resumeIteration = fromIteration
        resumeIndex = fromIndex
        setMarkersTouchable(false)
        refreshButtons()

        val bounds = currentBounds()
        val snapshot = steps.toList()
        val targetRepeat = repeatCount

        // Wait 60ms so WindowManager commits FLAG_NOT_TOUCHABLE on markers before step #1 dispatches
        runnerHandler.postDelayed({
            if (activeToken !== token || token.isCancelled) return@postDelayed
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
                    // 스텝 실행 중에 일시정지하면 이 스텝부터 다시 시작하는 것이 가장 안전하다.
                    resumeIteration = progress.iteration
                    resumeIndex = progress.stepIndex
                    val repeatText = if (progress.repeatCount == 0) {
                        "무한 #${progress.iteration}"
                    } else {
                        "${progress.iteration}/${progress.repeatCount}회"
                    }
                    mainHandler.post {
                        updateStatus("실행 중 ($repeatText · 스텝 ${progress.stepIndex + 1}/${progress.totalSteps})")
                    }
                },
                onAdvance = { iteration, nextIndex ->
                    // 스텝이 끝나고 대기 중이면 다음 스텝부터 재개한다(완료한 스텝 중복 실행 방지).
                    resumeIteration = iteration
                    resumeIndex = nextIndex
                },
                boundsProvider = { currentBounds() },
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
        }, 60L)
    }

    private fun togglePauseResume() {
        when (stateMachine.state) {
            SessionState.RUNNING -> {
                pausedIteration = resumeIteration
                pausedStepIndex = resumeIndex
                stateMachine.dispatch(SessionEvent.PAUSE)
                activeToken?.cancel()
                activeToken = null
                runnerHandler.removeCallbacksAndMessages(null)
                if (isForwardingRecordedTouch) {
                    restoreRecordOverlayTouchable()
                }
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

    private fun addLongPressStep() {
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
        steps.add(MacroStep(id = id, order = idx, kind = StepKind.LONG_PRESS, start = pt, durationMs = 800L, delayAfterMs = 350L))
        persistScript()
        rebuildStepMarkers()
        updateStatus("+롱탭(800ms) #$id 추가 (총 ${steps.size}개)")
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

    private fun addFindTapStep(customQuery: String? = null) {
        val defaultQuery = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(KEY_TARGET_TEXT, "확인")
            ?.trim()
            ?.ifEmpty { "확인" } ?: "확인"
        val target = (customQuery ?: defaultQuery).trim().ifEmpty { "확인" }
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
        updateStatus("+글자 '$target' #$id 추가 (총 ${steps.size}개)")
    }

    private fun addSetTextStep(payload: String, mode: TextEditMode, findText: String = "") {
        val idx = steps.size
        val id = nextStepId++
        steps.add(
            MacroStep(
                id = id,
                order = idx,
                kind = StepKind.SET_TEXT,
                durationMs = 60L,
                delayAfterMs = 350L,
                targetText = payload,
                textMode = mode.name,
                findText = findText,
            ),
        )
        persistScript()
        updateStatus("+입력 #$id 추가 (총 ${steps.size}개)")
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
        val libRaw = prefs.getString(KEY_LIBRARY, "") ?: ""
        val lib = MacroLibraryCodec.deserialize(libRaw, enforceImportLimits = false)
        val parsed = if (lib != null) {
            lib.scripts.firstOrNull { it.id == lib.activeId } ?: lib.scripts.first()
        } else {
            val scriptRaw = prefs.getString(KEY_SCRIPT, "") ?: ""
            MacroScriptCodec.deserialize(scriptRaw)
        }
        steps.clear()
        if (parsed != null) {
            activeMacroId = parsed.id
            activeMacroName = parsed.name
            steps.addAll(parsed.steps)
            repeatCount = parsed.repeatCount
        } else {
            activeMacroId = "default"
            activeMacroName = "기본 매크로"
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
        val current = MacroScript(
            id = activeMacroId,
            name = activeMacroName,
            steps = steps.mapIndexed { idx, s -> s.copy(order = idx) },
            repeatCount = repeatCount,
        )
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val existingLib = MacroLibraryCodec.deserialize(prefs.getString(KEY_LIBRARY, "") ?: "", enforceImportLimits = false)
        val updatedScripts = if (existingLib != null) {
            val replaced = existingLib.scripts.map { if (it.id == current.id) current else it }
            if (replaced.any { it.id == current.id }) replaced else replaced + current
        } else {
            listOf(current)
        }
        val nextLib = MacroLibrary(schemaVersion = 1, activeId = current.id, scripts = updatedScripts)
        prefs.edit()
            .putString(KEY_SCRIPT, MacroScriptCodec.serialize(current))
            .putString(KEY_LIBRARY, MacroLibraryCodec.serialize(nextLib))
            .apply()
    }

    private fun rebuildStepMarkers() {
        clearStepMarkers()
        if (!overlayVisible || isRecording || !markersVisible) return
        val bounds = currentBounds()
        steps.forEachIndexed { index, step ->
            when (step.kind) {
                StepKind.TAP -> {
                    val norm = step.start ?: return@forEachIndexed
                    val px = CoordinateTransform.toPixel(norm, bounds)
                    addMarkerBadge(
                        label = "${index + 1}",
                        colorInt = Color.argb(230, 14, 165, 233),
                        xPx = px.xPx.toInt(),
                        yPx = px.yPx.toInt(),
                        onLongPress = { showStepEditPopup(index) },
                    ) { newX, newY ->
                        val updated = CoordinateTransform.fromPixel(step.id, index, newX.toFloat(), newY.toFloat(), currentBounds())
                        steps[index] = step.copy(start = updated)
                        persistScript()
                    }
                }
                StepKind.LONG_PRESS -> {
                    val norm = step.start ?: return@forEachIndexed
                    val px = CoordinateTransform.toPixel(norm, bounds)
                    addMarkerBadge(
                        label = "${index + 1}L",
                        colorInt = Color.argb(230, 139, 92, 246),
                        xPx = px.xPx.toInt(),
                        yPx = px.yPx.toInt(),
                        onLongPress = { showStepEditPopup(index) },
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
                        colorInt = Color.argb(230, 245, 158, 11),
                        xPx = sPx.xPx.toInt(),
                        yPx = sPx.yPx.toInt(),
                        onLongPress = { showStepEditPopup(index) },
                    ) { newX, newY ->
                        val updated = CoordinateTransform.fromPixel(step.id, index, newX.toFloat(), newY.toFloat(), currentBounds())
                        steps[index] = step.copy(start = updated)
                        persistScript()
                    }
                    addMarkerBadge(
                        label = "${index + 1}E",
                        colorInt = Color.argb(230, 234, 88, 12),
                        xPx = ePx.xPx.toInt(),
                        yPx = ePx.yPx.toInt(),
                        onLongPress = { showStepEditPopup(index) },
                    ) { newX, newY ->
                        val updated = CoordinateTransform.fromPixel(step.id, index, newX.toFloat(), newY.toFloat(), currentBounds())
                        steps[index] = step.copy(end = updated)
                        persistScript()
                    }
                }
                StepKind.WAIT, StepKind.FIND_TAP, StepKind.SET_TEXT, StepKind.WAIT_FOR_TEXT, StepKind.GLOBAL_ACTION, StepKind.LAUNCH_APP -> {}
            }
        }
        // 실행 중에 회전 등으로 마커를 다시 그려도 새 마커가 터치를 가로채지 않게 상태를 다시 적용한다.
        if (stateMachine.state == SessionState.RUNNING || stateMachine.state == SessionState.PAUSED) {
            setMarkersTouchable(false)
        }
    }

    private fun dp(value: Int): Int = (resources.displayMetrics.density * value).toInt().coerceAtLeast(1)

    private fun addMarkerBadge(
        label: String,
        colorInt: Int,
        xPx: Int,
        yPx: Int,
        onLongPress: () -> Unit,
        onMoved: (centerX: Int, centerY: Int) -> Unit,
    ) {
        val size = dp(40)
        val badge = TextView(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 12f
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(colorInt)
                setStroke(dp(2), Color.WHITE)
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
            applyFullDisplayOverlayParams(this)
        }
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val longPressTimeout = ViewConfiguration.getLongPressTimeout().toLong()
        var startX = 0
        var startY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        var longPressed = false
        val longPressRunnable = Runnable {
            if (!moved) {
                longPressed = true
                onLongPress()
            }
        }
        badge.setOnTouchListener { v, ev ->
            val lp = v.layoutParams as? WindowManager.LayoutParams ?: return@setOnTouchListener false
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y; touchX = ev.rawX; touchY = ev.rawY
                    moved = false
                    longPressed = false
                    mainHandler.removeCallbacks(longPressRunnable)
                    mainHandler.postDelayed(longPressRunnable, longPressTimeout)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - touchX
                    val dy = ev.rawY - touchY
                    if (!moved && (kotlin.math.abs(dx) > touchSlop || kotlin.math.abs(dy) > touchSlop)) {
                        moved = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }
                    if (moved && !longPressed) {
                        lp.x = (startX + dx.toInt()).coerceAtLeast(0)
                        lp.y = (startY + dy.toInt()).coerceAtLeast(0)
                        try {
                            windowManager.updateViewLayout(v, lp)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    // 실제로 드래그한 경우에만 좌표를 저장한다(단순 탭으로 반올림 저장이 반복되지 않게).
                    if (!longPressed && moved && ev.action == MotionEvent.ACTION_UP) {
                        onMoved(lp.x + size / 2, lp.y + size / 2)
                    }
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

    private fun showStepEditPopup(stepIndex: Int) {
        if (stepIndex !in steps.indices) return
        if (stateMachine.state == SessionState.RUNNING) return
        dismissStepEditPopup()
        val step = steps[stepIndex]

        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            setOnClickListener { dismissStepEditPopup() }
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 30, 46))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.argb(180, 56, 189, 248))
            }
            setOnClickListener { /* consume click inside card */ }
        }

        val kindLabel = when (step.kind) {
            StepKind.TAP -> "탭"
            StepKind.LONG_PRESS -> "롱탭(길게)"
            StepKind.SWIPE -> "스와이프"
            StepKind.WAIT -> "대기"
            StepKind.FIND_TAP -> "글자탭"
            StepKind.SET_TEXT -> "텍스트입력"
            StepKind.WAIT_FOR_TEXT -> "조건대기"
            StepKind.GLOBAL_ACTION -> "시스템동작"
            StepKind.LAUNCH_APP -> "앱실행"
        }
        card.addView(TextView(this).apply {
            text = "스텝 #${stepIndex + 1} · $kindLabel 설정"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, android.graphics.Typeface.BOLD)
        })

        var editTargetText: EditText? = null
        var selectedGlobalAction = step.targetText.ifBlank { "BACK" }.uppercase()
        if (step.kind == StepKind.FIND_TAP || step.kind == StepKind.SET_TEXT || step.kind == StepKind.WAIT_FOR_TEXT) {
            card.addView(TextView(this).apply {
                text = when (step.kind) {
                    StepKind.FIND_TAP -> "찾을 글자 (쉼표 , 로 여러 개 지정)"
                    StepKind.WAIT_FOR_TEXT -> "대기할 글자 (쉼표 , 로 여러 개 지정)"
                    else -> "입력할 텍스트 ({count}, {date}, {time})"
                }
                setTextColor(Color.rgb(203, 213, 225))
                textSize = 12f
                setPadding(0, dp(10), 0, dp(4))
            })
            editTargetText = EditText(this).apply {
                setText(step.targetText)
                setTextColor(Color.WHITE)
                setHintTextColor(Color.GRAY)
                setBackgroundColor(Color.rgb(38, 46, 66))
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }
            card.addView(editTargetText)
        } else if (step.kind == StepKind.GLOBAL_ACTION) {
            card.addView(TextView(this).apply {
                text = "시스템 동작 선택"
                setTextColor(Color.rgb(203, 213, 225))
                textSize = 12f
                setPadding(0, dp(10), 0, dp(4))
            })
            fun globalLabel(code: String) = when (code) {
                "HOME" -> "홈 (HOME)"
                "RECENTS" -> "최근앱 (RECENTS)"
                "NOTIFICATIONS" -> "알림바 (NOTIFICATIONS)"
                "QUICK_SETTINGS" -> "빠른설정 (QUICK_SETTINGS)"
                else -> "뒤로 (BACK)"
            }
            lateinit var globalBtn: TextView
            globalBtn = makeChip(globalLabel(selectedGlobalAction), Color.rgb(51, 65, 85)) {
                selectedGlobalAction = when (selectedGlobalAction) {
                    "BACK" -> "HOME"
                    "HOME" -> "RECENTS"
                    "RECENTS" -> "NOTIFICATIONS"
                    "NOTIFICATIONS" -> "QUICK_SETTINGS"
                    else -> "BACK"
                }
                globalBtn.text = globalLabel(selectedGlobalAction)
            }
            card.addView(globalBtn)
        }

        val bounds = currentBounds()
        var editStartX: EditText? = null
        var editStartY: EditText? = null
        var editEndX: EditText? = null
        var editEndY: EditText? = null
        if (step.kind == StepKind.TAP || step.kind == StepKind.LONG_PRESS || step.kind == StepKind.SWIPE) {
            val startPx = step.start?.let { CoordinateTransform.toPixel(it, bounds) }
            card.addView(TextView(this).apply {
                text = if (step.kind == StepKind.SWIPE) "시작 좌표 X / Y (px)" else "터치 좌표 X / Y (px)"
                setTextColor(Color.rgb(203, 213, 225))
                textSize = 12f
                setPadding(0, dp(10), 0, dp(4))
            })
            val xyRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            editStartX = EditText(this).apply {
                setText((startPx?.xPx?.toInt() ?: (bounds.widthPx / 2)).toString())
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.rgb(38, 46, 66))
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
            editStartY = EditText(this).apply {
                setText((startPx?.yPx?.toInt() ?: (bounds.heightPx / 2)).toString())
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setTextColor(Color.WHITE)
                setBackgroundColor(Color.rgb(38, 46, 66))
                setPadding(dp(8), dp(6), dp(8), dp(6))
            }
            xyRow.addView(editStartX, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
            xyRow.addView(editStartY, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(xyRow)

            if (step.kind == StepKind.SWIPE) {
                val endPx = step.end?.let { CoordinateTransform.toPixel(it, bounds) }
                card.addView(TextView(this).apply {
                    text = "도착 좌표 X / Y (px)"
                    setTextColor(Color.rgb(203, 213, 225))
                    textSize = 12f
                    setPadding(0, dp(8), 0, dp(4))
                })
                val endRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                editEndX = EditText(this).apply {
                    setText((endPx?.xPx?.toInt() ?: (bounds.widthPx / 2)).toString())
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.rgb(38, 46, 66))
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                }
                editEndY = EditText(this).apply {
                    setText((endPx?.yPx?.toInt() ?: (bounds.heightPx / 3)).toString())
                    inputType = android.text.InputType.TYPE_CLASS_NUMBER
                    setTextColor(Color.WHITE)
                    setBackgroundColor(Color.rgb(38, 46, 66))
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                }
                endRow.addView(editEndX, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
                endRow.addView(editEndY, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                card.addView(endRow)
            }
        }

        val labelDuration = TextView(this).apply {
            text = "유지/터치 시간 (ms)"
            setTextColor(Color.rgb(203, 213, 225))
            textSize = 12f
            setPadding(0, dp(12), 0, dp(4))
        }
        val editDuration = EditText(this).apply {
            setText(step.durationMs.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setBackgroundColor(Color.rgb(38, 46, 66))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        card.addView(labelDuration)
        card.addView(editDuration)

        val labelDelay = TextView(this).apply {
            text = "실행 후 대기 시간 (ms)"
            setTextColor(Color.rgb(203, 213, 225))
            textSize = 12f
            setPadding(0, dp(10), 0, dp(4))
        }
        val editDelay = EditText(this).apply {
            setText(step.delayAfterMs.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setBackgroundColor(Color.rgb(38, 46, 66))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        card.addView(labelDelay)
        card.addView(editDelay)

        val orderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, dp(4))
        }
        orderRow.addView(makeChip("▲ 앞으로", Color.rgb(51, 65, 85)) {
            if (stepIndex > 0) {
                val movedStep = steps.removeAt(stepIndex)
                steps.add(stepIndex - 1, movedStep)
                persistScript()
                rebuildStepMarkers()
                updateStatus("스텝 순서 앞으로 이동")
                showStepListPopup()
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })

        orderRow.addView(makeChip("▼ 뒤로", Color.rgb(51, 65, 85)) {
            if (stepIndex < steps.lastIndex) {
                val movedStep = steps.removeAt(stepIndex)
                steps.add(stepIndex + 1, movedStep)
                persistScript()
                rebuildStepMarkers()
                updateStatus("스텝 순서 뒤로 이동")
                showStepListPopup()
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })

        orderRow.addView(makeChip("복제", Color.rgb(14, 116, 144)) {
            val copy = step.copy(id = nextStepId++)
            steps.add(stepIndex + 1, copy)
            persistScript()
            rebuildStepMarkers()
            updateStatus("스텝 #${stepIndex + 1} 복제됨")
            showStepListPopup()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })

        orderRow.addView(makeChip("삭제", Color.rgb(185, 28, 28)) {
            steps.removeAt(stepIndex)
            persistScript()
            rebuildStepMarkers()
            updateStatus("스텝 #${stepIndex + 1} 삭제 (남은 ${steps.size}개)")
            showStepListPopup()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(orderRow)

        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        actionRow.addView(makeChip("취소", Color.rgb(71, 85, 105)) {
            showStepListPopup()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })

        actionRow.addView(makeChip("저장", Color.rgb(14, 165, 233)) {
            val maxDur = if (step.kind == StepKind.WAIT || step.kind == StepKind.WAIT_FOR_TEXT) 60000L else 10000L
            val newDur = editDuration.text.toString().toLongOrNull()?.coerceIn(20L, maxDur) ?: step.durationMs
            val newDelay = editDelay.text.toString().toLongOrNull()?.coerceIn(0L, 60000L) ?: step.delayAfterMs
            val newTarget = when (step.kind) {
                StepKind.GLOBAL_ACTION -> selectedGlobalAction
                else -> editTargetText?.text?.toString()?.trim() ?: step.targetText
            }
            val newStart = if (editStartX != null && editStartY != null) {
                val px = editStartX.text.toString().toFloatOrNull()?.coerceIn(0f, bounds.widthPx.toFloat())
                val py = editStartY.text.toString().toFloatOrNull()?.coerceIn(0f, bounds.heightPx.toFloat())
                if (px != null && py != null) CoordinateTransform.fromPixel(step.id, step.order, px, py, bounds) else step.start
            } else {
                step.start
            }
            val newEnd = if (editEndX != null && editEndY != null) {
                val ex = editEndX.text.toString().toFloatOrNull()?.coerceIn(0f, bounds.widthPx.toFloat())
                val ey = editEndY.text.toString().toFloatOrNull()?.coerceIn(0f, bounds.heightPx.toFloat())
                if (ex != null && ey != null) CoordinateTransform.fromPixel(step.id, step.order, ex, ey, bounds) else step.end
            } else {
                step.end
            }
            steps[stepIndex] = step.copy(
                start = newStart,
                end = newEnd,
                durationMs = newDur,
                delayAfterMs = newDelay,
                targetText = if ((step.kind == StepKind.FIND_TAP || step.kind == StepKind.WAIT_FOR_TEXT) && newTarget.isEmpty()) step.targetText else newTarget,
            )
            persistScript()
            rebuildStepMarkers()
            updateStatus("스텝 #${stepIndex + 1} 저장 (${newDur}ms / 대기 ${newDelay}ms)")
            showStepListPopup()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(actionRow)

        val cardLp = FrameLayout.LayoutParams(dp(290), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        scrim.addView(card, cardLp)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        try {
            windowManager.addView(scrim, params)
            editPopupView = scrim
        } catch (e: Exception) {
            Toast.makeText(this, "수정 팝업 표시 실패: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAddFindTapPopup(returnToList: Boolean = false) {
        if (stateMachine.state == SessionState.RUNNING) return
        dismissStepEditPopup()
        val defaultQuery = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(KEY_TARGET_TEXT, "확인") ?: "확인"

        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            setOnClickListener { dismissStepEditPopup() }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 30, 46))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.argb(180, 168, 85, 247))
            }
            setOnClickListener { }
        }
        card.addView(TextView(this).apply {
            text = "+글자 조건 추가 (여러 개 가능)"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        card.addView(TextView(this).apply {
            text = "쉼표(,) 또는 | 로 여러 글자를 적으면 먼저 보이는 글자를 터치합니다."
            setTextColor(Color.rgb(203, 213, 225))
            textSize = 11.5f
            setPadding(0, dp(6), 0, dp(8))
        })
        val edit = EditText(this).apply {
            setText(defaultQuery)
            hint = "예: 확인, 다음, 동의"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setBackgroundColor(Color.rgb(38, 46, 66))
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        card.addView(edit)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        row.addView(makeChip("취소", Color.rgb(71, 85, 105)) {
            if (returnToList) showStepListPopup() else dismissStepEditPopup()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row.addView(makeChip("스텝 추가", Color.rgb(126, 34, 206)) {
            val q = edit.text.toString().trim().ifEmpty { "확인" }
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_TARGET_TEXT, q).apply()
            addFindTapStep(q)
            if (returnToList) showStepListPopup() else dismissStepEditPopup()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f))
        card.addView(row)

        scrim.addView(card, FrameLayout.LayoutParams(dp(300), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        try {
            windowManager.addView(scrim, params)
            editPopupView = scrim
        } catch (_: Exception) {
        }
    }

    private fun showAddSetTextPopup(returnToList: Boolean = false) {
        if (stateMachine.state == SessionState.RUNNING) return
        dismissStepEditPopup()
        var selectedMode = TextEditMode.REPLACE_ALL

        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            setOnClickListener { dismissStepEditPopup() }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 30, 46))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.argb(180, 14, 165, 233))
            }
            setOnClickListener { }
        }
        card.addView(TextView(this).apply {
            text = "+텍스트 자동 작성·수정"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, android.graphics.Typeface.BOLD)
        })

        val modeLabels = listOf(
            TextEditMode.REPLACE_ALL to "전체작성",
            TextEditMode.APPEND to "뒤에추가",
            TextEditMode.PREPEND to "앞에추가",
            TextEditMode.FIND_REPLACE to "찾아바꾸기",
            TextEditMode.DELETE_SUBSTRING to "문자삭제",
        )
        val modeStatus = TextView(this).apply {
            text = "모드: 전체작성 ({count}, {date}, {time} 변수 지원)"
            setTextColor(Color.rgb(125, 211, 252))
            textSize = 11.5f
            setPadding(0, dp(6), 0, dp(6))
        }
        card.addView(modeStatus)

        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        modeLabels.forEachIndexed { idx, (mode, label) ->
            val chip = makeChip(label, Color.rgb(51, 65, 85)) {
                selectedMode = mode
                modeStatus.text = "모드: $label ({count}, {date}, {time} 변수 지원)"
            }
            chip.textSize = 10.5f
            chip.setPadding(dp(4), dp(6), dp(4), dp(6))
            modeRow.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx < modeLabels.lastIndex) marginEnd = dp(3)
            })
        }
        card.addView(modeRow)

        val editFind = EditText(this).apply {
            hint = "찾을 문자열 (찾아바꾸기·삭제 시만 입력)"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setBackgroundColor(Color.rgb(38, 46, 66))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val editPayload = EditText(this).apply {
            hint = "입력·교체할 텍스트 (예: 테스트 {count})"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setBackgroundColor(Color.rgb(38, 46, 66))
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        card.addView(editFind, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        card.addView(editPayload, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        row.addView(makeChip("취소", Color.rgb(71, 85, 105)) {
            if (returnToList) showStepListPopup() else dismissStepEditPopup()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
        row.addView(makeChip("스텝 추가", Color.rgb(14, 165, 233)) {
            addSetTextStep(
                payload = editPayload.text.toString(),
                mode = selectedMode,
                findText = editFind.text.toString(),
            )
            if (returnToList) showStepListPopup() else dismissStepEditPopup()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f))
        card.addView(row)

        scrim.addView(card, FrameLayout.LayoutParams(dp(310), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        try {
            windowManager.addView(scrim, params)
            editPopupView = scrim
        } catch (_: Exception) {
        }
    }

    private fun showStepListPopup() {
        if (stateMachine.state == SessionState.RUNNING) return
        dismissStepEditPopup()

        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(150, 0, 0, 0))
            setOnClickListener { dismissStepEditPopup() }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 30, 46))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.argb(180, 56, 189, 248))
            }
            setOnClickListener { }
        }
        val titleView = TextView(this).apply {
            text = "📋 $activeMacroName · 스텝 목록 (${steps.size}개)"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        card.addView(titleView)

        val scroll = ScrollView(this)
        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        lateinit var refreshListItems: () -> Unit
        refreshListItems = {
            val savedScrollY = scroll.scrollY
            titleView.text = "📋 $activeMacroName · 스텝 목록 (${steps.size}개)"
            listBox.removeAllViews()
            if (steps.isEmpty()) {
                listBox.addView(TextView(this).apply {
                    text = "아직 추가된 스텝이 없습니다."
                    setTextColor(Color.rgb(148, 163, 184))
                    textSize = 12.5f
                    setPadding(0, dp(12), 0, dp(12))
                })
            } else {
                val bounds = currentBounds()
                steps.forEachIndexed { idx, s ->
                    val coordStr = s.start?.let {
                        val px = CoordinateTransform.toPixel(it, bounds)
                        "${px.xPx.toInt()},${px.yPx.toInt()}"
                    } ?: "-"
                    val sysKo = when (s.targetText.uppercase()) {
                        "BACK" -> "뒤로"
                        "HOME" -> "홈"
                        "RECENTS" -> "최근앱"
                        "NOTIFICATIONS" -> "알림바"
                        "QUICK_SETTINGS" -> "빠른설정"
                        else -> s.targetText
                    }
                    val summary = when (s.kind) {
                        StepKind.TAP -> "#${idx + 1} 탭 ($coordStr · 대기 ${s.delayAfterMs}ms)"
                        StepKind.LONG_PRESS -> "#${idx + 1} 롱탭 ($coordStr · ${s.durationMs}ms)"
                        StepKind.SWIPE -> "#${idx + 1} 스와이프 ($coordStr · ${s.durationMs}ms)"
                        StepKind.WAIT -> "#${idx + 1} 대기 (${s.durationMs}ms)"
                        StepKind.FIND_TAP -> "#${idx + 1} 글자OCR [${s.targetText}]"
                        StepKind.SET_TEXT -> "#${idx + 1} 입력 \"${s.targetText}\""
                        StepKind.WAIT_FOR_TEXT -> "#${idx + 1} 조건대기 [${s.targetText}] (${s.durationMs}ms)"
                        StepKind.GLOBAL_ACTION -> "#${idx + 1} 시스템 [$sysKo]"
                        StepKind.LAUNCH_APP -> "#${idx + 1} 앱실행 [${s.findText.ifBlank { s.targetText }}]"
                    }
                    val rowWrap = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val item = makeChip(summary, Color.rgb(38, 46, 66)) {
                        showStepEditPopup(idx)
                    }
                    item.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    rowWrap.addView(item, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(4)
                    })
                    val btnUp = makeChip("▲", if (idx > 0) Color.rgb(51, 65, 85) else Color.rgb(30, 41, 59)) {
                        if (idx > 0) {
                            val moved = steps.removeAt(idx)
                            steps.add(idx - 1, moved)
                            persistScript()
                            rebuildStepMarkers()
                            refreshListItems()
                        }
                    }
                    btnUp.setPadding(dp(8), dp(7), dp(8), dp(7))
                    rowWrap.addView(btnUp, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(3)
                    })
                    val btnDown = makeChip("▼", if (idx < steps.lastIndex) Color.rgb(51, 65, 85) else Color.rgb(30, 41, 59)) {
                        if (idx < steps.lastIndex) {
                            val moved = steps.removeAt(idx)
                            steps.add(idx + 1, moved)
                            persistScript()
                            rebuildStepMarkers()
                            refreshListItems()
                        }
                    }
                    btnDown.setPadding(dp(8), dp(7), dp(8), dp(7))
                    rowWrap.addView(btnDown, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = dp(3)
                    })
                    val btnDel = makeChip("✕", Color.rgb(153, 27, 27)) {
                        steps.removeAt(idx)
                        persistScript()
                        rebuildStepMarkers()
                        updateStatus("스텝 #${idx + 1} 삭제 (남은 ${steps.size}개)")
                        refreshListItems()
                    }
                    btnDel.setPadding(dp(8), dp(7), dp(8), dp(7))
                    rowWrap.addView(btnDel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                    listBox.addView(rowWrap, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(5)
                    })
                }
            }
            scroll.post { scroll.scrollTo(0, savedScrollY) }
        }

        val quickRow1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, dp(4))
        }
        quickRow1.addView(makeChip("+탭", Color.rgb(14, 116, 144)) {
            addTapStep()
            refreshListItems()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3) })
        quickRow1.addView(makeChip("+롱탭", Color.rgb(109, 40, 217)) {
            addLongPressStep()
            refreshListItems()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3) })
        quickRow1.addView(makeChip("+스와", Color.rgb(180, 83, 9)) {
            addSwipeStep()
            refreshListItems()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3) })
        quickRow1.addView(makeChip("+대기", Color.rgb(79, 70, 229)) {
            addWaitStep()
            refreshListItems()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3) })
        quickRow1.addView(makeChip("+글자OCR", Color.rgb(126, 34, 206)) {
            showAddFindTapPopup(returnToList = true)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f))
        card.addView(quickRow1)

        val quickRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        quickRow2.addView(makeChip("+조건대기", Color.rgb(14, 116, 144)) {
            val q = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_TARGET_TEXT, "확인") ?: "확인"
            val idx = steps.size
            val id = nextStepId++
            steps.add(MacroStep(id = id, order = idx, kind = StepKind.WAIT_FOR_TEXT, durationMs = 10000L, delayAfterMs = 300L, targetText = q))
            persistScript()
            refreshListItems()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f).apply { marginEnd = dp(3) })
        quickRow2.addView(makeChip("+입력", Color.rgb(2, 132, 199)) {
            showAddSetTextPopup(returnToList = true)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3) })
        quickRow2.addView(makeChip("+뒤로", Color.rgb(51, 65, 85)) {
            val idx = steps.size
            val id = nextStepId++
            steps.add(MacroStep(id = id, order = idx, kind = StepKind.GLOBAL_ACTION, durationMs = 60L, delayAfterMs = 350L, targetText = "BACK"))
            persistScript()
            refreshListItems()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3) })
        quickRow2.addView(makeChip("+알림", Color.rgb(30, 64, 175)) {
            val idx = steps.size
            val id = nextStepId++
            steps.add(MacroStep(id = id, order = idx, kind = StepKind.GLOBAL_ACTION, durationMs = 60L, delayAfterMs = 450L, targetText = "NOTIFICATIONS"))
            persistScript()
            refreshListItems()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3) })
        quickRow2.addView(makeChip("+앱", Color.rgb(2, 132, 199)) {
            showAppPickerPopup()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.9f).apply { marginEnd = dp(3) })
        quickRow2.addView(makeChip("🗑비움", Color.rgb(127, 29, 29)) {
            steps.clear()
            persistScript()
            rebuildStepMarkers()
            updateStatus("모든 스텝 비움 (0개)")
            refreshListItems()
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f))
        card.addView(quickRow2)

        refreshListItems()
        scroll.addView(listBox)
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(240)))

        val closeBtn = makeChip("닫기", Color.rgb(71, 85, 105)) { dismissStepEditPopup() }
        card.addView(closeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        scrim.addView(card, FrameLayout.LayoutParams(dp(310), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        try {
            windowManager.addView(scrim, params)
            editPopupView = scrim
        } catch (_: Exception) {
        }
    }

    private fun dismissStepEditPopup() {
        editPopupView?.let { v ->
            try {
                windowManager.removeView(v)
            } catch (_: Exception) {
            }
        }
        editPopupView = null
    }

    private fun showAppPickerPopup() {
        dismissStepEditPopup()
        val pm = packageManager
        val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launchIntent, 0)
            .filter { it.activityInfo?.packageName != packageName }
            .distinctBy { it.activityInfo.packageName }
            .sortedBy { it.loadLabel(pm).toString() }

        val scrim = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(145, 0, 0, 0))
            setOnClickListener { showStepListPopup() }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 30, 44))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.rgb(71, 85, 105))
            }
            setOnClickListener { /* consume */ }
        }
        card.addView(TextView(this).apply {
            text = "🚀 실행할 앱 선택 (${apps.size}개)"
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        })
        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        apps.forEach { info ->
            val pkg = info.activityInfo.packageName
            val label = info.loadLabel(pm).toString()
            val row = makeChip("$label ($pkg)", Color.rgb(38, 46, 66)) {
                val idx = steps.size
                val id = nextStepId++
                steps.add(
                    MacroStep(
                        id = id,
                        order = idx,
                        kind = StepKind.LAUNCH_APP,
                        durationMs = 60L,
                        delayAfterMs = 1500L,
                        targetText = pkg,
                        findText = label,
                    ),
                )
                persistScript()
                showStepListPopup()
                updateStatus("+앱실행 [$label] 추가")
            }
            row.gravity = Gravity.START or Gravity.CENTER_VERTICAL
            box.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            })
        }
        scroll.addView(box)
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(260)))
        val backBtn = makeChip("뒤로", Color.rgb(71, 85, 105)) { showStepListPopup() }
        card.addView(backBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        scrim.addView(card, FrameLayout.LayoutParams(dp(310), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        )
        try {
            windowManager.addView(scrim, params)
            editPopupView = scrim
        } catch (e: Exception) {
            Toast.makeText(this, "앱 선택창 표시 실패: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setMarkersTouchable(touchable: Boolean) {
        markerViews.forEach { view ->
            view.alpha = if (touchable) 1.0f else 0.2f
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

    private fun makeChip(
        label: String,
        bgColor: Int,
        textColor: Int = Color.WHITE,
        onClick: () -> Unit,
    ): TextView = TextView(this).apply {
        text = label
        setTextColor(textColor)
        textSize = 12f
        setTypeface(null, android.graphics.Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(dp(10), dp(7), dp(10), dp(7))
        background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dp(10).toFloat()
        }
        setOnClickListener { onClick() }
    }

    private fun buildControlBar(): View {
        val barWidth = (resources.displayMetrics.widthPixels - dp(16)).coerceAtMost(dp(380))
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            minimumWidth = barWidth
            background = GradientDrawable().apply {
                setColor(Color.argb(236, 18, 24, 38))
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), Color.argb(150, 56, 189, 248))
            }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val status = TextView(this).apply {
            text = "⋮⋮ 대기 중 (스텝 ${steps.size}개 · ${repeatLabel()})"
            setTextColor(Color.rgb(226, 232, 240))
            textSize = 11.5f
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        statusTextView = status

        val btnOcrToggle = makeChip(
            if (recordOcrEnabled) "🔤OCR" else "좌표",
            if (recordOcrEnabled) Color.rgb(126, 34, 206) else Color.rgb(51, 65, 85),
        ) {
            recordOcrEnabled = !recordOcrEnabled
            recordOcrBtn?.text = if (recordOcrEnabled) "🔤OCR" else "좌표"
            (recordOcrBtn?.background as? GradientDrawable)?.setColor(
                if (recordOcrEnabled) Color.rgb(126, 34, 206) else Color.rgb(51, 65, 85),
            )
            updateStatus(if (recordOcrEnabled) "녹화 모드: 화면 글자 우선 인식" else "녹화 모드: 좌표만 기록")
        }
        recordOcrBtn = btnOcrToggle

        val btnMarkers = makeChip(
            if (markersVisible) "👁" else "🚫",
            if (markersVisible) Color.rgb(51, 65, 85) else Color.rgb(30, 41, 59),
        ) {
            markersVisible = !markersVisible
            markersToggleBtn?.text = if (markersVisible) "👁" else "🚫"
            if (markersVisible) rebuildStepMarkers() else clearStepMarkers()
            updateStatus(if (markersVisible) "번호 마커 표시됨" else "번호 마커 숨김")
        }
        markersToggleBtn = btnMarkers

        val btnCollapse = makeChip(if (barCollapsed) "▸" else "▾", Color.rgb(51, 65, 85)) {
            barCollapsed = !barCollapsed
            editRowView?.visibility = if (barCollapsed) View.GONE else View.VISIBLE
            collapseBtn?.text = if (barCollapsed) "▸" else "▾"
        }
        collapseBtn = btnCollapse

        val btnClose = makeChip("✕", Color.rgb(71, 85, 105)) {
            hideControlBar()
        }

        headerRow.addView(status, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(4) })
        headerRow.addView(btnOcrToggle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(3) })
        headerRow.addView(btnMarkers, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(3) })
        headerRow.addView(btnCollapse, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(3) })
        headerRow.addView(btnClose, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        root.addView(headerRow)

        val runRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        val btnStartStop = makeChip("▶ 시작", Color.rgb(22, 163, 74)) {
            if (stateMachine.state == SessionState.RUNNING || stateMachine.state == SessionState.PAUSED) {
                emergencyStop("사용자 중지")
            } else {
                startExecution()
            }
        }
        val btnPause = makeChip("⏸ 정지", Color.rgb(71, 85, 105)) {
            togglePauseResume()
        }
        val btnRecord = makeChip(if (isRecording) "■ 녹화중" else "● 녹화", if (isRecording) Color.rgb(220, 38, 38) else Color.rgb(88, 28, 135)) {
            toggleRecording()
        }
        val btnRepeat = makeChip(repeatLabel(), Color.rgb(51, 65, 85)) {
            cycleRepeatCount()
        }
        val btnEmergency = makeChip("🛑 긴급", Color.rgb(185, 28, 28)) {
            emergencyStop("긴급 중지 실행됨")
        }

        startStopBtn = btnStartStop
        pauseResumeBtn = btnPause
        recordBtn = btnRecord
        repeatCycleBtn = btnRepeat

        listOf(btnStartStop, btnPause, btnRecord, btnRepeat, btnEmergency).forEachIndexed { idx, v ->
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (idx < 4) lp.marginEnd = dp(3)
            runRow.addView(v, lp)
        }
        root.addView(runRow)

        val editRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(5), 0, 0)
            visibility = if (barCollapsed) View.GONE else View.VISIBLE
        }
        editRowView = editRow

        val btnAddTap = makeChip("+탭", Color.rgb(14, 116, 144)) { addTapStep() }
        val btnAddLong = makeChip("+롱탭", Color.rgb(109, 40, 217)) { addLongPressStep() }
        val btnAddSwipe = makeChip("+스와", Color.rgb(180, 83, 9)) { addSwipeStep() }
        val btnAddFindTap = makeChip("+글자", Color.rgb(126, 34, 206)) { showAddFindTapPopup() }
        val btnAddText = makeChip("+입력", Color.rgb(2, 132, 199)) { showAddSetTextPopup() }
        val btnQuickBack = makeChip("◀뒤로", Color.rgb(15, 118, 110)) {
            if (isRecording) {
                val now = SystemClock.elapsedRealtime()
                val gap = if (lastRecordAtMs > 0L) (now - lastRecordAtMs).coerceIn(100L, 60_000L) else 450L
                lastRecordAtMs = now
                if (steps.isNotEmpty()) {
                    steps[steps.lastIndex] = steps.last().copy(delayAfterMs = gap)
                }
                val id = nextStepId++
                steps.add(
                    MacroStep(
                        id = id,
                        order = steps.size,
                        kind = StepKind.GLOBAL_ACTION,
                        durationMs = 60L,
                        delayAfterMs = 450L,
                        targetText = "BACK",
                    ),
                )
                persistScript()
                updateStatus("녹화 중 (${steps.size}스텝 · 시스템[BACK])")
            }
            performGlobalActionStep("BACK")
        }
        val btnList = makeChip("📋목록", Color.rgb(71, 85, 105)) { showStepListPopup() }

        listOf(btnAddTap, btnAddLong, btnAddSwipe, btnAddFindTap, btnAddText, btnQuickBack, btnList).forEachIndexed { idx, v ->
            v.textSize = 11f
            v.setPadding(dp(4), dp(7), dp(4), dp(7))
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            if (idx < 6) lp.marginEnd = dp(2)
            editRow.addView(v, lp)
        }
        root.addView(editRow)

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
                    lp.x = (startX + (ev.rawX - touchX).toInt()).coerceAtLeast(0)
                    lp.y = (startY + (ev.rawY - touchY).toInt()).coerceAtLeast(0)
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
        startStopBtn?.text = if (running || paused) "■ 중지" else "▶ 시작"
        (startStopBtn?.background as? GradientDrawable)?.setColor(
            if (running || paused) Color.rgb(220, 38, 38) else Color.rgb(22, 163, 74),
        )
        pauseResumeBtn?.text = if (paused) "▶ 재개" else "⏸ 정지"
        pauseResumeBtn?.isEnabled = running || paused
        pauseResumeBtn?.alpha = if (running || paused) 1.0f else 0.5f
        editRowView?.visibility = if (running || barCollapsed) View.GONE else View.VISIBLE
    }

    private fun updateStatus(msg: String) {
        statusTextView?.text = "⋮⋮ $msg"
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
