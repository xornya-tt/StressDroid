plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.example.stress"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.stress"
        minSdk = 24
        targetSdk = 34
        versionCode = 3
        versionName = "1.0"
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            // no private release key yet: sign with the debug key so the APK can be installed
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    lint { checkReleaseBuilds = false }
}
