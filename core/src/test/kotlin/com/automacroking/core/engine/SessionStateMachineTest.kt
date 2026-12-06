package com.automacroking.core.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionStateMachineTest {

    private fun ready(): SessionStateMachine = SessionStateMachine().apply {
        dispatch(SessionEvent.OPEN_EDITOR)
        dispatch(SessionEvent.CLOSE_EDITOR)
    }

    @Test
    fun `처음에는 IDLE이고 세션이 없다`() {
        val machine = SessionStateMachine()

        assertEquals(SessionState.IDLE, machine.state)
        assertEquals(0L, machine.sessionId)
    }

    @Test
    fun `준비되지 않은 상태의 시작은 거부된다`() {
        val machine = SessionStateMachine()

        val transition = machine.dispatch(SessionEvent.START)

        assertFalse(transition.accepted)
        assertEquals(SessionState.IDLE, machine.state)
        assertEquals(0L, machine.sessionId)
        assertTrue(transition.reason?.isNotBlank() == true)
    }

    @Test
    fun `편집 후 준비 상태에서 시작하면 실행 세션이 열린다`() {
        val machine = ready()

        assertEquals(SessionState.READY, machine.state)

        val transition = machine.dispatch(SessionEvent.START)

        assertTrue(transition.accepted)
        assertEquals(SessionState.RUNNING, machine.state)
        assertEquals(1L, machine.sessionId)
        assertNull(transition.reason)
    }

    @Test
    fun `실행 중 재시작은 거부되고 세션 ID가 유지된다`() {
        val machine = ready()
        machine.dispatch(SessionEvent.START)
        val sessionBefore = machine.sessionId

        val transition = machine.dispatch(SessionEvent.START)

        assertFalse(transition.accepted)
        assertEquals(SessionState.RUNNING, machine.state)
        assertEquals(sessionBefore, machine.sessionId)
    }

    @Test
    fun `일시정지와 재개가 상태를 왕복한다`() {
        val machine = ready()
        machine.dispatch(SessionEvent.START)

        assertTrue(machine.dispatch(SessionEvent.PAUSE).accepted)
        assertEquals(SessionState.PAUSED, machine.state)

        assertFalse(machine.dispatch(SessionEvent.START).accepted)

        assertTrue(machine.dispatch(SessionEvent.RESUME).accepted)
        assertEquals(SessionState.RUNNING, machine.state)
    }

    @Test
    fun `중지 요청은 STOPPING을 거쳐 IDLE로 돌아온다`() {
        val machine = ready()
        machine.dispatch(SessionEvent.START)

        assertTrue(machine.dispatch(SessionEvent.REQUEST_STOP).accepted)
        assertEquals(SessionState.STOPPING, machine.state)

        assertTrue(machine.dispatch(SessionEvent.FINISH_STOP).accepted)
        assertEquals(SessionState.IDLE, machine.state)
    }

    @Test
    fun `중지 중에는 새 시작이 거부된다`() {
        val machine = ready()
        machine.dispatch(SessionEvent.START)
        machine.dispatch(SessionEvent.REQUEST_STOP)

        val transition = machine.dispatch(SessionEvent.START)

        assertFalse(transition.accepted)
        assertEquals(SessionState.STOPPING, machine.state)
    }

    @Test
    fun `오류는 ERROR로 가고 RESET 후에만 다시 시작할 수 있다`() {
        val machine = ready()
        machine.dispatch(SessionEvent.START)

        assertTrue(machine.dispatch(SessionEvent.FAIL).accepted)
        assertEquals(SessionState.ERROR, machine.state)
        assertFalse(machine.dispatch(SessionEvent.START).accepted)

        assertTrue(machine.dispatch(SessionEvent.RESET).accepted)
        assertEquals(SessionState.IDLE, machine.state)
    }

    @Test
    fun `녹화는 RECORDING을 거쳐 READY가 된다`() {
        val machine = SessionStateMachine()

        assertTrue(machine.dispatch(SessionEvent.START_RECORDING).accepted)
        assertEquals(SessionState.RECORDING, machine.state)

        assertTrue(machine.dispatch(SessionEvent.FINISH_RECORDING).accepted)
        assertEquals(SessionState.READY, machine.state)
    }

    @Test
    fun `두 번째 세션은 새 ID를 받는다`() {
        val machine = ready()
        machine.dispatch(SessionEvent.START)
        machine.dispatch(SessionEvent.REQUEST_STOP)
        machine.dispatch(SessionEvent.FINISH_STOP)

        // 중지 후에는 IDLE이므로 저장된 매크로를 다시 불러와야 시작할 수 있다.
        assertTrue(machine.dispatch(SessionEvent.LOAD).accepted)
        machine.dispatch(SessionEvent.START)

        assertEquals(2L, machine.sessionId)
    }

    @Test
    fun `저장된 매크로는 IDLE에서 바로 준비 상태로 불러온다`() {
        val machine = SessionStateMachine()

        assertTrue(machine.dispatch(SessionEvent.LOAD).accepted)
        assertEquals(SessionState.READY, machine.state)
    }
}
