# automacroking

비루팅 Android 오토매크로. 접근성 서비스를 기반으로 **좌표 반복, 동작 녹화·재생, UI/이미지/OCR 인식, 텍스트 작성·수정, 조건 분기**를 하나의 실행 엔진으로 통합하는 것을 목표로 한다.

> 이 저장소는 **S0(기반 검증) 단계**다. 매크로 실행·녹화·인식·텍스트 편집 기능은 아직 구현되지 않았고, 다음 단계(S1)부터 실제 엔진과 함께 들어간다. 동작하지 않는 예제 화면이나 더미 버튼은 두지 않는다.

## 현재 상태

| 항목 | 상태 | 근거 |
| --- | --- | --- |
| 저장소·공개 범위 | 완료 | `ydhappy/automacroking` (Public) |
| 기반 선정 ADR | 완료 | [docs/adr-001-base-selection.md](docs/adr-001-base-selection.md) |
| 오픈소스 고정 목록 | 완료 | [docs/upstream-lock.md](docs/upstream-lock.md) |
| 기준 빌드 (test·lint·assembleDebug) | 완료 | 로컬 JDK 17 + Android SDK 35, 단위 테스트 58개 통과 |
| CI green + Debug APK 아티팩트 | 완료 | [Android CI #1 성공 (2c9e0d0)](https://github.com/ydhappy/automacroking/actions/runs/47626645748) · 아티팩트 `android-debug-2c9e0d0…` (5.0 MB) |
| 매크로 기능 (P0/P1) | 미구현 | [docs/requirements-trace.md](docs/requirements-trace.md) |
| 실기기 검증 | 미수행 | CI 러너만으로 실기기 검증을 대체하지 않는다 |

## 검증 기록

| 날짜 | 대상 | 결과 |
| --- | --- | --- |
| 2026-12-06 | 로컬 `./gradlew test lint assembleDebug` (JDK 17.0.21.1, SDK 35) | BUILD SUCCESSFUL · 단위 테스트 58개(실패 0) · lint 오류 0, 경고 10 |
| 2026-12-06 | GitHub Actions [run 47626645748](https://github.com/ydhappy/automacroking/actions/runs/47626645748) (`main` @ `2c9e0d0`) | success · Debug APK 아티팩트 `android-debug-2c9e0d0…`(5,050,463 bytes) · 리포트 아티팩트 |

실기기 설치는 아직 검증하지 않았다. debug APK는 검증용이며 릴리스가 아니다.

## 요구 환경

- JDK 17 (Temurin 검증)
- Android SDK Platform 35, Build-Tools 35.0.0
- Gradle은 저장소의 Wrapper(8.14.8)를 사용한다. 로컬에 Gradle을 설치할 필요가 없다.

## 빌드·테스트

```bash
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew test lint assembleDebug
```

- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- 테스트 리포트: `core/build/reports/tests/`
- Lint 리포트: `app/build/reports/lint-results-debug.html`

## 구조

```text
app/                     앱 모듈 (진입 화면, 향후 플로팅 제어바·편집 UI)
core/                    실행 엔진·도메인 (Android 라이브러리, 단위 테스트 대상)
  model/                 Action·Timing·좌표 등 저장·검증 모델
  engine/                세션 상태 머신, 실행 결과 모델
docs/                    ADR, 아키텍처, 권한, 사용법, CI, 추적표
.github/                 Copilot 지침, 이슈/PR 템플릿, CI·릴리스 워크플로
```

모듈을 세분화하는 기준과 확장 계획은 [docs/architecture.md](docs/architecture.md)에 있다. 접근성 서비스·오버레이·캡처는 S1에서 **단일 서비스·단일 실행 엔진** 원칙에 맞춰 `core`에 추가한다.

## 문서

- [AGENTS.md](AGENTS.md) — 작업 원칙, 빌드·테스트 명령, 금지 사항
- [docs/adr-001-base-selection.md](docs/adr-001-base-selection.md) — 기반 선정 결정과 근거
- [docs/upstream-lock.md](docs/upstream-lock.md) — 후보 저장소 검증 결과, 고정 버전
- [docs/architecture.md](docs/architecture.md) — 모듈·상태 머신·확장 계획
- [docs/permissions.md](docs/permissions.md) — 권한 모델과 안전 경계
- [docs/usage.md](docs/usage.md) — 빌드·설치·현재 화면
- [docs/ci.md](docs/ci.md) — CI·릴리스·서명 절차
- [docs/requirements-trace.md](docs/requirements-trace.md) — 요구사항 추적표

## 라이선스

이 저장소의 코드는 **Apache License 2.0**([LICENSE](LICENSE))이다. GPL 기반 프로젝트의 코드를 복제·차용하지 않았으며, 참고한 프로젝트와 라이선스는 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)에 정리했다. 앱 이름·아이콘·문구는 이 프로젝트에서 독자적으로 만들었다.

## 로드맵

| 단계 | 내용 | 상태 |
| --- | --- | --- |
| S0 | 저장소·라이선스·기준 빌드·CI | 완료 |
| S1 | 단일 접근성 서비스, 플로팅 제어바, 좌표 실행 | 미착수 |
| S2 | 시간 엔진·저장·타임라인 | 미착수 |
| S3 | 녹화·재생 | 미착수 |
| S4 | UI·이미지·OCR 인식 | 미착수 |
| S5 | 텍스트 편집·변수·앱 전환 | 미착수 |
| S6 | 통합 안정화(취소·권한·메모리·배터리) | 미착수 |
| S7 | 서명 릴리스 | 미착수 |
