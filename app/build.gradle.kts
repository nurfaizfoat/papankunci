plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

// Optional offline fallback: drop the sherpa-onnx release AAR into app/libs/ and
// it is used instead of the JitPack artifact (see scripts/fetch-sherpa-aar.sh).
val localSherpaAar = file("libs/sherpa-onnx.aar")

// The sherpa AAR also ships x86_64, so building with -PemulatorAbi adds it and
// lets scripts/emulator.sh run the keyboard on an API 36 image. Release APKs
// stay ARM-only, which is what phones and Play expect.
val emulatorAbi = providers.gradleProperty("emulatorAbi").isPresent

android {
    namespace = "com.nurfaizfoat.papankunci"
    compileSdk = 36
    buildToolsVersion = "35.0.0"

    defaultConfig {
        applicationId = "com.nurfaizfoat.papankunci"
        // Android 11 (API 30) is the floor; Play requires targeting API 36.
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        ndk {
            // Real devices only, plus x86_64 when the emulator build asks for it.
            abiFilters += buildList {
                add("arm64-v8a")
                add("armeabi-v7a")
                if (emulatorAbi) add("x86_64")
            }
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
