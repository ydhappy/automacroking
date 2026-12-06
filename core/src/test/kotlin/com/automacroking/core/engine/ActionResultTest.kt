package com.automacroking.core.engine

import com.automacroking.core.model.ActionId
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionResultTest {

    private val id = ActionId("a1")

    @Test
    fun `성공은 SUCCESS 하나뿐이다`() {
        assertTrue(ActionResult(id, ResultStatus.SUCCESS).isSuccess)
        assertFalse(ActionResult(id, ResultStatus.UNVERIFIED).isSuccess)
        assertFalse(ActionResult(id, ResultStatus.TIMEOUT).isSuccess)
        assertFalse(ActionResult(id, ResultStatus.CANCELLED).isSuccess)
        assertFalse(ActionResult(id, ResultStatus.UNSUPPORTED).isSuccess)
    }

    @Test
    fun `미확인 결과는 실패로 보고한다`() {
        val result = ActionResult(id, ResultStatus.UNVERIFIED)

        assertTrue(result.isFailure)
        assertFalse(result.isSuccess)
    }

    @Test
    fun `FAILED에는 실패 코드가 필요하다`() {
        assertThrows(IllegalArgumentException::class.java) {
            ActionResult(id, ResultStatus.FAILED)
        }

        val withCode = ActionResult(id, ResultStatus.FAILED, FailureCode.TARGET_NOT_FOUND)
        assertTrue(withCode.isFailure)
    }

    @Test
    fun `음수 경과 시간은 거부한다`() {
        assertThrows(IllegalArgumentException::class.java) {
            ActionResult(id, ResultStatus.SUCCESS, elapsedMillis = -1)
        }
    }
}
