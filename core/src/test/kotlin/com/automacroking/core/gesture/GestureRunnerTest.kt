package com.automacroking.core.gesture

import com.automacroking.core.accessibility.AccessibilityConnectionState
import com.automacroking.core.accessibility.OverlayStartGuard
import com.automacroking.core.coordinate.PixelPoint
import com.automacroking.core.engine.ResultStatus
import com.automacroking.core.engine.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureRunnerTest {

    @Test
    fun t01_startBlockedWhenAccessibilityDisconnected() {
        val (allowed, reason) = OverlayStartGuard.canStart(
            AccessibilityConnectionState(connected = false, serviceId = "svc"),
            SessionState.READY,
        )
        assertFalse(allowed)
        assertTrue(!reason.isNullOrBlank())
    }

    @Test
    fun t12_cancelPreventsNewGesturesAndMarksDispatchedAsAlreadySent() {
        val backend = object : GestureBackend {
            override fun dispatchTap(
                point: PixelPoint,
                token: CancellationToken,
                onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
            ) {
                // 첫 번째 제스처가 전달된 직후 사용자가 중지 버튼을 눌렀다고 가정
                if (point.id == 1) {
                    token.cancel()
                }
                onFinished(true, true)
            }
        }
        val runner = SequentialGestureRunner(backend)
        val token = CancellationToken(sessionId = 7L)
        val points = listOf(
            PixelPoint(1, 100f, 200f),
            PixelPoint(2, 300f, 400f),
        )
        var finished = false
        runner.runStep(points, 0, token, onAllDone = { finished = true })

        assertTrue(finished)
        val logs = runner.logsSnapshot()
        assertEquals(1, logs.size)
        assertEquals(ResultStatus.CANCELLED, logs[0].result)
        assertTrue(logs[0].note.contains("이미 전달됨"))
    }

    @Test
    fun dispatchSuccessWithoutVerificationIsMarkedUnverified() {
        val backend = object : GestureBackend {
            override fun dispatchTap(
                point: PixelPoint,
                token: CancellationToken,
                onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
            ) {
                onFinished(true, true)
            }
        }
        val runner = SequentialGestureRunner(backend)
        val token = CancellationToken(sessionId = 1L)
        runner.runStep(listOf(PixelPoint(1, 10f, 20f)), 0, token, onAllDone = {})
        val logs = runner.logsSnapshot()
        assertEquals(1, logs.size)
        assertEquals(ResultStatus.UNVERIFIED, logs[0].result)
    }
}
