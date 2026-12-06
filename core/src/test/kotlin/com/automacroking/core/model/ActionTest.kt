package com.automacroking.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ActionTest {

    private val point = NormalizedPoint(0.5f, 0.5f)

    @Test
    fun `TAP에는 지점이 필요하다`() {
        val exception = assertThrows(IllegalArgumentException::class.java) {
            Action(id = ActionId("a1"), type = ActionType.TAP)
        }
        assertEquals(true, exception.message?.contains("target") == true)
    }

    @Test
    fun `TAP은 지점이 있으면 만들 수 있다`() {
        val action = Action(id = ActionId("a1"), type = ActionType.TAP, target = point)

        assertEquals(ActionType.TAP, action.type)
        assertEquals(point, action.target)
        assertEquals(FailurePolicy.STOP, action.failurePolicy)
        assertEquals(true, action.enabled)
    }

    @Test
    fun `SWIPE에는 두 점 이상의 경로가 필요하다`() {
        assertThrows(IllegalArgumentException::class.java) {
            Action(
                id = ActionId("s1"),
                type = ActionType.SWIPE,
                path = listOf(NormalizedPoint(0.1f, 0.1f)),
            )
        }
    }

    @Test
    fun `SWIPE 경로가 두 점이면 만들 수 있다`() {
        val action = Action(
            id = ActionId("s1"),
            type = ActionType.SWIPE,
            path = listOf(NormalizedPoint(0.1f, 0.1f), NormalizedPoint(0.9f, 0.9f)),
        )

        assertEquals(2, action.path.size)
    }

    @Test
    fun `WAIT은 지점 없이 만들 수 있다`() {
        val action = Action(id = ActionId("w1"), type = ActionType.WAIT)

        assertEquals(null, action.target)
    }

    @Test
    fun `정규화 좌표는 0과 1 사이여야 한다`() {
        assertThrows(IllegalArgumentException::class.java) { NormalizedPoint(1.01f, 0.5f) }
        assertThrows(IllegalArgumentException::class.java) { NormalizedPoint(0.5f, -0.01f) }
        assertThrows(IllegalArgumentException::class.java) { NormalizedPoint(Float.NaN, 0.5f) }
    }

    @Test
    fun `동작 ID는 비어 있을 수 없다`() {
        assertThrows(IllegalArgumentException::class.java) { ActionId("  ") }
    }
}
