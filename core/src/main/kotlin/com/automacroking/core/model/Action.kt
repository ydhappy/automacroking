package com.automacroking.core.model

/**
 * 동작에 부여하는 안정적인 식별자. 저장·로그·취소 토큰에서 같은 값을 쓴다.
 */
@JvmInline
value class ActionId(val value: String) {
    init {
        require(value.isNotBlank()) { "ActionId는 비어 있을 수 없다." }
    }
}

/**
 * S0/S1에서 실제로 구현하는 동작 종류만 둔다.
 * 새 동작은 구현과 테스트가 같은 변경에 들어올 때만 여기에 추가한다.
 */
enum class ActionType {
    TAP,
    LONG_PRESS,
    SWIPE,
    WAIT,
}

/**
 * 화면 크기·해상도와 무관하게 저장하는 정규화 좌표(0.0~1.0).
 * 실행 시점의 대상 창 경계로 실제 픽셀을 계산한다.
 */
data class NormalizedPoint(val x: Float, val y: Float) {
    init {
        require(x.isFinite() && x in 0f..1f) { "x는 0.0~1.0 범위의 유한값이어야 한다: $x" }
        require(y.isFinite() && y in 0f..1f) { "y는 0.0~1.0 범위의 유한값이어야 한다: $y" }
    }
}

/** 실패했을 때 실행 세션이 취할 정책. 자동 재실행은 재시도 횟수 상한 안에서만 한다. */
enum class FailurePolicy {
    STOP,
    SKIP,
    RETRY,
}

/**
 * 한 단계의 실행 단위.
 *
 * @param target TAP·LONG_PRESS에서 누를 지점
 * @param path SWIPE의 경로(2점 이상)
 * @param timingOverride 이 동작에만 적용하는 시간 설정. null이면 공통 설정을 상속한다.
 */
data class Action(
    val id: ActionId,
    val type: ActionType,
    val target: NormalizedPoint? = null,
    val path: List<NormalizedPoint> = emptyList(),
    val timingOverride: TimingOverride? = null,
    val enabled: Boolean = true,
    val failurePolicy: FailurePolicy = FailurePolicy.STOP,
) {
    init {
        when (type) {
            ActionType.TAP, ActionType.LONG_PRESS ->
                require(target != null) { "$type 동작에는 target 지점이 필요하다." }

            ActionType.SWIPE ->
                require(path.size >= 2) { "SWIPE에는 2점 이상의 경로가 필요하다." }

            ActionType.WAIT -> Unit
        }
    }
}
