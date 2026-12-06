package com.automacroking.core.engine

import com.automacroking.core.model.ActionId

/**
 * 한 동작의 실행 결과. 검증할 수 없는 상태(UNVERIFIED)를 성공으로 승격하지 않는다.
 */
enum class ResultStatus {
    SUCCESS,
    FAILED,
    UNVERIFIED,
    CANCELLED,
    TIMEOUT,
    UNSUPPORTED,
}

/** 실패 원인 코드. 로그와 진단에 쓰며 원문 입력값·인증정보는 담지 않는다. */
enum class FailureCode {
    TARGET_NOT_FOUND,
    GESTURE_NOT_DISPATCHED,
    PRECONDITION_TIMEOUT,
    VERIFICATION_UNAVAILABLE,
    CANCELLED_BY_USER,
    UNSUPPORTED_PLATFORM,
}

data class ActionResult(
    val actionId: ActionId,
    val status: ResultStatus,
    val failureCode: FailureCode? = null,
    val elapsedMillis: Long = 0,
) {
    init {
        require(elapsedMillis >= 0) { "elapsedMillis는 0 이상이어야 한다." }
        require(status != ResultStatus.FAILED || failureCode != null) {
            "FAILED 결과에는 failureCode가 필요하다."
        }
    }

    /** 성공은 SUCCESS 하나뿐이다. UNVERIFIED·TIMEOUT·CANCELLED는 실패로 취급한다. */
    val isSuccess: Boolean
        get() = status == ResultStatus.SUCCESS

    /** 사용자에게 실패로 보고해야 하는 종료 상태인지. */
    val isFailure: Boolean
        get() = status != ResultStatus.SUCCESS
}
