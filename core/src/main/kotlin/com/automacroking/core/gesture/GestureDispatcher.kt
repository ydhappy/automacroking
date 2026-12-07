package com.automacroking.core.gesture

import com.automacroking.core.coordinate.CoordinateTransform
import com.automacroking.core.coordinate.PixelPoint
import com.automacroking.core.coordinate.ScreenBounds
import com.automacroking.core.engine.ResultStatus
import com.automacroking.core.macro.MacroStep
import com.automacroking.core.macro.StepKind
import java.util.concurrent.atomic.AtomicBoolean

class CancellationToken(val sessionId: Long) {
    private val cancelled = AtomicBoolean(false)

    val isCancelled: Boolean
        get() = cancelled.get()

    fun cancel() {
        cancelled.set(true)
    }
}

data class GestureLogEntry(
    val sessionId: Long,
    val pointId: Int,
    val dispatchAccepted: Boolean,
    val result: ResultStatus,
    val note: String,
)

data class RunProgress(
    val iteration: Int,
    val repeatCount: Int,
    val stepIndex: Int,
    val totalSteps: Int,
)

interface GestureBackend {
    fun dispatchTap(
        point: PixelPoint,
        token: CancellationToken,
        onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
    )

    fun dispatchTap(
        point: PixelPoint,
        durationMs: Long,
        token: CancellationToken,
        onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
    ) {
        dispatchTap(point, token, onFinished)
    }

    fun dispatchSwipe(
        start: PixelPoint,
        end: PixelPoint,
        durationMs: Long,
        token: CancellationToken,
        onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
    ) {
        onFinished(false, false)
    }

    fun scheduleDelay(
        delayMs: Long,
        token: CancellationToken,
        onElapsed: () -> Unit,
    ) {
        onElapsed()
    }

    fun launchApp(packageName: String): Boolean = false

    fun findTextCenter(
        targetText: String,
        stepId: Int,
        bounds: ScreenBounds,
    ): PixelPoint? = null

    fun findTextCenterAsync(
        targetText: String,
        stepId: Int,
        bounds: ScreenBounds,
        onResult: (PixelPoint?) -> Unit,
    ) {
        onResult(findTextCenter(targetText, stepId, bounds))
    }

    fun performSetText(
        step: MacroStep,
        iteration: Int,
    ): ResultStatus = ResultStatus.UNSUPPORTED

    fun performGlobalActionStep(actionName: String): Boolean = false
}

/**
 * 순차 제스처 실행기:
 * - TAP / SWIPE / WAIT 스텝과 스텝별 delayAfterMs, repeatCount(0=무한, N=N회)를 순차 실행한다.
 * - 취소 토큰이 설정되면 새 제스처나 대기를 예약하지 않는다.
 * - 이미 전달된 제스처가 완료/취소 콜백을 늦게 받더라도 "이미 전달됨"으로 기록하고 이전 세션 콜백을 무효화한다.
 */
