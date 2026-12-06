package com.automacroking.core.model

/**
 * 동작 실행에 쓰는 시간 설정. 값은 실기기 튜닝 전 초기 제안값이며,
 * 공통 설정과 개별 오버라이드를 별도로 저장한다는 규칙을 타입으로 고정한다.
 *
 * 단조 시계(elapsedRealtime 등)로 측정하는 것을 전제로 하므로, 여기 값은 모두 밀리초/횟수다.
 */
data class Timing(
    val touchMillis: Long = 80,
    val actionIntervalMillis: Long = 300,
    val stabilizationMillis: Long = 300,
    val recognitionPollMillis: Long = 500,
    val conditionTimeoutMillis: Long = 10_000,
    val maxRetries: Int = 2,
) {
    init {
        require(touchMillis >= 0) { "touchMillis는 0 이상이어야 한다." }
        require(actionIntervalMillis >= 0) { "actionIntervalMillis는 0 이상이어야 한다." }
        require(stabilizationMillis >= 0) { "stabilizationMillis는 0 이상이어야 한다." }
        // 0이면 무제한 폴링(바쁜 대기)이 되므로 양수를 강제한다.
        require(recognitionPollMillis > 0) { "recognitionPollMillis는 0보다 커야 한다." }
        require(conditionTimeoutMillis > 0) { "conditionTimeoutMillis는 0보다 커야 한다." }
        require(maxRetries in 0..MAX_RETRY_LIMIT) { "maxRetries는 0~$MAX_RETRY_LIMIT 범위여야 한다." }
    }

    /** null이 아닌 필드만 덮어쓴 새 설정을 만든다. 원본은 바뀌지 않는다. */
    fun apply(override: TimingOverride): Timing = Timing(
        touchMillis = override.touchMillis ?: touchMillis,
        actionIntervalMillis = override.actionIntervalMillis ?: actionIntervalMillis,
        stabilizationMillis = override.stabilizationMillis ?: stabilizationMillis,
        recognitionPollMillis = override.recognitionPollMillis ?: recognitionPollMillis,
        conditionTimeoutMillis = override.conditionTimeoutMillis ?: conditionTimeoutMillis,
        maxRetries = override.maxRetries ?: maxRetries,
    )

    companion object {
        const val MAX_RETRY_LIMIT: Int = 5

        /** 실기기 튜닝 전 초기 제안값. */
        val DEFAULT: Timing = Timing()
    }
}

/**
 * 개별 동작이 공통 설정 위에 덮어쓰는 값. 모든 필드가 선택사항이다.
 */
data class TimingOverride(
    val touchMillis: Long? = null,
    val actionIntervalMillis: Long? = null,
    val stabilizationMillis: Long? = null,
    val recognitionPollMillis: Long? = null,
    val conditionTimeoutMillis: Long? = null,
    val maxRetries: Int? = null,
)
