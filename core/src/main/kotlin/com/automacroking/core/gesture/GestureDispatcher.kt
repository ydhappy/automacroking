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
 * - 무한 반복에서도 메모리가 무한히 늘지 않도록 최근 로그 [MAX_LOG_ENTRIES]건만 보관한다.
 */
class SequentialGestureRunner(
    private val backend: GestureBackend,
) {
    companion object {
        const val MAX_LOG_ENTRIES = 500
    }

    private val logs = ArrayDeque<GestureLogEntry>()

    private fun addLog(entry: GestureLogEntry) {
        synchronized(logs) {
            logs.addLast(entry)
            while (logs.size > MAX_LOG_ENTRIES) {
                logs.removeFirst()
            }
        }
    }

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
            addLog(entry)
            onStepLogged(entry)
            if (!token.isCancelled) {
                runStep(points, index + 1, token, onAllDone, onStepLogged)
            } else {
                onAllDone()
            }
        }
    }

    /**
     * @param onAdvance 스텝 하나가 끝난 뒤(대기 시작 전) 다음 재개 지점(회차, 스텝 인덱스)을 알린다.
     *   일시정지가 스텝 사이 대기 중에 발생해도 완료한 스텝을 다시 실행하지 않게 하는 데 쓴다.
     * @param boundsProvider null이 아니면 스텝마다 최신 화면 경계를 다시 읽는다(회전 대응).
     */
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
        onAdvance: (iteration: Int, nextIndex: Int) -> Unit = { _, _ -> },
        boundsProvider: (() -> ScreenBounds)? = null,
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
                runScript(
                    steps, bounds, repeatCount, nextIter, 0, token,
                    onProgress, onAllDone, onStepLogged, onAdvance, boundsProvider,
                )
            }
            return
        }
        // 회전 등으로 실행 중 화면 크기가 바뀌면 스텝마다 최신 경계로 좌표를 환산한다.
        val activeBounds = boundsProvider?.invoke() ?: bounds
        if (!activeBounds.isValid()) {
            onAllDone()
            return
        }

        val step = steps[startIndex]
        onProgress(RunProgress(startIteration, repeatCount, startIndex, steps.size))

        val nextIteration = if (startIndex + 1 >= steps.size) startIteration + 1 else startIteration
        val nextIndex = if (startIndex + 1 >= steps.size) 0 else startIndex + 1

        val advance = {
            if (token.isCancelled) {
                onAllDone()
            } else {
                onAdvance(nextIteration, nextIndex)
                val continueRun = {
                    runScript(
                        steps, bounds, repeatCount, startIteration, startIndex + 1, token,
                        onProgress, onAllDone, onStepLogged, onAdvance, boundsProvider,
                    )
                }
                if (step.delayAfterMs > 0L) {
                    backend.scheduleDelay(step.delayAfterMs, token) {
                        if (token.isCancelled) {
                            onAllDone()
                        } else {
                            continueRun()
                        }
                    }
                } else {
                    continueRun()
                }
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
                addLog(entry)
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
                val pixel = CoordinateTransform.toPixel(norm, activeBounds)
                val dur = if (step.kind == StepKind.LONG_PRESS) step.durationMs.coerceAtLeast(500L) else step.durationMs
                backend.dispatchTap(pixel, dur, token) { accepted, completed ->
                    val entry = buildEntry(token, step.id, accepted, completed)
                    addLog(entry)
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
                val pxStart = CoordinateTransform.toPixel(normStart, activeBounds)
                val pxEnd = CoordinateTransform.toPixel(normEnd, activeBounds)
                backend.dispatchSwipe(pxStart, pxEnd, step.durationMs, token) { accepted, completed ->
                    val entry = buildEntry(token, step.id, accepted, completed)
                    addLog(entry)
                    onStepLogged(entry)
                    advance()
                }
            }

            StepKind.FIND_TAP -> {
                backend.findTextCenterAsync(step.targetText, step.id, activeBounds) { hit ->
                    if (token.isCancelled) return@findTextCenterAsync
                    if (hit == null) {
                        val entry = GestureLogEntry(
                            sessionId = token.sessionId,
                            pointId = step.id,
                            dispatchAccepted = false,
                            result = ResultStatus.FAILED,
                            note = "화면 글자 '${step.targetText}' 미발견 (건너뜀)",
                        )
                        addLog(entry)
                        onStepLogged(entry)
                        advance()
                        return@findTextCenterAsync
                    }
                    backend.dispatchTap(hit, token) { accepted, completed ->
                        val entry = buildEntry(token, step.id, accepted, completed)
                        addLog(entry)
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
                addLog(entry)
                onStepLogged(entry)
                advance()
            }

            StepKind.WAIT_FOR_TEXT -> {
                waitForTextLoop(
                    step = step,
                    bounds = activeBounds,
                    token = token,
                    elapsedMs = 0L,
                    // 편집 UI가 허용하는 최대 60초까지 기다린다(이전에는 30초에서 잘렸다).
                    timeoutMs = step.durationMs.coerceIn(500L, 60000L),
                    boundsProvider = boundsProvider,
                    onDone = { found, cancelled ->
                        if (cancelled) {
                            val entry = GestureLogEntry(
                                sessionId = token.sessionId,
                                pointId = step.id,
                                dispatchAccepted = false,
                                result = ResultStatus.CANCELLED,
                                note = "조건 대기 '${step.targetText}' 취소됨",
                            )
                            addLog(entry)
                            onStepLogged(entry)
                            onAllDone()
                        } else {
                            val entry = GestureLogEntry(
                                sessionId = token.sessionId,
                                pointId = step.id,
                                dispatchAccepted = found,
                                result = if (found) ResultStatus.SUCCESS else ResultStatus.TIMEOUT,
                                note = if (found) "조건 글자 '${step.targetText}' 확인됨" else "조건 대기 타임아웃 '${step.targetText}'",
                            )
                            addLog(entry)
                            onStepLogged(entry)
                            if (found) {
                                advance()
                            } else {
                                onAllDone()
                            }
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
                addLog(entry)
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
                addLog(entry)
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
        onDone: (found: Boolean, cancelled: Boolean) -> Unit,
        boundsProvider: (() -> ScreenBounds)? = null,
    ) {
        if (token.isCancelled) {
            onDone(false, true)
            return
        }
        val activeBounds = boundsProvider?.invoke()?.takeIf { it.isValid() } ?: bounds
        backend.findTextCenterAsync(step.targetText, step.id, activeBounds) { hit ->
            if (token.isCancelled) {
                onDone(false, true)
                return@findTextCenterAsync
            }
            if (hit != null) {
                onDone(true, false)
                return@findTextCenterAsync
            }
            if (elapsedMs >= timeoutMs) {
                onDone(false, false)
                return@findTextCenterAsync
            }
            val interval = 500L
            backend.scheduleDelay(interval, token) {
                if (token.isCancelled) {
                    onDone(false, true)
                } else {
                    waitForTextLoop(step, bounds, token, elapsedMs + interval, timeoutMs, onDone, boundsProvider)
                }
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
