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

    @Test
    fun logsAreCappedForVeryLongInfiniteRuns() {
        var taps = 0
        val pending = ArrayDeque<() -> Unit>()
        val backend = object : GestureBackend {
            override fun dispatchTap(
                point: PixelPoint,
                token: CancellationToken,
                onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
            ) {
                taps++
                if (taps >= 700) token.cancel()
                // 실제 Android처럼 콜백을 나중에 부른다(재귀 스택으로 테스트가 죽지 않게).
                pending.addLast { onFinished(true, true) }
            }

            override fun scheduleDelay(delayMs: Long, token: CancellationToken, onElapsed: () -> Unit) {
                pending.addLast { if (!token.isCancelled) onElapsed() }
            }
        }
        val runner = SequentialGestureRunner(backend)
        val token = CancellationToken(1L)
        val steps = listOf(
            MacroStep(1, 0, StepKind.TAP, start = NormalizedPoint(1, 0, 0.5f, 0.5f), delayAfterMs = 0L),
        )
        runner.runScript(
            steps, ScreenBounds(1080, 2400), repeatCount = 0, token = token, onAllDone = {},
        )
        while (pending.isNotEmpty()) pending.removeFirst().invoke()
        assertEquals(700, taps)
        assertEquals(SequentialGestureRunner.MAX_LOG_ENTRIES, runner.logsSnapshot().size)
    }

    @Test
    fun waitForTextTimeoutUsesFull60SecondRange() {
        var delayedMs = 0L
        val backend = object : GestureBackend {
            override fun dispatchTap(
                point: PixelPoint,
                token: CancellationToken,
                onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
            ) = onFinished(true, true)

            override fun findTextCenterAsync(
                targetText: String,
                stepId: Int,
                bounds: ScreenBounds,
                onResult: (PixelPoint?) -> Unit,
            ) = onResult(null)

            override fun scheduleDelay(delayMs: Long, token: CancellationToken, onElapsed: () -> Unit) {
                delayedMs += delayMs
                onElapsed()
            }
        }
        val runner = SequentialGestureRunner(backend)
        val token = CancellationToken(2L)
        val steps = listOf(
            MacroStep(1, 0, StepKind.WAIT_FOR_TEXT, durationMs = 45000L, delayAfterMs = 0L, targetText = "확인"),
        )
        var done = false
        runner.runScript(
            steps, ScreenBounds(1080, 2400), repeatCount = 1, token = token, onAllDone = { done = true },
        )
        assertTrue(done)
        // 이전에는 30초에서 잘려 60000ms가 아니라 30000ms만 대기했다.
        assertEquals(45000L, delayedMs)
        assertEquals(ResultStatus.TIMEOUT, runner.logsSnapshot().last().result)
    }

    @Test
    fun waitForTextCancelIsLoggedAsCancelledNotTimeout() {
        val token = CancellationToken(3L)
        val backend = object : GestureBackend {
            override fun dispatchTap(
                point: PixelPoint,
                token: CancellationToken,
                onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
            ) = onFinished(true, true)

            override fun findTextCenterAsync(
                targetText: String,
                stepId: Int,
                bounds: ScreenBounds,
                onResult: (PixelPoint?) -> Unit,
            ) {
                token.cancel()
                onResult(null)
            }
        }
        val runner = SequentialGestureRunner(backend)
        val steps = listOf(
            MacroStep(1, 0, StepKind.WAIT_FOR_TEXT, durationMs = 5000L, delayAfterMs = 0L, targetText = "확인"),
        )
        var done = false
        runner.runScript(
            steps, ScreenBounds(1080, 2400), repeatCount = 1, token = token, onAllDone = { done = true },
        )
        assertTrue(done)
        assertEquals(ResultStatus.CANCELLED, runner.logsSnapshot().last().result)
    }

    @Test
    fun onAdvanceReportsNextResumePointAfterEachStep() {
        val backend = object : GestureBackend {
            override fun dispatchTap(
                point: PixelPoint,
                token: CancellationToken,
                onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
            ) = onFinished(true, true)

            override fun scheduleDelay(delayMs: Long, token: CancellationToken, onElapsed: () -> Unit) = onElapsed()
        }
        val runner = SequentialGestureRunner(backend)
        val token = CancellationToken(4L)
        val steps = listOf(
            MacroStep(1, 0, StepKind.TAP, start = NormalizedPoint(1, 0, 0.5f, 0.5f), delayAfterMs = 100L),
            MacroStep(2, 1, StepKind.TAP, start = NormalizedPoint(2, 1, 0.5f, 0.5f), delayAfterMs = 100L),
        )
        val advances = mutableListOf<Pair<Int, Int>>()
        runner.runScript(
            steps, ScreenBounds(1080, 2400), repeatCount = 2, token = token,
            onAdvance = { iteration, nextIndex -> advances.add(iteration to nextIndex) },
            onAllDone = {},
        )
        assertEquals(listOf(1 to 1, 2 to 0, 2 to 1, 3 to 0), advances)
    }

    @Test
    fun pausingDuringDelayResumesAtNextStepWithoutRepeatingCompletedStep() {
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

            override fun scheduleDelay(delayMs: Long, token: CancellationToken, onElapsed: () -> Unit) {
                // 첫 스텝 뒤 대기 중에 일시정지된 상황: 예약을 버린다.
                if (events.size == 1 && delayMs == 100L) return
                onElapsed()
            }
        }
        val runner = SequentialGestureRunner(backend)
        val steps = listOf(
            MacroStep(1, 0, StepKind.TAP, start = NormalizedPoint(1, 0, 0.5f, 0.5f), delayAfterMs = 100L),
            MacroStep(2, 1, StepKind.TAP, start = NormalizedPoint(2, 1, 0.5f, 0.5f), delayAfterMs = 0L),
        )
        val advances = mutableListOf<Pair<Int, Int>>()
        val token1 = CancellationToken(10L)
        var firstDone = false
        runner.runScript(
            steps, ScreenBounds(1080, 2400), repeatCount = 1, token = token1,
            onAdvance = { iteration, nextIndex -> advances.add(iteration to nextIndex) },
            onAllDone = { firstDone = true },
        )
        token1.cancel()
        assertFalse(firstDone)
        assertEquals(listOf(1 to 1), advances)

        // 앱이 onAdvance로 받은 지점부터 재개한다.
        val (iter, idx) = advances.last()
        var secondDone = false
        runner.runScript(
            steps, ScreenBounds(1080, 2400), repeatCount = 1,
            startIteration = iter, startIndex = idx,
            token = CancellationToken(11L), onAllDone = { secondDone = true },
        )
        assertTrue(secondDone)
        assertEquals(listOf("tap(1)", "tap(2)"), events)
    }

    @Test
    fun boundsProviderRecalculatesTapPixelAfterRotation() {
        val captured = mutableListOf<PixelPoint>()
        val backend = object : GestureBackend {
            override fun dispatchTap(
                point: PixelPoint,
                token: CancellationToken,
                onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
            ) {
                captured.add(point)
                onFinished(true, true)
            }
        }
        val runner = SequentialGestureRunner(backend)
        val steps = listOf(
            MacroStep(1, 0, StepKind.TAP, start = NormalizedPoint(1, 0, 0.5f, 0.5f), delayAfterMs = 0L),
            MacroStep(2, 1, StepKind.TAP, start = NormalizedPoint(2, 1, 0.5f, 0.5f), delayAfterMs = 0L),
        )
        var calls = 0
        val provider = {
            calls++
            if (calls == 1) ScreenBounds(1080, 2400) else ScreenBounds(2400, 1080)
        }
        runner.runScript(
            steps, ScreenBounds(1080, 2400), repeatCount = 1,
            token = CancellationToken(20L), onAllDone = {}, boundsProvider = provider,
        )
        assertEquals(2, captured.size)
        assertEquals(540f, captured[0].xPx, 0.5f)
        assertEquals(1200f, captured[0].yPx, 0.5f)
        assertEquals(1200f, captured[1].xPx, 0.5f)
        assertEquals(540f, captured[1].yPx, 0.5f)
    }

    @Test
    fun findTapDispatchesAtFoundPointAndSkipsWhenMissing() {
        val taps = mutableListOf<PixelPoint>()
        val backend = object : GestureBackend {
            override fun dispatchTap(
                point: PixelPoint,
                token: CancellationToken,
                onFinished: (accepted: Boolean, completed: Boolean) -> Unit,
            ) {
                taps.add(point)
                onFinished(true, true)
            }

            override fun findTextCenterAsync(
                targetText: String,
                stepId: Int,
                bounds: ScreenBounds,
                onResult: (PixelPoint?) -> Unit,
            ) {
                onResult(if (targetText == "확인") PixelPoint(stepId, 300f, 900f) else null)
            }
        }
        val runner = SequentialGestureRunner(backend)
        val steps = listOf(
            MacroStep(1, 0, StepKind.FIND_TAP, targetText = "확인", delayAfterMs = 0L),
            MacroStep(2, 1, StepKind.FIND_TAP, targetText = "없는글자", delayAfterMs = 0L),
            MacroStep(3, 2, StepKind.FIND_TAP, targetText = "확인", delayAfterMs = 0L),
        )
        var done = false
        runner.runScript(
            steps, ScreenBounds(1080, 2400), repeatCount = 1,
            token = CancellationToken(30L), onAllDone = { done = true },
        )
        assertTrue(done)
        assertEquals(2, taps.size)
        assertEquals(300f, taps[0].xPx, 0.1f)
        val logs = runner.logsSnapshot()
        assertEquals(ResultStatus.FAILED, logs[1].result)
        assertTrue(logs[1].note.contains("미발견"))
    }
}
