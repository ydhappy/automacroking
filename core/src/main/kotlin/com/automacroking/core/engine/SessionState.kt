package com.automacroking.core.engine

/**
 * 실행 세션의 상태. 정의서 §5의 상태 머신을 그대로 옮겼다.
 *
 * IDLE → EDITING/RECORDING → READY → RUNNING ↔ PAUSED → STOPPING → IDLE
 * 어떤 상태에서든 복구할 수 없는 오류는 ERROR로 보내고 정리한 뒤 RESET으로 IDLE이 된다.
 */
enum class SessionState {
    IDLE,
    EDITING,
    RECORDING,
    READY,
    RUNNING,
    PAUSED,
    STOPPING,
    ERROR,
}

/** 상태를 바꾸는 사건. */
enum class SessionEvent {
    OPEN_EDITOR,
    CLOSE_EDITOR,
    START_RECORDING,
    FINISH_RECORDING,

    /** 저장된 매크로를 불러와 실행 준비 상태로 만든다. */
    LOAD,
    START,
    PAUSE,
    RESUME,
    REQUEST_STOP,
    FINISH_STOP,
    FAIL,
    RESET,
}

/**
 * 한 번의 전이 결과. 거부된 경우에도 현재 상태는 유지된다.
 *
 * @param sessionId 전이 후 세션 ID. START가 수락될 때만 새 값으로 증가한다.
 */
data class Transition(
    val from: SessionState,
    val to: SessionState,
    val accepted: Boolean,
    val reason: String?,
    val sessionId: Long,
)

/**
 * 세션 상태 머신. UI나 서비스와 분리되어 있고 순수 Kotlin으로 동작하므로 단위 테스트가 가능하다.
 *
 * START 중복(시작 연타)은 거부하고 기존 세션 ID를 유지한다. 새 실행을 시작하려면
 * 반드시 STOPPING → FINISH_STOP을 거쳐 IDLE로 돌아와야 한다.
 */
class SessionStateMachine(initial: SessionState = SessionState.IDLE) {

    var state: SessionState = initial
        private set

    /** 0은 아직 시작된 세션이 없음을 뜻한다. */
    var sessionId: Long = 0L
        private set

    fun dispatch(event: SessionEvent): Transition {
        val from = state
        val next = nextState(from, event)
        return if (next == null) {
            Transition(from = from, to = from, accepted = false, reason = rejectReason(from, event), sessionId = sessionId)
        } else {
            if (event == SessionEvent.START) {
                sessionId += 1
            }
            state = next
            Transition(from = from, to = next, accepted = true, reason = null, sessionId = sessionId)
        }
    }

    private fun nextState(from: SessionState, event: SessionEvent): SessionState? = when (from) {
        SessionState.IDLE -> when (event) {
            SessionEvent.OPEN_EDITOR -> SessionState.EDITING
            SessionEvent.START_RECORDING -> SessionState.RECORDING
            SessionEvent.LOAD -> SessionState.READY
            else -> null
        }

        SessionState.EDITING -> when (event) {
            SessionEvent.CLOSE_EDITOR -> SessionState.READY
            else -> null
        }

        SessionState.RECORDING -> when (event) {
            SessionEvent.FINISH_RECORDING -> SessionState.READY
            else -> null
        }

        SessionState.READY -> when (event) {
            SessionEvent.START -> SessionState.RUNNING
            SessionEvent.OPEN_EDITOR -> SessionState.EDITING
            else -> null
        }

        SessionState.RUNNING -> when (event) {
            SessionEvent.PAUSE -> SessionState.PAUSED
            SessionEvent.REQUEST_STOP -> SessionState.STOPPING
            SessionEvent.FAIL -> SessionState.ERROR
            else -> null
        }

        SessionState.PAUSED -> when (event) {
            SessionEvent.RESUME -> SessionState.RUNNING
            SessionEvent.REQUEST_STOP -> SessionState.STOPPING
            SessionEvent.FAIL -> SessionState.ERROR
            else -> null
        }

        SessionState.STOPPING -> when (event) {
            SessionEvent.FINISH_STOP -> SessionState.IDLE
            else -> null
        }

        SessionState.ERROR -> when (event) {
            SessionEvent.RESET -> SessionState.IDLE
            else -> null
        }
    }

    private fun rejectReason(from: SessionState, event: SessionEvent): String = when {
        from == SessionState.RUNNING && event == SessionEvent.START ->
            "이미 실행 중인 세션이 있다. 중지 후 다시 시작해야 한다."

        from == SessionState.IDLE && event == SessionEvent.START ->
            "준비(READY) 상태가 아니므로 실행을 시작할 수 없다."

        else -> "$from 상태에서 $event 전이는 허용되지 않는다."
    }
}
