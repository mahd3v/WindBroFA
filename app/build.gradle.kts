plugins {
    id("com.android.application") version "8.7.3"
    kotlin("android") version "2.1.0"
}

// The fixed signing keystore is committed as base64 text
// (keystore/windbro.jks.b64) and materialised here before signing,
// so every CI build has the identical signature.
val keystoreFile = rootProject.file("keystore/windbro.jks")
val encodedKeystore = rootProject.file("keystore/windbro.jks.b64").readText()
keystoreFile.parentFile.mkdirs()
keystoreFile.writeBytes(java.util.Base64.getMimeDecoder().decode(encodedKeystore))
check(keystoreFile.length() > 0) { "Decoded keystore is empty" }

android {
    namespace = "com.windbro.fa"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.windbro.fa"
        minSdk = 26
        targetSdk = 35
        versionCode = 105
        versionName = "1.0.2"
    }

    signingConfigs {
        create("release") {
            // Fixed keystore committed in the repo so every build has the
            // same signature and installs over the previous version.
            // Never regenerate it, or updates will stop installing over.
            storeFile = keystoreFile
            storeType = "JKS"
            storePassword = "windbrofa-sign"
            keyAlias = "windbro"
            keyPassword = "windbrofa-sign"
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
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
