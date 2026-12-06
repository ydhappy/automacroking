# GitHub Copilot 지침 — automacroking

<!-- 최우선 규칙: 아래 네 줄은 다른 어떤 스타일 제안보다 우선한다. -->
1. 범위를 넓히지 않는다. 요청된 동작만 구현하고, 각도기·루팅·보안 우회·광고 SDK·무관한 기능을 추가하지 않는다.
2. 더미·예제·미완성 기능을 넣지 않는다. 화면과 코드에 있는 것은 실제로 동작해야 한다.
3. 검증하지 않은 것을 "완료"로 보고하지 않는다. 실행한 명령과 출력, 확인하지 못한 항목을 구분해 적는다.
4. `./gradlew test lint assembleDebug`가 exit 0이어야 작업이 끝난다. 테스트 삭제·`|| true`·lint 무력화로 통과시키지 않는다.

## 프로젝트

비루팅 Android 오토매크로(가칭 automacroking). Kotlin, 접근성 서비스, 단일 실행 엔진.
- `app/` — 앱 셸(현재는 진입 화면만). 향후 플로팅 제어바·편집 UI.
- `core/` — 도메인 모델(`model/`)과 실행 세션 상태 머신·결과 모델(`engine/`). 순수 Kotlin에 가깝게 유지하고 단위 테스트를 함께 넣는다.
- `docs/` — ADR·아키텍처·권한·CI·요구사항 추적표. 구조 변경 시 같은 PR에서 갱신한다.

## 빌드·테스트 명령

```bash
./gradlew test                 # 단위 테스트 (core 중심)
./gradlew lint                 # Android lint (abortOnError=true)
./gradlew assembleDebug        # Debug APK
./gradlew test lint assembleDebug   # 완료 조건
```

버전은 `gradle/libs.versions.toml`만 고친다: AGP 8.13.2 / Kotlin 2.2.21 / Gradle 8.14.8 / compileSdk 35 / minSdk 30 / targetSdk 35 / JDK 17. 올릴 때는 `docs/upstream-lock.md`의 고정 표도 함께 고친다.

## 코드 규칙

- 상태 전이는 `SessionStateMachine`을 통해서만. 새 사건(event)을 추가하면 허용/거부 표와 테스트를 함께 추가한다.
- 좌표는 `NormalizedPoint`(0.0~1.0). 픽셀을 저장하지 않는다.
- 시간은 `Timing`(공통) + `TimingOverride`(개별, 선택). 기본값을 동작마다 복제하지 않는다.
- 결과는 `ResultStatus`. `UNVERIFIED`를 성공으로 바꾸지 않는다.
- `GlobalScope` 금지, `CancellationException` 삼키기 금지, Activity/View Context를 엔진·ViewModel에 넘기지 않는다.
- 새 문자열은 `strings.xml`에 넣는다. 화면에 보이는 문구는 한국어 기본.

## 접근성·권한

- 단일 `AccessibilityService`만 둔다. `canPerformGestures`, `canRetrieveWindowContent` 등은 실제로 쓰는 시점에 최소로 선언한다.
- 네트워크 권한·광고·추적 SDK를 추가하지 않는다.
- 비밀번호·OTP·보안 입력창은 읽지도 쓰지도 않는다. 로그에 원문 입력값을 남기지 않는다.

## 라이선스

- 외부 코드 복사 전 LICENSE 확인. 라이선스 불명 코드는 복제 금지.
- 이 저장소는 Apache-2.0. GPL 코드를 섞으면 GPL 의무가 생기므로, 필요하면 ADR을 먼저 쓴다.
- 의존성·모델 추가 시 `THIRD_PARTY_NOTICES.md`, `docs/upstream-lock.md` 갱신.

## 참고 문서

- `docs/adr-001-base-selection.md` — 왜 독자 구현인가
- `docs/architecture.md` — 모듈·상태 머신·확장 계획
- `docs/requirements-trace.md` — 요구사항 ID와 현재 상태
