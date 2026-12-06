# CI·릴리스

## 1. Android CI (`.github/workflows/ci.yml`)

- 트리거: `main` push, 모든 pull request, 수동 실행(`workflow_dispatch`).
- 권한: `contents: read`만. 동시 실행은 같은 ref에서 취소(`concurrency`).
- 실행 순서:
  1. 체크아웃
  2. JDK 17(Temurin) 설치
  3. Gradle 설정(`gradle/actions/setup-gradle`)
  4. SDK 패키지 고정 설치: `platforms;android-35`, `build-tools;35.0.0`, `platform-tools`
  5. 진단: `java -version`, `./gradlew --version`, `./gradlew projects`
  6. **`./gradlew test lint assembleDebug --stacktrace`**
  7. Debug APK 아티팩트 업로드(없으면 실패)
  8. 테스트·lint 리포트 업로드(항상)

### 고정한 Actions (커밋 SHA)

| Action | 버전 | 커밋 SHA |
| --- | --- | --- |
| `actions/checkout` | v5 | `fbc6f3992d24b796d5a048ff273f7fcc4a7b6c09` |
| `actions/setup-java` | v5 | `b6effb05e454b25005698d916606bdc6ffcbf961` |
| `gradle/actions/setup-gradle` | v5 | `0723195856401067f7a2779048b490ace7a47d7c` |
| `actions/upload-artifact` | v5 | `330a01c490aca151604b8cf639adc76d48f6c5d4` |
| `actions/download-artifact` | v5 | `634f93cb2916e3fdff6788551b99b062d0335ce0` |

태그가 아니라 SHA를 쓰는 이유: 태그는 이동할 수 있어, 같은 워크플로가 어제와 다른 코드를 실행할 수 있다. 올릴 때는 공식 릴리스 노트를 확인하고 SHA를 교체한다.

### `vars.JAVA_VERSION`을 쓰지 않는 이유

지시서의 CI 초안은 `java-version: ${{ vars.JAVA_VERSION }}`을 전제한다. 저장소 변수를 만들려면 관리자 권한이 필요하고, 변수가 비어 있으면 워크플로가 조용히 실패한다. S0에서는 **JDK 17을 워크플로에 직접 고정**했다. 저장소 변수로 운영하려면 `Settings → Secrets and variables → Actions → Variables`에 `JAVA_VERSION=17`을 만든 뒤 `${{ vars.JAVA_VERSION }}`으로 바꾸고, 이 문서를 갱신한다.

### SDK 라이선스

GitHub 호스팅 러너는 Android SDK 라이선스가 미리 수락된 상태로 제공된다. 그래서 워크플로에서 `sdkmanager --licenses`를 따로 실행하지 않는다. `yes | sdkmanager --licenses` 형태는 `set -o pipefail`에서 `yes`가 SIGPIPE로 끝나며 exit 1이 되는 일이 있어(2026-12-06 첫 CI 실행에서 확인) 쓰지 않는다. 다른 러너를 쓸 때는 라이선스 수락을 별도 단계로 명시하고, 그 단계의 실패를 숨기지 않는다.

### 아티팩트

| 이름 | 내용 | 보존 |
| --- | --- | --- |
| `android-debug-<sha>` | `**/build/outputs/apk/**/debug/*.apk` | 14일 |
| `test-and-lint-reports` | `**/build/reports/**`, `**/build/test-results/**` | 14일 |

## 2. CI가 하지 않는 것

- **계측·에뮬레이터 테스트**: 아직 없다. S1에서 `connectedDebugAndroidTest` job을 별도로 추가한다.
- **실기기 검증**: 불가능하다. CI green은 빌드·단위 테스트·lint 통과일 뿐이며, 접근성·오버레이·IME 동작을 보증하지 않는다.
- **릴리스 서명 검증**: 릴리스 워크플로에서만 한다.

## 3. 릴리스 (`release.yml`)

수동 실행(`workflow_dispatch`)이며 `vX.Y.Z` 입력을 받는다. 동작:

1. 태그 형식 검증 → 태그가 체크아웃 커밋과 일치하는지 확인
2. JDK·SDK 설치
3. **서명 시크릿 4종 존재 확인**(없으면 즉시 실패, 조용히 unsigned로 넘어가지 않음)
4. 키스토어를 `$RUNNER_TEMP`에 복원
5. `test lint` 실행
6. `assembleRelease` + AGP 주입 서명(`-Pandroid.injected.signing.*`)
7. `apksigner verify --verbose --print-certs`, `sha256sum`
8. 임시 키스토어 삭제(`if: always()`)
9. `publish` job(권한 `contents: write`)이 아티팩트를 내려받아 GitHub Release 생성

### 필요한 시크릿 (사용자가 직접 등록)

| 이름 | 값 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 키스토어 파일의 base64 |
| `ANDROID_KEYSTORE_PASSWORD` | 키스토어 비밀번호 |
| `ANDROID_KEY_ALIAS` | 키 별칭 |
| `ANDROID_KEY_PASSWORD` | 키 비밀번호 |

**서명 키 생성·백업은 저장소 소유자의 결정과 책임이다.** 이 저장소와 에이전트는 키를 만들거나 보관하지 않는다. 키를 잃으면 같은 applicationId로 업데이트를 배포할 수 없다. GitHub Environment Secrets 등록을 권장한다.

### 릴리스 전 확인

- `versionCode`를 올렸는가(같은 키로 업데이트 설치가 되는지 확인)
- 릴리스 노트에 지원 범위·알려진 제약·대응 소스·라이선스 안내를 넣었는가
- debug와 release 서명이 다르다는 점을 사용자에게 안내했는가

## 4. 실패했을 때

- 같은 실패를 반복하기 전에 로그에서 원인을 확인한다(`gh run view <id> --log-failed`).
- 테스트 삭제, `|| true`, lint 무력화로 통과시키지 않는다.
- SDK 다운로드 실패는 대개 패키지 이름·라이선스 문제다. `sdkmanager --list`로 존재하는 패키지를 확인한다.

## 5. 운영 메모

- **워크플로 파일 커밋 권한**: 이 저장소에 연결된 GitHub App 토큰에는 `workflows` 권한이 없어, 워크플로 파일이 포함된 `git push`가 `refusing to allow a GitHub App to create or update workflow ... without 'workflows' permission`으로 거부된다(2026-12-06 확인). 그래서 워크플로 파일은 GitHub 웹 UI에서 올렸고, 이후 로컬에서 `git pull`로 맞췄다. 워크플로를 바꿀 때도 같은 방법을 쓰거나, 저장소 소유자가 Pickle GitHub App 설치에 Workflows 권한을 추가해야 한다.
- **실행 이력**: 2026-12-06 첫 두 CI 실행은 `yes | sdkmanager --licenses`가 `pipefail`에서 SIGPIPE로 끝나 실패했다. 해당 줄을 제거한 뒤 성공했다(run 47626645748). 실패 원인을 지우지 않고 여기에 남긴다.
- **Node.js 20 경고**: `actions/upload-artifact@v5`가 아직 Node 20 대상이라 경고가 난다. 동작에는 영향이 없다. 상위 버전이 안정화되면 SHA와 함께 올린다.
- **브랜치 보호**: 아직 설정하지 않았다. CI를 필수 상태 검사로 걸려면 저장소 Settings에서 설정해야 한다.
