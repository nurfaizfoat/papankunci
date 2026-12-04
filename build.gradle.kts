plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.android) apply false
}

tasks.register("verifyEnvironment") {
    group = "verification"
    description = "Checks the project JDK and required Android SDK packages."
    doLast {
        check(JavaVersion.current() == JavaVersion.VERSION_21) {
            "Use JDK 21: source scripts/android-env.sh"
        }
        val sdk = System.getenv("ANDROID_HOME")
            ?: error("ANDROID_HOME is missing: source scripts/android-env.sh")
        check(file("$sdk/platforms/android-36/android.jar").isFile) {
            "Install platforms;android-36"
        }
        check(file("$sdk/build-tools/35.0.0/aapt2").canExecute()) {
            "Install build-tools;35.0.0"
        }
        logger.lifecycle("JDK 21, Android API 36 and Build Tools 35.0.0 are available.")
        logger.lifecycle("SDK: $sdk")
    }
}
