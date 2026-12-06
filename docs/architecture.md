# 아키텍처

S0 시점의 실제 구조와, 이후 단계에서 추가할 경계를 함께 적는다. **아직 없는 것은 "계획"으로 표시**하고 완료로 쓰지 않는다.

## 1. 모듈

```text
app/            com.automacroking.app
                  MainActivity — 진입 화면 (S0)
                  (S1) FloatingToolbarService, MacroEditorActivity, SettingsActivity
core/           com.automacroking.core  (Android library, 단위 테스트 대상)
  model/          Action, ActionType, ActionId, NormalizedPoint, Timing, TimingOverride, FailurePolicy
  engine/         SessionState, SessionEvent, SessionStateMachine, Transition,
                  ActionResult, ResultStatus, FailureCode
  (S1) accessibility/ gesture/ coordinate/ overlay/
  (S2) scheduler/ storage/ diagnostics/
  (S3) recorder/
  (S4) capture/ recognition/
  (S5) text/ appcontrol/
```

- `core`는 지금 Android API에 의존하지 않는 순수 Kotlin 코드만 갖는다. 접근성·오버레이·캡처가 들어오는 시점에 같은 모듈 안에서 패키지로 분리하고, 단위 테스트가 가능한 부분은 계속 순수 코드로 유지한다.
- 모듈을 더 쪼개는 기준: (a) 단위 테스트만으로 검증 가능한 순수 로직, (b) Android 프레임워크에 직접 붙는 어댑터, (c) UI. 지금은 `app`/`core` 두 개로 충분하다.

## 2. 실행 세션 상태 머신

`core/engine/SessionState.kt`에 구현되어 있고, 테스트로 고정되어 있다.

```text
IDLE ──OPEN_EDITOR──▶ EDITING ──CLOSE_EDITOR──▶ READY ──START──▶ RUNNING
 │  └──START_RECORDING──▶ RECORDING ──FINISH_RECORDING──▶ READY      │  ▲
 └──LOAD──▶ READY                                                   │  │RESUME
                                                          PAUSE ────┘  │
                                                            ▼         │
                                                         PAUSED ──────┘
RUNNING/PAUSED ──REQUEST_STOP──▶ STOPPING ──FINISH_STOP──▶ IDLE
RUNNING/PAUSED ──FAIL──▶ ERROR ──RESET──▶ IDLE
```

| 현재 상태 | 사건 | 다음 상태 |
| --- | --- | --- |
| IDLE | OPEN_EDITOR | EDITING |
| IDLE | START_RECORDING | RECORDING |
| IDLE | LOAD | READY |
| EDITING | CLOSE_EDITOR | READY |
| RECORDING | FINISH_RECORDING | READY |
| READY | START | RUNNING (세션 ID +1) |
| READY | OPEN_EDITOR | EDITING |
| RUNNING | PAUSE / REQUEST_STOP / FAIL | PAUSED / STOPPING / ERROR |
| PAUSED | RESUME / REQUEST_STOP / FAIL | RUNNING / STOPPING / ERROR |
| STOPPING | FINISH_STOP | IDLE |
| ERROR | RESET | IDLE |

- 허용되지 않는 전이는 **거부**되고 상태·세션 ID가 유지된다. 실행 중 `START`(시작 연타)는 거부된다.
- 세션 ID는 START가 수락될 때만 증가한다. 이후 단계에서 취소 토큰·이전 콜백 무효화에 이 ID를 쓴다.

## 3. 모델

- `Action(id, type, target, path, timingOverride, enabled, failurePolicy)`
  - `TAP`/`LONG_PRESS`는 `target` 필수, `SWIPE`는 2점 이상 경로 필수, `WAIT`은 지점 없음.
  - 검증은 생성자에서 한다(잘못된 데이터가 저장·실행 단계로 흘러가지 않게).
