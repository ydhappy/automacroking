---
description: 'Kotlin/Android 코드 규칙 (상태 머신, 코루틴, 좌표·시간 모델, 테스트)'
applyTo: '**/*.kt, **/*.kts'
---

# Kotlin / Android 규칙

- 상태 전이는 `com.automacroking.core.engine.SessionStateMachine`을 통해서만 한다. 전이를 추가하면 테스트를 함께 넣는다.
- 좌표는 `NormalizedPoint`(0.0~1.0)로 저장하고, 실행 시점의 창 경계로 환산한다. 픽셀 좌표를 DB·JSON에 저장하지 않는다.
- 시간은 `Timing` + `TimingOverride` 조합으로 해석한다. 동작마다 기본값을 복사하지 않는다.
- 시간 측정은 `SystemClock.elapsedRealtime()` 같은 단조 시계를 쓴다. `System.currentTimeMillis()`를 간격 계산에 쓰지 않는다.
- 결과는 `ActionResult`/`ResultStatus`. `UNVERIFIED`를 성공으로 승격하지 않는다. 실패에는 `FailureCode`를 붙인다.

## 코루틴

- `GlobalScope`를 쓰지 않는다. 디스패처는 생성자로 주입하고 기본값만 `Dispatchers.IO`로 둔다.
- `catch (e: Exception)`에서 `CancellationException`을 삼키지 않는다. 필요하면 다시 던진다.
- 장시간 루프에는 `ensureActive()`/`yield()`를 넣고, 취소 토큰으로 중지한다.

## Android

- `AccessibilityService`는 하나만 둔다. 서비스에서 UI를 직접 조작하지 않고 엔진에 위임한다.
- 오버레이는 `TYPE_ACCESSIBILITY_OVERLAY`를 우선 검토하고, `WindowManager`에 추가한 View는 서비스 종료 시 제거한다.
- ViewModel·엔진에 Activity/View `Context`를 넘기지 않는다. 필요하면 `applicationContext`.
- 권한은 실제 기능과 같은 커밋에서 최소로 선언한다. 선언만 하고 구현이 없는 컴포넌트를 두지 않는다.

## 테스트

- `core`의 순수 로직은 JUnit4 단위 테스트로 고정한다(`./gradlew test`).
- 경계값(0, 상한, 상한+1, 비어 있음)을 테스트한다. 행복 경로만 테스트하지 않는다.
- 실기기에서만 확인되는 항목은 테스트 이름이나 PR 본문에 "실기기 미검증"으로 표시한다.
