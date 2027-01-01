plugins {
    id("com.android.application") version "8.7.3"
    kotlin("android") version "2.1.0"
}

android {
    namespace = "com.windbro.fa"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.windbro.fa"
        minSdk = 26
        targetSdk = 35
        versionCode = 103
        versionName = "1.0.2"
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            // Signed with the debug key so the APK installs directly;
            // a private release keystore can be swapped in later.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(files("libs/libbox.aar"))
}
