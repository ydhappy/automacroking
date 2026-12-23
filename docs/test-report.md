# AutoMacroKing S0~S7 요구사항 추적표 및 검증 보고

- 기준 버전: `0.6.16` (`versionCode 25`)
- 저장소: `ydhappy/automacroking`

## 단계별 구현 현황

| 단계 | 내용 | 상태 | 근거 |
|---|---|---|---|
| S0 | 독자 Apache-2.0 멀티모듈(`:app`, `:core`), ADR, CI | 완료 | `docs/adr-001-base-selection.md`, `.github/workflows/ci.yml` |
| S1 | 단일 `AutoMacroAccessibilityService`, `TYPE_ACCESSIBILITY_OVERLAY`, 회전 대응, 2단계 권한 안내 | 완료 | `AutoMacroAccessibilityService.kt`, `MainActivity.kt` |
| S2 | `MacroScriptCodec`, `repeatCount`(1/5/∞), 일시정지/재개, 2단 컴팩트 바, 마커 롱프레스 수정 | 완료 | `MacroScript.kt`, `GestureDispatcher.kt` |
| S3 | `+탭`, `+스와이프`, `+대기`, 드래그 마커, 스텝 목록 편집 | 완료 | `AutoMacroAccessibilityService.kt` |
| S4 | 다중 키워드 `+글자` 인식(`ScreenTextMatcher`: `,`/`|`/줄바꿈) + 오프라인 ML Kit 한글 OCR 대체 | 완료 | `ScreenCondition.kt`, `PixelOcrHelper.kt`, `accessibility_service_config.xml` |
| S5 | 텍스트 자동 작성·수정(`SET_TEXT`: 전체작성/추가/찾아바꾸기/삭제 + `{count}`/`{date}`/`{time}`), 다중 매크로 프로필, JSON 백업/복원, 실행 로그 | 완료 | `TextTransform.kt`, `MacroLibraryCodec`, `MainActivity.kt` |
| S6/S7 | `:core` 단위 테스트, Lint, R8 축소 및 서명 APK(`automacrokingbro`) 빌드 | CI/릴리스 검증 (실기기는 사용자 확인) | `.github/workflows/ci.yml`, `.github/workflows/release.yml` |

## v0.6.16 정밀분석·개선 요약 (2026-12-23)

### High (수정 완료)

1. **오프라인 OCR이 동작하지 차단하던 설정 누락** — `accessibility_service_config.xml`에 `android:canTakeScreenshot="true"`가 없어 `AccessibilityService.takeScreenshot()` 호출이 시스템에서 거부된다(API 30+ 필수 capability). OCR 픽셀 인식(`FIND_TAP` 대체, `WAIT_FOR_TEXT` OCR, 녹화 OCR)이 전부 실패하던 문제.
2. **손상·임의 편집된 JSON에서 앱 크래시** — `MacroScriptCodec.deserialize`/`PointStore.deserialize`가 정규식 숫자 변환(`toInt()`, `toFloat()`)과 모델 생성자 예외를 그대로 던져 백업 붙여넣기·저장 데이터 로드 중 앱이 죽을 수 있었다. `MiniJson` 파서로 교체하고 잘못된 스텝만 건너뛰게 했다.
3. **아주 긴 텍스트에서 정규식 StackOverflowError** — 문자열 필드 정규식 `(?:[^"\\]|\\.)*`이 큰 `SET_TEXT` 원문(수백 KB)에서 스택 오버플로를 냈다. 정규식 대신 비재귀적 한 번 훑기 파서로 대체.
4. **가장자리(1px 이하) 좌표 스텝 소실** — `Float.toString`이 0.001 미만에서 지수 표기(`9.259259E-4`)를 쓰고 파서 정규식 `[0-9.]+`이 이를 못 읽어 스텝이 통째로 사라졌다. 고정 소수(%.5f/%.4f) 직렬화 + 지수 표기 허용으로 수정.
5. **비밀번호 입력창 포커스 중 다른 입력창에 텍스트 쓰기** — `SET_TEXT`가 포커스된 비밀번호 창을 건너뛰고 화면의 다른 편집창을 찾아 쓰던 경로를 차단(`FOCUS_INPUT`이 `isPassword`이면 즉시 `FAILED`).
6. **긴급 중지/일시정지가 UI·녹화 관련 예약을 모두 삭제** — `mainHandler.removeCallbacksAndMessages(null)`이 녹화 캡처 레이어 복구 예약·마커 롱프레스까지 지워, 녹화 중 긴급 중지 시 캡처 레이어가 `GONE`/터치불가 상태로 남았다. 실행 예약 전용 `runnerHandler`로 분리하고 중지 시 레이어 복구를 보장.
7. **실행 중 회전 시 좌표** — 실행 중 화면이 회전해도 시작 시점 경계만 써서 잘못된 좌표를 눌렀고, 회전으로 마커를 다시 그리면 실행 중인데 마커가 터치 가능해졌다. 스텝마다 최신 경계를 읽는 `boundsProvider`와 마커 터치 잠금 재적용 추가.

### Medium (수정 완료)

