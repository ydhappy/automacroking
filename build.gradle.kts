// 루트 빌드 파일: 플러그인 버전만 선언하고 모듈에 적용한다.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
}