- `NormalizedPoint(x, y)` — 0.0~1.0. 해상도·회전과 무관하게 저장하고 실행 시 창 경계로 환산한다(S1).
- `Timing` — 공통 설정(터치 80ms, 동작 간격 300ms, 안정화 300ms, 인식 주기 500ms, 조건 타임아웃 10s, 재시도 2회). 모두 실기기 튜닝 전 초기 제안값이다.
- `TimingOverride` — 개별 동작이 선택적으로 덮어쓰는 값. `Timing.apply(override)`가 병합한다.
- `ActionResult(actionId, status, failureCode, elapsedMillis)` — `SUCCESS`만 성공. `UNVERIFIED`·`TIMEOUT`·`CANCELLED`·`UNSUPPORTED`는 실패로 보고한다. `FAILED`에는 `FailureCode`가 필수.

## 4. 원칙

- **단일 서비스·단일 엔진**: `AccessibilityService`는 하나. 오버레이·녹화·인식은 서비스가 소유한 엔진에 위임한다.
- **UI는 엔진을 우회하지 않는다**: 시작/중지/편집은 상태 머신의 사건으로만 요청한다.
- **시간**: 단조 시계. 바쁜 대기 금지, 폴링은 `recognitionPollMillis` 상한 안에서.
- **검증 구분**: 제스처 전달 성공(`dispatchGesture` 반환)과 업무 결과 성공을 분리한다. 결과를 확인할 수 없으면 `UNVERIFIED`.
- **취소**: 중지 시 대기·인식 작업을 취소하고 이후 제스처 예약을 막는다. 이미 전달된 제스처의 취소 가능 범위는 로그에 남긴다.
- **저장**: 앱 전용 저장소. 스키마 버전·안정 ID·마이그레이션을 S2에서 도입. 가져온 매크로는 자동 실행하지 않는다.
- **로그**: 단계 번호·시간·상태·실패 코드·재시도 횟수만. 원문 입력값·화면 원본·인증정보는 기본 저장하지 않는다.

## 5. 단계별 추가 계획

| 단계 | 추가할 것 | 검증 |
| --- | --- | --- |
| S1 | `MacroAccessibilityService`(단일), `TYPE_ACCESSIBILITY_OVERLAY` 제어바, 좌표 환산·`dispatchGesture` 실행, 권한 상태 화면 | 시작/중지 반복, 다중 지점, 회전, 권한 오류 — 실기기 |
| S2 | 시간 엔진(상속·일괄 변경·조건 대기), 매크로 저장(JSON/Room), 타임라인 편집 | 기본값 상속, 선택 일괄 변경, 복원 |
| S3 | 동작 녹화·재생(지원 범위 명시, 중복 이벤트 방지) | 녹화 시간 비교, 누락 표시 |
| S4 | 이미지 템플릿 매칭(OpenCV 후보), OCR(한/영), 조건 대기·분기 | 테스트 데이터셋, 오탐 측정 |
| S5 | 텍스트 작성·수정(ACTION_SET_TEXT/SET_SELECTION, 붙여넣기 대체), 변수, 앱 전환 | 한글/영문/이모지, 결과 검증 |
| S6 | 취소·권한·메모리·배터리·장시간 반복 안정화 | 100회 시작/중지, ANR·크래시 |
| S7 | 서명 릴리스, 체크섬, 테스트 보고서 | 서명 검증, 업데이트 설치 |

## 6. 테스트 전략

- `core`의 순수 로직: JUnit4 단위 테스트(`./gradlew test`). 현재 58개.
- Android 의존 로직: Robolectric 또는 계측 테스트를 S1에서 도입 검토. CI에는 에뮬레이터 job을 별도로 둔다(아직 없음).
- 실기기: Galaxy S25 Edge / Android 16·17에서 접근성·오버레이·IME·회전을 확인하고, 결과를 `docs/test-report.md`에 단계별로 남긴다(파일은 검증을 시작하는 단계에서 만든다).