- OCR 검색어 구분자 불일치: 노드 매칭은 `,`/`|`/줄바꿈을 지원하나 OCR 대체 경로는 쉼표만 분리하던 문제를 `ScreenTextMatcher.parseQueries` 공유로 수정.
- OCR 캡처 요청 몰림: 조건 대기 폴링(500ms)과 약 1초 쿨다운이 겹쳐 `takeScreenshot`이 연속 호출·실패하던 문제를 캡처 큐로 직렬화.
- ML Kit 리소스 정리 누락: 서비스 해제 시 인식기·실행기 `close()`, 비트맵은 성공·실패·예외 모든 경로에서 한 번만 `recycle()`, 동기 예외 가드.
- 실행 로그 무한 증가: 무한 반복에서 `GestureLogEntry`가 계속 쌓이던 메모리 누수를 최근 500건 상한으로 제한.
- 조건 대기 최대 시간 불일치: 편집 UI는 60초를 허용하나 실행기가 30초로 잘라 대기하던 문제를 60초로 일치.
- 일시정지 재개 지점 오프바이원: 스텝 후 대기 중 일시정지하면 완료한 스텝을 다시 실행하던 문제를 `onAdvance` 콜백으로 다음 스텝부터 재개하도록 수정.
- 로컬 저장 데이터 유실: `MacroLibraryCodec.deserialize`의 가져오기 제한(512K자·500스텝·100매크로)이 앱 내부 로드에도 적용돼 큰 매크로가 통째로 사라질 수 있었다. 로컬 로드는 `enforceImportLimits=false`로 분리, 가져오기 제한은 유지.
- JSON 이스케이프 손실: `"`를 `'`로 바꿔 저장하거나 `\\n`(역슬래시+n)과 줄바꿈을 혼동하던 문제를 표준 이스케이프/파서로 수정(이전 저장 데이터 호환 유지).
- OCR 대체 매칭 정확도: 같은 글자가 컨테이너와 버튼에 함께 있을 때 먼저 나온 큰 컨테이너를 누르던 문제를 가장 작은 노드 우선으로 수정, 경계가 빈 노드는 제외.
- `dispatchGesture` 예외 가드: 좌표/회전 경계 문제로 예외가 나면 메인 스레드 크래시로 이어지던 경로를 try/catch로 실패 처리.
- 녹화 시스템바 터치 간격 기록: 이전 기록 시각을 먼저 덮어 지연이 항상 100ms로 기록되던 문제와, 시스템바 분기에서 스텝 ID를 낭비하던 문제 수정.
- 녹화 중 제어바·마커 참조 정리: `hideControlBar` 후 제거된 뷰 참조를 남기지 않도록 정리.
- 일시정지 상태에서 녹화 시작 차단(RUNNING/PAUSED), 팝업 힌트 `#{count}` → `{count}`, 매크로 100개 상한 안내.

### Low / 보류 (제안)

- 접근성 노드 `recycle()`(API 30~32): 화면 트리를 매 폴링마다 순회하지만 노드 재활용은 하지 않는다. 크래시·누수 징후는 확인되지 않아 보류.
- 3버튼이 아닌 제스처 내비게이션 기기의 하단 영역 처리: 현재 `WindowInsets` 실측값 기준으로 RECENTS/HOME/BACK을 판정한다. 실기기 동작 확인 후 조정 필요.
- 스텝 편집 팝업에서 `SET_TEXT`의 모드/찾을 문자열 편집, 오버레이 크기·투명도 조절: UI 확장 제안.
- `MainActivity`가 접근성 미연결 시 자동으로 설정 화면을 여는 동작(기존 설계) 유지.

## 검증 기록 (v0.6.16)

| 항목 | 결과 |
|---|---|
| `./gradlew :core:test` (로컬 JDK 17, Android SDK 35) | BUILD SUCCESSFUL · 단위 테스트 67개 통과(실패 0) |
| `./gradlew :app:testDebugUnitTest` | NO-SOURCE (앱 모듈은 단위 테스트 없음, 핵심 로직은 `:core`에서 검증) |
| `./gradlew :app:lintDebug` | BUILD SUCCESSFUL · 오류 0, 경고 55 (기존과 동일, 신규 경고 없음) |
| `./gradlew :app:assembleDebug` | BUILD SUCCESSFUL |
| `./gradlew :app:assembleRelease` (R8 축소 확인) | BUILD SUCCESSFUL |
| GitHub Actions `Android CI` · `Release APK` v0.6.16 | 릴리스 후 확인 항목 (본 문서 커밋과 함께 기록) |
| 실기기 | 미검증 — 접근성 스크린샷 capability, OCR, 회전, 일시정지 재개는 실기기 확인 필요 |

## 알려진 제약 (미구현/범위 외)
- 비루팅 환경에서 타 앱 원시 터치·비밀번호 입력창(`isPassword`)은 OS 보안 정책상 접근/기록하지 않음.
- 이미지 템플릿 매칭(OpenCV)은 미구현이며, 오프라인 ML Kit 한글 OCR과 접근성 노드 텍스트 매칭으로 대체한다. OCR은 `takeScreenshot` capability가 선언되어야 동작한다.
