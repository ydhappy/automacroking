# 사용법 (S0)

## 1. 빌드

```bash
# JDK 17이 필요하다.
echo "sdk.dir=$ANDROID_HOME" > local.properties
./gradlew assembleDebug
```

- APK: `app/build/outputs/apk/debug/app-debug.apk`
- 릴리스(서명) APK는 아직 만들지 않는다. 서명 키는 저장소 소유자가 직접 생성·보관하고, 절차는 [ci.md](ci.md) §4에 있다.

## 2. 설치

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

또는 GitHub Actions의 `Android CI` 실행에서 `android-debug-<sha>` 아티팩트를 내려받아 설치한다. debug APK는 검증용이며 최종 완료 산출물이 아니다.

## 3. 현재 화면

앱을 열면 다음만 보인다.

- 앱 이름, 단계 표시(`S0 · 기반 빌드 검증`)
- 무엇을 만드는 앱인지 한 줄 설명
- 현재 단계 안내(매크로 편집·실행은 다음 단계)
- 버전·빌드 번호, "인터넷 권한을 사용하지 않는다"는 안내

버튼은 없다. 아직 동작이 없는 버튼을 두지 않는다는 원칙 때문이다.

## 4. 알려진 제약

- 매크로 기능 전체 미구현. 접근성 서비스 미선언.
- 실기기 검증 미수행(CI 러너 빌드만 확인).
- targetSdk 35 기준. Android 16·17 실기기 확인은 S6에서 한다.
- Windows/macOS 로컬 빌드는 검증하지 않았다(Linux CI·로컬 Linux만).

## 5. 개발자용 빠른 확인

```bash
./gradlew test                 # core 단위 테스트 58개
./gradlew lint                 # lint (오류 시 실패)
./gradlew test lint assembleDebug
```
