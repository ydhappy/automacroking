# ADR-001 — 기반 선정: 독자 구현(Apache-2.0)

- 상태: **Accepted**
- 날짜: 2026-12-06 (S0)
- 결정자: 김유담 (저장소 소유자) · 작성: 개발 에이전트
- 관련 문서: [upstream-lock.md](upstream-lock.md), [architecture.md](architecture.md), [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md)

## 1. 맥락

요구사항은 비루팅 접근성 기반 오토매크로로, 좌표 반복·동작 녹화·재생·UI/이미지/OCR 인식·텍스트 작성·수정·조건 분기를 **하나의 실행 엔진**으로 통합하는 것이다. 지시서는 다음을 함께 요구한다.

- 단일 `AccessibilityService`, 단일 실행 세션, 단일 gesture dispatcher
- 광고·추적 SDK·계정 가입·네트워크 권한 금지
- 라이선스 확인 없는 코드 복제 금지, GPL 파생물 배포 시 GPL 의무 이행
- 예제·더미·미완성 기능을 릴리스에 포함하지 않음
- Android 11(API 30) 이상, Android 16·17 및 Galaxy S25 Edge 중점 검증

후보 9곳을 2026-12-06에 GitHub REST API로 조회하고, 라이선스·빌드 구성·실제 구현 범위를 파일 단위로 확인했다(상세 표: [upstream-lock.md](upstream-lock.md)).

## 2. 검토한 선택지

### A. Klick'r(Nain57/Smart-AutoClicker) 포크

**확인한 사실**
- GPL-3.0 (`LICENSE`, SPDX `GPL-3.0`), 최신 릴리스 4.1.2(2026-10-23), head `699bff8`.
- Gradle 9.5.1 / AGP 9.2.1 / Kotlin 2.4.21 / Java 21 / compileSdk 37 / minSdk 24 / NDK 28.2.13676358.
- OpenCV 4.12.0 + ncnn 20260113 기반 이미지·문자 인식, 번들 OCR 모델에 `korean` 포함.
- `SetText` 액션이 실제로 있다. `core/common/actions/.../TextExecutor.kt`가 `ACTION_SET_TEXT`로 쓰고, 실패하면 클립보드 붙여넣기로 대체하며, `validateInput`으로 결과를 확인한다.
- 3,823개 파일, 342개 `src/test` 파일 · 22개 `src/androidTest` 파일.
- 액션 시퀀스 "녹화" 기능은 확인되지 않았다. `GestureRecorder`는 스와이프 좌표를 그리는 UI이고, `DisplayRecorder`는 MediaProjection 기반 **화면 캡처**(이미지 인식용)다.
- 라이브러리 카탈로그에 AdMob·Firebase Crashlytics가 "PlayStore only"로 묶여 있다.

**장점**: 이미지 인식·텍스트 입력·오버레이·DB가 성숙. 테스트가 많다.
**단점**:
1. GPL-3.0 파생물이 되므로 배포 시 전체 대응 소스 공개·고지 의무가 따른다. 앱을 Apache-2.0으로 두거나 일부를 비공개로 두려는 계획과 충돌한다.
2. 요구사항과 무관한 무거운 스택(Hilt, Room, OpenCV, ncnn, NDK, AdMob/Firebase flavor)을 함께 떠안는다. "광고·추적 SDK 금지"를 지키려면 flavor를 뜯어내는 추가 작업이 필요하다.
3. Android 11 이상만 지원하면 되는데 minSdk 24 대응 코드·리소스가 남는다.
4. 원하는 실행 모델(조건 대기·텍스트 편집·변수)이 우리 요구와 같지 않아, 포크 후 대규모 개조가 예상된다.

### B. 다른 후보의 모듈 조합

- **RRNDev/auto-clicker**: GPL-3.0 + 브랜딩(이름·로고·스크린샷) 재사용 금지 조항. 실질 테스트는 예제 테스트뿐.
- **SpeedClicker**: MIT. 녹화·정규화 좌표(0–1)·다중 손가락 재생·단위 테스트(`RecordReplayRoundTripTest` 등)가 실제로 있다. 다만 Compose 단일 앱 구조이고 OCR/이미지 인식·텍스트 편집은 없다.
- **fblah/tapper, kiddos/AutoClicker, schrodinger-leb/TapMacro**: **라이선스 파일이 없다.** 기본 저작권(All rights reserved)이므로 코드를 복제할 수 없다.
- **notoriouzz/AutoClicky**: GPL-3.0이며, `core/**` 패키지가 `com.buzbuz.smartautoclicker...`로 Klick'r 구조를 그대로 이어받은 파생물이다. Klick'r와 같은 GPL 의무를 진다.

