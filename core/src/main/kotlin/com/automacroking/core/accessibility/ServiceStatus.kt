package com.automacroking.core.accessibility

import com.automacroking.core.engine.SessionState

data class AccessibilityConnectionState(
    val connected: Boolean,
    val serviceId: String,
    val reason: String? = null,
)

object OverlayStartGuard {

    fun canStart(
        connection: AccessibilityConnectionState,
        sessionState: SessionState,
    ): Pair<Boolean, String?> {
        if (!connection.connected) {
            return false to (connection.reason ?: "접근성 서비스가 연결되어 있지 않습니다.")
        }
        if (sessionState != SessionState.READY) {
            return false to "현재 상태($sessionState)에서는 시작할 수 없습니다. READY 상태여야 합니다."
        }
        return true to null
    }
}
