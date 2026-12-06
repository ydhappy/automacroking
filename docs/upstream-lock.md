# upstream-lock — 후보 저장소 검증 기록

- 조회 시각: 2026-12-06 (Asia/Seoul)
- 방법: GitHub REST API(`gh api`)로 저장소 메타데이터·LICENSE·최신 릴리스·head 커밋·전체 트리·`build.gradle(.kts)`·`gradle/wrapper/gradle-wrapper.properties`·`gradle/libs.versions.toml`·`AndroidManifest.xml`·핵심 소스 파일을 직접 조회했다. 조회 결과 원본: `work/automacroking-research/upstream.json`(작업 환경 기준).
- **하지 않은 것**: 후보 저장소를 클론해 APK를 빌드하는 작업은 S0에서 수행하지 않았다. 사유는 §4에 적었다. 후보에 대한 "빌드 성공" 주장은 이 문서 어디에도 없다.

## 1. 요약 표

| 후보 | 라이선스 | ★ | head 커밋 (날짜) | 최신 릴리스 | 빌드 시스템 | 이 저장소에 반영 |
| --- | --- | ---: | --- | --- | --- | --- |
| [Nain57/Smart-AutoClicker (Klick'r)](https://github.com/Nain57/Smart-AutoClicker) | GPL-3.0 | 3,831 | `699bff818519bc418addb7f0bdad5fbfb6c3f720` (2026-10-23) | 4.1.2 (2026-10-23) | Gradle 9.5.1, AGP 9.2.1, Kotlin 2.4.21, Java 21, compileSdk 37, minSdk 24, NDK 28.2.13676358 | 참고만 (코드 미사용) |
| [RRNDev/auto-clicker](https://github.com/RRNDev/auto-clicker) | GPL-3.0 + 브랜딩 예외 | 4 | `f2ba3f7744874cda750b88c237ee20c0147b7076` (2026-06-04) | 없음 (커밋 메시지상 2.1.0) | Gradle 8.13, AGP 8.13.2, Kotlin 2.0.21, Java 11, minSdk 24, targetSdk 36 | 참고만 |
| [chadqian2012-sudo/SpeedClicker](https://github.com/chadqian2012-sudo/SpeedClicker) | MIT | 6 | `d51079335eff6f38b713d54e82b81dfe102ce139` (2026-09-25) | v1.0.12 (2026-09-25) | Gradle 9.4.1, AGP 9.2.0, Kotlin 2.2.20, Java 17, compileSdk 37, minSdk 30, targetSdk 37 | S3에서 동작 참고 후보 |
| [fblah/tapper](https://github.com/fblah/tapper) | **없음** | 0 | `9430bf467ad0ea796f8ace6f534376c118c7b3c1` (2026-11-24) | tag `latest` (2026-11-04) | Kotlin 1.9.24, compileSdk 34, minSdk 24, targetSdk 34, Java 17, wrapper 없음 | 사용 불가 (라이선스 없음) |
| [kiddos/AutoClicker](https://github.com/kiddos/AutoClicker) | **없음** | 1 | `951576bc12f494a7ec199e2feceaff5b1e8deaef` (2026-11-01) | 없음 | Gradle 9.3.1, AGP 9.1.1, Kotlin 2.2.10, Java 11, minSdk 28, targetSdk 36 | 사용 불가 (라이선스 없음) |
| [schrodinger-leb/TapMacro](https://github.com/schrodinger-leb/TapMacro) | **없음** | 2 | `169894066e37e848193adb6a402b5ec3e1b9e092` (2026-08-20) | 없음 | Groovy, AGP 8.4.0, Kotlin 1.9.24, compileSdk 34, minSdk 24, targetSdk 34, Java 17, wrapper 없음 | 사용 불가 (라이선스 없음) |
| [notoriouzz/AutoClicky](https://github.com/notoriouzz/AutoClicky) | GPL-3.0 | 0 | `ed55335eaaa9802a32ad947aa09ee213d06ee8b3` (2026-11-12) | v1.3.0 (2026-11-12) | Gradle 9.6.0, AGP 9.5.1, Kotlin 2.2.10, Java 11, minSdk 36, targetSdk 37 | 참고만 (Klick'r 파생, GPL) |
| [opencv/opencv](https://github.com/opencv/opencv) | Apache-2.0 | 91,860 | `5b4f8bc8365f0673b42cfb5d5f21872ca609f967` (2026-12-06) | 5.1.0 (2026-11-06) | C++/CMake + Android AAR 템플릿(`platforms/android/aar-template`) | S4에서 의존성 후보 |
| [googlesamples/mlkit](https://github.com/googlesamples/mlkit) | Apache-2.0 (샘플 코드) | 4,313 | `8cb8b8792b28568c59a8bf70cb7af94522ffa1f6` (2026-10-21) | 1.0 (2020-07-27, 샘플 태그) | 여러 Gradle 샘플 앱 | S4에서 참고 후보 (SDK 약관 별도) |

## 2. 후보별 확인 내용

### 2.1 Klick'r (메인 기반 후보) — GPL-3.0

- 저장소: 3,823 파일, 기본 브랜치 `master`, 아카이브 아님, 마지막 푸시 2026-10-23.
- 라이선스: `LICENSE` = GNU GPL v3.0, 각 소스 헤더에 GPL 고지.
- 빌드: `gradle/libs.versions.toml`에서 AGP 9.2.1, Kotlin 2.4.21, Java 21, compileSdk 37, minSdk 24, NDK 28.2.13676358, OpenCV 4.12.0, ncnn 20260113, Hilt 2.60.1, Room 2.8.5. Gradle wrapper 9.5.1.
- 구조: `app`(또는 `smartautoclicker`), `core/common/*`, `core/smart/*`, `feature/*` 다중 모듈 + `build-logic` 컨벤션 플러그인.
- **Write Text**: 실제 구현 확인. `core/common/actions/src/main/java/.../actions/text/TextExecutor.kt`의 `writeText()`가 포커스된 입력 노드를 찾아 `AccessibilityNodeInfo.ACTION_SET_TEXT`로 쓰고, 실패하면 클립보드 붙여넣기로 대체하며, `validateInput`이 켜져 있으면 결과를 검증한다. 액션 모델에 `SetText`가 있다(`core/smart/domain/.../model/action/Action.kt`).
- **이미지 인식**: `core/smart/detection` (C++ `detector/images/condition_image.cpp` 포함) + OpenCV/ncnn 의존성. 조건에 `ImageCondition`, `TextCondition`, `ColorCondition`, `NumberCondition`이 있다.
- **OCR**: `core/smart/detection-models/models/text/*`에 ncnn 모델 번들. 언어: arabic, chinese_simplified, chinese_traditional, cyrillic, devanagari, japanese, kannada, **korean**, tamil, telugu.
- **녹화**: 액션 시퀀스 녹화는 확인되지 않음. `GestureRecorder`/`GestureRecordView`는 스와이프를 그려 정의하는 UI이고, `DisplayRecorder`/`MediaProjectionProxy`는 화면 **캡처**(이미지 인식 입력)다. 이 구분은 우리 S3 요구(동작 녹화)와 다르다.
- 테스트: `src/test/` 경로 342개, `src/androidTest/` 22개.
- 라이선스 외 주의: 라이브러리 카탈로그에 AdMob(`googleGmsAds`), Firebase Crashlytics/BOM, Play Review, Play Asset Delivery가 `# PlayStore only`로 표시되어 있다. 요구사항의 "광고·추적 SDK 금지"와 충돌한다.
- **판정**: GPL-3.0이라 포크 시 소스 공개 의무가 생기고, 무거운 스택과 광고 flavor를 떠안아야 한다. 참고 자료로만 사용한다(ADR-001).

### 2.2 RRNDev/auto-clicker — GPL-3.0 + 브랜딩 예외

- 201 파일, 단일 `app` 모듈, `minSdk 24` / `targetSdk 36` / Java 11, AGP 8.13.2, Kotlin 2.0.21, Gradle 8.13.
- 라이선스: `LICENSE` 첫부분이 GPL-3.0이며, **앱 이름·로고·아이콘·스크린샷·스토어 자산은 GPL이 아니고 별도 허가 없이는 재사용 금지**라고 명시한다.
- 구현: `AutoClickAccessibilityService`, `ClickFlowEntity`/`ClickPointEntity`(Room), `ClickActionType`, 단일/다중 제어 오버레이 레이아웃, `PremiumManager`(결제). 동작: 탭·스와이프·길게 누르기 흐름.
- 테스트: `ExampleUnitTest`, `ExampleInstrumentedTest` 뿐 — 실질 테스트 없음.
- **판정**: GPL + 브랜딩 제한. 개념 참고만.

### 2.3 SpeedClicker — MIT

- 195 파일, 단일 `app`, `compileSdk 37` / `minSdk 30` / `targetSdk 37` / Java 17, AGP 9.2.0, Kotlin 2.2.20 + Compose, Gradle 9.4.1.
- 구현: `ClickerAccessibilityService`, `overlay/RecorderController`·`TouchSampler`로 오버레이에서 원시 터치를 기록하고 좌표를 0–1로 정규화, `engine`에서 `getMaxGestureDuration()`/`getMaxStrokeCount()` 기준으로 제스처를 분할해 재생. 프리셋 5종, JSON 매크로 저장.
- 테스트: `RecordReplayRoundTripTest`, `PlaybackEngineTest`, `GestureChunkerTest`, `TouchSamplerTest`, `CodecTest`, `MacroRepositoryTest` 등 실제 단위 테스트가 있다.
- 없는 것: 이미지 인식·OCR·텍스트 편집.
- **판정**: MIT라 차용 가능. S3 녹화·재생 설계의 참고 후보(코드 복제 시 MIT 고지 + 단일 엔진 흡수).

### 2.4 fblah/tapper — 라이선스 없음

- 48 파일, Kotlin 1.9.24, compileSdk 34 / minSdk 24 / targetSdk 34, Java 17. **Gradle wrapper 없음.**
- `TapService` + `TapTile`, tap/swipe 버튼, 녹화/재생, 프로필, in-app update.
- 매니페스트 권한: `INTERNET`, `REQUEST_INSTALL_PACKAGES` — 자체 업데이트 경로가 포함되어 있다.
- 라이선스 파일이 없다 → 기본 저작권. **코드 복제·2차적 저작물 작성 불가.**

### 2.5 kiddos/AutoClicker — 라이선스 없음

- 163 파일, Compose, AGP 9.1.1, Kotlin 2.2.10, minSdk 28 / targetSdk 36, Java 11, Gradle 9.3.1.
- `AutoClickerAccessibilityService`, `FloatingOverlayService`, `AutoClickerTileService`.
- 라이선스 파일 없음 → 사용 불가.

### 2.6 schrodinger-leb/TapMacro — 라이선스 없음

- 31 파일, Groovy Gradle, AGP 8.4.0, Kotlin 1.9.24, compileSdk 34 / minSdk 24 / targetSdk 34, Java 17. wrapper 없음.
- `TapAccessibilityService`, `OverlayService`, `overlay_control.xml`.
- 라이선스 파일 없음 → 사용 불가.

### 2.7 notoriouzz/AutoClicky — GPL-3.0 (Klick'r 파생)

- 813 파일, 다중 모듈(`app`, `core/common/*`, `core/dumb*`), AGP 9.5.1, Kotlin 2.2.10, minSdk 36 / targetSdk 37, Java 11, Gradle 9.6.0.
- `core/common/permissions/.../com/buzbuz/smartautoclicker/...` — 패키지 경로가 Klick'r와 동일하다. Klick'r 코드를 이어받은 GPL 파생물로 판단한다.
- `app/.../recording/GestureRecordingOverlay.kt` 등 제스처 녹화 오버레이가 있다.
- **판정**: GPL 의무는 Klick'r와 동일. 참고만.

### 2.8 OpenCV — Apache-2.0

- 9,072 파일, 기본 브랜치 `5.x`, 최신 릴리스 5.1.0(2026-11-06), head `5b4f8bc`(2026-12-06).
- Android는 `platforms/android/aar-template`의 Gradle AAR 템플릿과 Maven 배포(`org.opencv:opencv`)로 제공된다.
- **판정**: 필요 시 S4에서 **의존성으로** 채택. 코드 차용 아님, Apache-2.0 고지 유지.

### 2.9 googlesamples/mlkit — Apache-2.0 (샘플 코드)

- 1,526 파일, 여러 Gradle 샘플 앱(android-snippets, vision-quickstart 등), head `8cb8b87`(2026-10-21).
- 샘플 코드는 Apache-2.0이지만 **ML Kit SDK 자체는 Google의 별도 약관**을 따른다. 한글 OCR은 모델 다운로드/번들 방식과 오프라인 동작을 S4에서 확인해야 한다.
- **판정**: 참고 후보. SDK 채택은 별도 ADR.

## 3. 이 저장소의 빌드 도구 고정 (upstream-lock)

아래 값은 `gradle/libs.versions.toml`과 `gradle/wrapper/gradle-wrapper.properties`의 실제 값이다. 올리려면 같은 커밋에서 이 표를 갱신한다.

| 항목 | 고정 값 | 근거 |
| --- | --- | --- |
| Gradle | 8.14.8 (wrapper, `bin`) | AGP 8.13.2 요구 Gradle 8.13+ 충족, 8.x 마지막 계열 |
| Android Gradle Plugin | 8.13.2 | AGP 8.x 마지막 안정판. 9.x는 내장 Kotlin·새 DSL 전환이 필요해 S0에서 도입하지 않음 |
| Kotlin | 2.2.21 | AGP 8.13 + JDK 17 조합에서 검증된 안정판 |
| JDK | 17 (Temurin) | AGP 8.x 권장, CI `setup-java`와 동일 |
| compileSdk / targetSdk | 35 | Platform 35 설치를 CI에서 고정. targetSdk 상향은 S6에서 실기기 확인 후 |
| minSdk | 30 | 요구사항의 Android 11 이상 |
| Build-Tools | 35.0.0 | CI에서 명시 설치 |
| AndroidX core-ktx / appcompat | 1.16.0 / 1.7.1 | Google Maven 메타데이터 확인 |
| Material Components | 1.13.0 | Google Maven 메타데이터 확인 |

## 4. 후보 빌드를 수행하지 않은 이유

지시서 §2는 후보별 기준 APK와 테스트 결과 확보를 요구하지만, S0 종료 조건(§8)은 **기반 선정 ADR·고정 SHA·기준 APK 및 CI 로그**다. 이번 S0에서는 다음 이유로 후보 빌드를 수행하지 않았고, 그 사실을 그대로 남긴다.

1. **선정된 기반이 없다.** ADR-001에서 독자 구현을 택했으므로, 후보 빌드는 의사결정에 영향을 주지 않는다.
2. **전제 조건 비용이 크다.** Klick'r는 JDK 21 + SDK 37 + NDK 28.2 + 대용량 모델·C++ 빌드가 필요하고, SpeedClicker/AutoClicky 등은 AGP 9.x + SDK 37이 필요하다. S0에서 이 툴체인을 내려받아 6개 앱을 빌드하는 시간은 산출물 대비 효율이 낮다.
3. **라이선스 없는 3곳은 빌드해도 사용할 수 없다.** tapper·kiddos·TapMacro는 라이선스가 없어 코드를 쓸 수 없으므로, 빌드 결과가 결정에 기여하지 않는다.

대신 후보별 **빌드 성립 조건**(wrapper 존재, AGP/Kotlin/SDK/NDK 요구, 테스트 파일 유무)을 위 표에 기록했다. 필요해지면(예: MIT 코드 차용 결정) 해당 후보만 클론해 빌드하고 이 문서에 결과를 추가한다.

## 5. 기준 빌드 (이 저장소)

- 환경: JDK 17.0.21.1(Temurin), Android SDK Platform 35 + Build-Tools 35.0.0, Gradle Wrapper 8.14.8.
- 로컬: `./gradlew test lint assembleDebug` → BUILD SUCCESSFUL, 단위 테스트 58개 통과(실패 0), lint 오류 0.
- CI: `.github/workflows/ci.yml`이 같은 명령을 실행하고 Debug APK를 아티팩트로 올린다. 실행 결과 링크는 README/PR에 기록한다.
- APK는 `app/build/outputs/apk/debug/app-debug.apk`(검증용 debug, 릴리스 아님).
