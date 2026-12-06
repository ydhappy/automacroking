package com.automacroking.core.gesture

import com.automacroking.core.coordinate.PixelPoint
import com.automacroking.core.engine.ActionResult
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
    val result: ActionResult,
    val note: String,
)

interface GestureBackend {
    fun dispatchTap(
        point: PixelPoint,
        token: CancellationToken,
        onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
    )
}

/**
 * 순차 제스처 실행기:
 * - 취소 토큰이 설정되면 새 제스처를 예약하지 않는다.
 * - 이미 전달된 제스처가 완료/취소 콜백을 늦게 받더라도 "이미 전달됨"으로 기록하고 이전 세션 콜백을 무효화한다.
 * - dispatchGesture(true) 성공과 업무 결과 성공을 구분하며, 검증할 수 없는 결과는 UNVERIFIED로 남긴다.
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
            val entry = when {
                !accepted -> GestureLogEntry(
                    sessionId = token.sessionId,
                    pointId = target.id,
                    dispatchAccepted = false,
                    result = ActionResult.FAILED_DISPATCH,
                    note = "dispatchGesture 거부됨",
                )
                token.isCancelled -> GestureLogEntry(
                    sessionId = token.sessionId,
                    pointId = target.id,
                    dispatchAccepted = true,
                    result = ActionResult.CANCELLED,
                    note = "이미 전달됨 (세션 중지 후 콜백 수신)",
                )
                !completed -> GestureLogEntry(
                    sessionId = token.sessionId,
                    pointId = target.id,
                    dispatchAccepted = true,
                    result = ActionResult.CANCELLED,
                    note = "제스처 전달 후 시스템에 의해 취소됨",
                )
                else -> GestureLogEntry(
                    sessionId = token.sessionId,
                    pointId = target.id,
                    dispatchAccepted = true,
                    result = ActionResult.UNVERIFIED,
                    note = "제스처 전달 완료 (화면 변화 미검증 = UNVERIFIED)",
                )
            }
            synchronized(logs) { logs.add(entry) }
            onStepLogged(entry)
            if (!token.isCancelled) {
                runStep(points, index + 1, token, onAllDone, onStepLogged)
            } else {
                onAllDone()
            }
        }
    }
}
