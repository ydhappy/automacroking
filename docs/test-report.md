# AutoMacroKing S0~S7 요구사항 추적표 및 검증 보고

- 기준 버전: `0.5.0` (`versionCode 8`)
- 저장소: `ydhappy/automacroking`

## 단계별 구현 현황

| 단계 | 내용 | 상태 | 근거 |
|---|---|---|---|
| S0 | 독자 Apache-2.0 멀티모듈(`:app`, `:core`), ADR, CI | 완료 | `docs/adr-001-base-selection.md`, `.github/workflows/ci.yml` |
| S1 | 단일 `AutoMacroAccessibilityService`, `TYPE_ACCESSIBILITY_OVERLAY`, 회전 대응, 2단계 권한 안내 | 완료 | `AutoMacroAccessibilityService.kt`, `MainActivity.kt` |
| S2 | `MacroScriptCodec`, `repeatCount`(1/5/∞), 일시정지/재개, 2단 컴팩트 바, 마커 롱프레스 수정 | 완료 | `MacroScript.kt`, `GestureDispatcher.kt` |
| S3 | `+탭`, `+스와이프`, `+대기`, 드래그 마커, 스텝 목록 편집 | 완료 | `AutoMacroAccessibilityService.kt` |
| S4 | 다중 키워드 `+글자` 인식(`ScreenTextMatcher`: `,`/`|` 지원) | 완료 | `ScreenCondition.kt`, `ScreenConditionTest.kt` |
| S5 | 텍스트 자동 작성·수정(`SET_TEXT`: 전체작성/추가/찾아바꾸기/삭제 + `{count}`/`{date}`/`{time}`), 다중 매크로 프로필, JSON 백업/복원, 실행 로그 | 완료 | `TextTransform.kt`, `MacroLibraryCodec`, `MainActivity.kt` |
| S6/S7 | `:core` 단위 테스트, Lint, R8 축소 및 서명 APK(`automacrokingbro`) 빌드 | CI/릴리스 검증 (실기기는 사용자 확인) | `.github/workflows/ci.yml`, `.github/workflows/release.yml` |

## 알려진 제약 (미구현/범위 외)
- 비루팅 환경에서 타 앱 원시 터치·비밀번호 입력창(`isPassword`)은 OS 보안 정책상 접근/기록하지 않음.
- 이미지 템플릿 매칭(OpenCV) 및 온디바이스 OCR(ML Kit)은 APK 경량화(2.4MB)·오프라인 무권한 원칙에 따라 접근성 노드 텍스트 매칭으로 대체됨.
