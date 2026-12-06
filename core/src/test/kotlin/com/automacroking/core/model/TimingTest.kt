package com.automacroking.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TimingTest {

    @Test
    fun `기본값은 정의서의 초기 제안값과 같다`() {
        val timing = Timing.DEFAULT

        assertEquals(80L, timing.touchMillis)
        assertEquals(300L, timing.actionIntervalMillis)
        assertEquals(300L, timing.stabilizationMillis)
        assertEquals(500L, timing.recognitionPollMillis)
        assertEquals(10_000L, timing.conditionTimeoutMillis)
        assertEquals(2, timing.maxRetries)
    }

    @Test
    fun `오버라이드는 지정한 필드만 덮어쓴다`() {
        val base = Timing.DEFAULT

        val merged = base.apply(TimingOverride(actionIntervalMillis = 1_200, maxRetries = 0))

        assertEquals(1_200L, merged.actionIntervalMillis)
        assertEquals(0, merged.maxRetries)
        assertEquals(base.touchMillis, merged.touchMillis)
        assertEquals(base.stabilizationMillis, merged.stabilizationMillis)
        assertEquals(base.recognitionPollMillis, merged.recognitionPollMillis)
        assertEquals(base.conditionTimeoutMillis, merged.conditionTimeoutMillis)
    }

    @Test
    fun `빈 오버라이드는 원본과 같은 값을 만든다`() {
        assertEquals(Timing.DEFAULT, Timing.DEFAULT.apply(TimingOverride()))
    }

    @Test
    fun `인식 주기는 0일 수 없다`() {
        assertThrows(IllegalArgumentException::class.java) {
            Timing(recognitionPollMillis = 0)
        }
    }

    @Test
    fun `조건 타임아웃은 0일 수 없다`() {
        assertThrows(IllegalArgumentException::class.java) {
            Timing(conditionTimeoutMillis = 0)
        }
    }

    @Test
    fun `재시도 횟수는 상한을 넘을 수 없다`() {
        assertThrows(IllegalArgumentException::class.java) {
            Timing(maxRetries = Timing.MAX_RETRY_LIMIT + 1)
        }
    }

    @Test
    fun `음수 시간은 거부한다`() {
        assertThrows(IllegalArgumentException::class.java) {
            Timing(touchMillis = -1)
        }
    }
}