class SequentialGestureRunner(
    private val backend: GestureBackend,
) {
    private val logs = mutableListOf<GestureLogEntry>()

    fun logsSnapshot(): List<GestureLogEntry> = synchronized(logs) { logs.toList() }

    fun runStep(
        points: List<PixelPoint>,
        index: Int,
        token: CancellationToken,
        onAllDone: () -> Unit,
        onStepLogged: (GestureLogEntry) -> Unit = {},
    ) {
        if (token.isCancelled || index >= points.size) {
            onAllDone()
            return
        }
        val target = points[index]
        backend.dispatchTap(target, token) { accepted, completed ->
            val entry = buildEntry(token, target.id, accepted, completed)
            synchronized(logs) { logs.add(entry) }
            onStepLogged(entry)
            if (!token.isCancelled) {
                runStep(points, index + 1, token, onAllDone, onStepLogged)
            } else {
                onAllDone()
            }
        }
    }

    fun runScript(
        steps: List<MacroStep>,
        bounds: ScreenBounds,
        repeatCount: Int,
        startIteration: Int = 1,
        startIndex: Int = 0,
        token: CancellationToken,
        onProgress: (RunProgress) -> Unit = {},
        onAllDone: () -> Unit,
        onStepLogged: (GestureLogEntry) -> Unit = {},
    ) {
        if (token.isCancelled || steps.isEmpty()) {
            onAllDone()
            return
        }
        if (repeatCount > 0 && startIteration > repeatCount) {
            onAllDone()
            return
        }
        if (startIndex >= steps.size) {
            val nextIter = startIteration + 1
            if (repeatCount > 0 && nextIter > repeatCount) {
                onAllDone()
            } else {
                runScript(steps, bounds, repeatCount, nextIter, 0, token, onProgress, onAllDone, onStepLogged)
            }
            return
        }

        val step = steps[startIndex]
        onProgress(RunProgress(startIteration, repeatCount, startIndex, steps.size))

        val advance = {
            if (token.isCancelled) {
                onAllDone()
            } else if (step.delayAfterMs > 0L) {
                backend.scheduleDelay(step.delayAfterMs, token) {
                    if (token.isCancelled) {
                        onAllDone()
                    } else {
                        runScript(
                            steps,
                            bounds,
                            repeatCount,
                            startIteration,
                            startIndex + 1,
                            token,
                            onProgress,
                            onAllDone,
                            onStepLogged,
                        )
                    }
                }
            } else {
                runScript(
                    steps,
                    bounds,
                    repeatCount,
                    startIteration,
                    startIndex + 1,
                    token,
                    onProgress,
                    onAllDone,
                    onStepLogged,
                )
            }
        }

        when (step.kind) {
            StepKind.WAIT -> {
                val entry = GestureLogEntry(
                    sessionId = token.sessionId,
                    pointId = step.id,
                    dispatchAccepted = true,
                    result = ResultStatus.UNVERIFIED,
                    note = "대기 ${step.durationMs}ms",
                )
                synchronized(logs) { logs.add(entry) }
                onStepLogged(entry)
                backend.scheduleDelay(step.durationMs, token) {
                    advance()
                }
            }

            StepKind.TAP, StepKind.LONG_PRESS -> {
                val norm = step.start
                if (norm == null) {
                    advance()
                    return
                }
                val pixel = CoordinateTransform.toPixel(norm, bounds)
                val dur = if (step.kind == StepKind.LONG_PRESS) step.durationMs.coerceAtLeast(500L) else step.durationMs
                backend.dispatchTap(pixel, dur, token) { accepted, completed ->
                    val entry = buildEntry(token, step.id, accepted, completed)
                    synchronized(logs) { logs.add(entry) }
                    onStepLogged(entry)
                    advance()
                }
            }

            StepKind.SWIPE -> {
                val normStart = step.start
                val normEnd = step.end
                if (normStart == null || normEnd == null) {
                    advance()
                    return
                }
                val pxStart = CoordinateTransform.toPixel(normStart, bounds)
                val pxEnd = CoordinateTransform.toPixel(normEnd, bounds)
                backend.dispatchSwipe(pxStart, pxEnd, step.durationMs, token) { accepted, completed ->
                    val entry = buildEntry(token, step.id, accepted, completed)
                    synchronized(logs) { logs.add(entry) }
                    onStepLogged(entry)
                    advance()
                }
            }

            StepKind.FIND_TAP -> {
                backend.findTextCenterAsync(step.targetText, step.id, bounds) { hit ->
                    if (token.isCancelled) return@findTextCenterAsync
                    if (hit == null) {
                        val entry = GestureLogEntry(
                            sessionId = token.sessionId,
                            pointId = step.id,
                            dispatchAccepted = false,
                            result = ResultStatus.FAILED,
                            note = "화면 글자 '${step.targetText}' 미발견 (건너뜀)",
                        )
                        synchronized(logs) { logs.add(entry) }
                        onStepLogged(entry)
                        advance()
                        return@findTextCenterAsync
                    }
                    backend.dispatchTap(hit, token) { accepted, completed ->
                        val entry = buildEntry(token, step.id, accepted, completed)
                        synchronized(logs) { logs.add(entry) }
                        onStepLogged(entry)
                        advance()
                    }
                }
            }

            StepKind.SET_TEXT -> {
                val status = backend.performSetText(step, startIteration)
                val entry = GestureLogEntry(
                    sessionId = token.sessionId,
                    pointId = step.id,
                    dispatchAccepted = status == ResultStatus.SUCCESS,
                    result = status,
                    note = when (status) {
                        ResultStatus.SUCCESS -> "텍스트 입력/수정 검증 완료"
                        ResultStatus.FAILED -> "편집 가능 입력창 미발견 또는 보안 입력창 차단"
                        else -> "텍스트 입력 결과 미확인($status)"
                    },
                )
                synchronized(logs) { logs.add(entry) }
                onStepLogged(entry)
                advance()
            }

            StepKind.WAIT_FOR_TEXT -> {
                waitForTextLoop(
                    step = step,
                    bounds = bounds,
                    token = token,
                    elapsedMs = 0L,
                    timeoutMs = step.durationMs.coerceIn(500L, 30000L),
                    onDone = { found ->
                        val entry = GestureLogEntry(
                            sessionId = token.sessionId,
                            pointId = step.id,
                            dispatchAccepted = found,
                            result = if (found) ResultStatus.SUCCESS else ResultStatus.TIMEOUT,
                            note = if (found) "조건 글자 '${step.targetText}' 확인됨" else "조건 대기 타임아웃 '${step.targetText}'",
                        )
                        synchronized(logs) { logs.add(entry) }
                        onStepLogged(entry)
                        if (found) {
                            advance()
                        } else {
                            onAllDone()
                        }
                    },
                )
            }

            StepKind.GLOBAL_ACTION -> {
                val ok = backend.performGlobalActionStep(step.targetText)
                val entry = GestureLogEntry(
                    sessionId = token.sessionId,
                    pointId = step.id,
                    dispatchAccepted = ok,
                    result = if (ok) ResultStatus.SUCCESS else ResultStatus.FAILED,
                    note = "시스템 동작 '${step.targetText}' ${if (ok) "실행" else "실패"}",
                )
                synchronized(logs) { logs.add(entry) }
                onStepLogged(entry)
                advance()
            }

            StepKind.LAUNCH_APP -> {
                val ok = backend.launchApp(step.targetText)
                val label = step.findText.ifBlank { step.targetText }
                val entry = GestureLogEntry(
                    sessionId = token.sessionId,
                    pointId = step.id,
                    dispatchAccepted = ok,
                    result = if (ok) ResultStatus.SUCCESS else ResultStatus.FAILED,
                    note = "앱 실행 '$label' ${if (ok) "실행" else "실패"}",
                )
                synchronized(logs) { logs.add(entry) }
                onStepLogged(entry)
                advance()
            }
        }
    }

    private fun waitForTextLoop(
        step: MacroStep,
        bounds: ScreenBounds,
        token: CancellationToken,
        elapsedMs: Long,
        timeoutMs: Long,
        onDone: (Boolean) -> Unit,
    ) {
        if (token.isCancelled) {
            onDone(false)
            return
        }
        backend.findTextCenterAsync(step.targetText, step.id, bounds) { hit ->
            if (token.isCancelled) {
                onDone(false)
                return@findTextCenterAsync
            }
            if (hit != null) {
                onDone(true)
                return@findTextCenterAsync
            }
            if (elapsedMs >= timeoutMs) {
                onDone(false)
                return@findTextCenterAsync
            }
            val interval = 500L
            backend.scheduleDelay(interval, token) {
                waitForTextLoop(step, bounds, token, elapsedMs + interval, timeoutMs, onDone)
            }
        }
    }

    private fun buildEntry(
        token: CancellationToken,
        stepId: Int,
        accepted: Boolean,
        completed: Boolean,
    ): GestureLogEntry = when {
        !accepted -> GestureLogEntry(
            sessionId = token.sessionId,
            pointId = stepId,
            dispatchAccepted = false,
            result = ResultStatus.FAILED,
            note = "dispatchGesture 거부됨",
        )
        token.isCancelled -> GestureLogEntry(
            sessionId = token.sessionId,
            pointId = stepId,
            dispatchAccepted = true,
            result = ResultStatus.CANCELLED,
            note = "이미 전달됨 (세션 중지 후 콜백 수신)",
        )
        !completed -> GestureLogEntry(
            sessionId = token.sessionId,
            pointId = stepId,
            dispatchAccepted = true,
            result = ResultStatus.CANCELLED,
            note = "제스처 전달 후 시스템에 의해 취소됨",
        )
        else -> GestureLogEntry(
            sessionId = token.sessionId,
            pointId = stepId,
            dispatchAccepted = true,
            result = ResultStatus.UNVERIFIED,
            note = "제스처 전달 완료 (화면 변화 미검증 = UNVERIFIED)",
        )
    }
}