**장점**: MIT인 SpeedClicker의 녹화 로직을 참고·차용할 여지가 있다.
**단점**: 서로 다른 앱의 서비스·엔진·오버레이를 합치면 "단일 서비스·단일 엔진" 원칙이 깨지기 쉽고, 라이선스가 다른 코드가 섞여 고지·호환성 검증 부담이 커진다. 필요한 기능(텍스트 편집·OCR·조건 분기)은 어차피 직접 만들어야 한다.

### C. 독자 구현 (Apache-2.0)

공개 Android API(`AccessibilityService`, `dispatchGesture`, `ACTION_SET_TEXT`, `ACTION_SET_SELECTION`, MediaProjection)로 직접 구현한다. 후보 프로젝트는 **동작·구조의 참고 자료**로만 보고 코드는 복제하지 않는다.

**장점**
- 라이선스가 단순해진다. 배포물의 소스 공개 의무가 없고, 의존성도 최소로 유지된다.
- 요구사항에 맞는 모델(정규화 좌표, 공통/개별 시간, 상태 머신, `UNVERIFIED` 구분)을 처음부터 넣을 수 있다.
- 단일 서비스·단일 엔진 원칙을 구조로 강제할 수 있다.
- 광고·추적·과도한 프레임워크를 넣지 않는다.

**단점**
- 이미지 매칭·OCR·텍스트 편집을 직접 구현해야 하므로 S4·S5 일정이 길다.
- 성숙한 앱의 엣지 케이스(제스처 길이 제한, 회전, IME)를 스스로 검증해야 한다.

## 3. 결정

**C. 독자 구현을 채택한다.** 앱과 `core` 코드는 Apache-2.0으로 배포한다.

- 후보 저장소의 코드는 복제하지 않는다. 공개된 기능 설명과 Android 공식 API 문서만 근거로 삼는다.
- Klick'r에서 확인한 `ACTION_SET_TEXT` + 붙여넣기 대체 + 입력 검증 흐름은 **플랫폼 API 사용 방식**으로서 참고하되, 구현은 우리 코드로 새로 작성한다(동일 파일·함수 구조를 옮기지 않는다).
- 이미지 매칭이 필요해지는 S4에서 OpenCV(Apache-2.0)를 **의존성으로** 채택할 수 있다. 코드 차용이 아니라 라이브러리 사용이므로 Apache-2.0 고지만 유지하면 된다.
- 한글 OCR은 S4에서 ML Kit Text Recognition v2(온디바이스)와 대안(자체 모델)을 비교해 결정한다. ML Kit은 코드가 Apache-2.0 예제이지만 **SDK 자체는 Google 약관**을 따르므로, 오프라인 모델 번들·다운로드 동작을 확인한 뒤 별도 ADR로 확정한다.
- SpeedClicker(MIT)의 녹화 방식(정규화 좌표·터치 샘플링·제스처 분할)은 S3에서 **동작 참고**로만 쓰고, 코드를 복제할 경우 MIT 고지를 추가하고 단일 엔진에 흡수한다.

## 4. 결과

- S0에서 만든 골격은 상태 머신·시간 모델·결과 모델을 자체 코드로 갖는다(테스트 58개).
- 라이선스 의무: 우리 코드 Apache-2.0, 의존성 고지는 `THIRD_PARTY_NOTICES.md`. GPL 코드 없음.
- 일정 위험: S4·S5가 가장 무겁다. 이미지 인식은 OpenCV 의존성으로 완화할 수 있고, OCR은 라이브러리 선택으로 완화한다.
- 재검토 조건(아래 중 하나가 확인되면 새 ADR 작성):
  1. 자체 이미지 매칭이 목표 성능(검출 시간·오탐)에 못 미친다 → OpenCV 채택 ADR.
  2. 한글 OCR 정확도가 요구 수준에 못 미치거나 오프라인 번들이 불가능하다 → ML Kit 또는 자체 모델 ADR.
  3. 일정상 녹화·재생을 단기간에 완성해야 한다 → MIT 코드 차용 범위와 고지 방식 ADR.
  4. 배포 형태가 GPL 공개를 허용하기로 바뀐다 → Klick'r 포크 재검토(단, 그때도 광고·추적 SDK 제거가 선행 조건).
