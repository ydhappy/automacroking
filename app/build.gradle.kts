plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.automacroking.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.automacroking.app"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-s0"
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            // S0에서는 축소/난독화를 켜지 않는다. R8 경로는 릴리스 단계(S7)에서 켜고 검증한다.
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        abortOnError = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)

    testImplementation(libs.junit)
}
