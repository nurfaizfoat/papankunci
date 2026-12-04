plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Optional offline fallback: drop the sherpa-onnx release AAR into app/libs/ and
// it is used instead of the JitPack artifact (see scripts/fetch-sherpa-aar.sh).
val localSherpaAar = file("libs/sherpa-onnx.aar")

android {
    namespace = "com.nurfaizfoat.scicomkeyboard"
    compileSdk = 36
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.nurfaizfoat.scicomkeyboard"
        // Android 11 (API 30) is the floor; targetSdk 33 covers Android 13 behaviour.
        minSdk = 30
        targetSdk = 33
        versionCode = 1
        versionName = "0.1.0"

        ndk {
            // Real devices only; add "x86_64" when you need an emulator image.
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.core.ktx)
    implementation(libs.customview)
    if (localSherpaAar.exists()) {
        implementation(files(localSherpaAar))
    } else {
        implementation(libs.sherpa.onnx)
    }
    testImplementation(libs.junit)
}
