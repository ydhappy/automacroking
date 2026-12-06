# THIRD_PARTY_NOTICES

이 저장소는 **Apache License 2.0**(`LICENSE`)으로 배포된다. 아래는 빌드에 포함되는 제3자 구성 요소와, 참고만 하고 코드를 포함하지 않은 프로젝트를 구분해 적은 것이다.

## 1. 런타임 의존성 (앱에 포함)

| 구성 요소 | 버전 | 라이선스 | 출처 |
| --- | --- | --- | --- |
| AndroidX Core KTX | 1.16.0 | Apache-2.0 | Google Maven (`androidx.core:core-ktx`) |
| AndroidX AppCompat | 1.7.1 | Apache-2.0 | Google Maven (`androidx.appcompat:appcompat`) |
| Material Components for Android | 1.13.0 | Apache-2.0 | Google Maven (`com.google.android.material:material`) |
| Kotlin Standard Library | 2.2.21 (Kotlin 플러그인) | Apache-2.0 | Maven Central (`org.jetbrains.kotlin:kotlin-stdlib`) |
| AndroidX 전이 의존성 | 위 라이브러리가 끌어오는 범위 | Apache-2.0 | Google Maven |

라이선스 표기는 각 아티팩트의 Maven POM `<licenses>`를 확인한 값이다(2026-12-06).

## 2. 개발·테스트 의존성 (앱에 포함되지 않음)

| 구성 요소 | 버전 | 라이선스 | 비고 |
| --- | --- | --- | --- |
| JUnit 4 | 4.13.2 | Eclipse Public License 1.0 | 단위 테스트 전용 |
| Android Gradle Plugin | 8.13.2 | Apache-2.0 | 빌드 도구 |
| Gradle | 8.14.8 | Apache-2.0 | 빌드 도구(wrapper) |

## 3. 참고만 하고 코드를 포함하지 않은 프로젝트

아래 프로젝트는 기능·구조를 조사했지만 **소스 코드를 복제하거나 2차적 저작물을 만들지 않았다.** 자세한 근거는 `docs/adr-001-base-selection.md`, 검증 기록은 `docs/upstream-lock.md`.

| 프로젝트 | 라이선스 | 이 저장소에서의 사용 |
| --- | --- | --- |
| Nain57/Smart-AutoClicker (Klick'r) | GPL-3.0 | 동작·플랫폼 API 사용 방식 참고. 코드 미포함 |
| RRNDev/auto-clicker | GPL-3.0 (+ 브랜딩 예외) | 참고. 코드 미포함 |
| chadqian2012-sudo/SpeedClicker | MIT | S3에서 동작 참고 후보. 현재 코드 미포함 |
| fblah/tapper | 라이선스 없음 | 조사만. 코드 사용 불가·미사용 |
| kiddos/AutoClicker | 라이선스 없음 | 조사만. 코드 사용 불가·미사용 |
| schrodinger-leb/TapMacro | 라이선스 없음 | 조사만. 코드 사용 불가·미사용 |
| notoriouzz/AutoClicky | GPL-3.0 | 조사만. 코드 미포함 |
| opencv/opencv | Apache-2.0 | S4 의존성 후보. 현재 미포함 |
| googlesamples/mlkit | Apache-2.0 (샘플 코드) | S4 참고 후보. 현재 미포함 |

## 4. 자산

- 앱 아이콘은 이 저장소에서 만든 벡터 드로어블이다. 외부 아이콘 세트나 이미지를 쓰지 않는다.
- 서체는 Android 시스템 기본을 사용한다. 별도 폰트 파일을 포함하지 않는다.

## 5. 의존성을 추가할 때

1. LICENSE를 직접 확인하고 위 표에 추가한다.
2. GPL·AGPL·SSPL 등 카피레프트가 있으면 배포 형태에 미치는 영향을 ADR로 먼저 검토한다.
3. 모델 파일·폰트·데이터셋은 코드 라이선스와 별개인 경우가 많다. 별도 항목으로 적는다.
4. `docs/upstream-lock.md`의 고정 표도 같은 커밋에서 갱신한다.
