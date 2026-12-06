package com.automacroking.core.gesture

import com.automacroking.core.accessibility.AccessibilityConnectionState
import com.automacroking.core.accessibility.OverlayStartGuard
import com.automacroking.core.coordinate.NormalizedPoint
import com.automacroking.core.coordinate.PixelPoint
import com.automacroking.core.coordinate.ScreenBounds
import com.automacroking.core.engine.ResultStatus
import com.automacroking.core.engine.SessionState
import com.automacroking.core.macro.MacroStep
import com.automacroking.core.macro.StepKind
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

    @Test
    fun s3_runScriptExecutesTapSwipeWaitAndRepeatsExactCount() {
        val events = mutableListOf<String>()
        val backend = object : GestureBackend {
            override fun dispatchTap(
                point: PixelPoint,
                token: CancellationToken,
                onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
            ) {
                events.add("tap(${point.id})")
                onFinished(true, true)
            }

            override fun dispatchSwipe(
                start: PixelPoint,
                end: PixelPoint,
                durationMs: Long,
                token: CancellationToken,
                onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
            ) {
                events.add("swipe(${start.id},$durationMs)")
                onFinished(true, true)
            }

            override fun scheduleDelay(
                delayMs: Long,
                token: CancellationToken,
                onElapsed: () -> Unit,
            ) {
                events.add("delay($delayMs)")
                onElapsed()
            }
        }

        val runner = SequentialGestureRunner(backend)
        val token = CancellationToken(sessionId = 99L)
        val bounds = ScreenBounds(1080, 2400, 1)
        val steps = listOf(
            MacroStep(1, 0, StepKind.TAP, start = NormalizedPoint(1, 0, 0.5f, 0.5f), delayAfterMs = 100L),
            MacroStep(2, 1, StepKind.SWIPE, start = NormalizedPoint(2, 1, 0.5f, 0.7f), end = NormalizedPoint(2, 1, 0.5f, 0.3f), durationMs = 300L, delayAfterMs = 0L),
            MacroStep(3, 2, StepKind.WAIT, durationMs = 500L, delayAfterMs = 0L),
        )

        var done = false
        runner.runScript(steps, bounds, repeatCount = 2, token = token, onAllDone = { done = true })

        assertTrue(done)
        assertEquals(
            listOf(
                "tap(1)", "delay(100)", "swipe(2,300)", "delay(500)",
                "tap(1)", "delay(100)", "swipe(2,300)", "delay(500)",
            ),
            events,
        )
        assertEquals(6, runner.logsSnapshot().size)
    }

    @Test
    fun s3_infiniteRepeatStopsImmediatelyOnCancel() {
        var taps = 0
        val backend = object : GestureBackend {
            override fun dispatchTap(
                point: PixelPoint,
                token: CancellationToken,
                onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
            ) {
                taps++
                if (taps >= 3) token.cancel()
                onFinished(true, true)
            }
        }
        val runner = SequentialGestureRunner(backend)
        val token = CancellationToken(sessionId = 100L)
        val bounds = ScreenBounds(1080, 2400, 1)
        val steps = listOf(
            MacroStep(1, 0, StepKind.TAP, start = NormalizedPoint(1, 0, 0.5f, 0.5f), delayAfterMs = 0L),
        )
        var done = false
        runner.runScript(steps, bounds, repeatCount = 0, token = token, onAllDone = { done = true })
        assertTrue(done)
        assertEquals(3, taps)
    }
}
