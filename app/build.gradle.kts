import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Set by the release workflow; without it, a release build is left unsigned.
val signingStore: String? = System.getenv("SIGNING_STORE_FILE")

android {
    namespace = "com.pt2vhf.meshmapper"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = "com.pt2vhf.meshmapper"
        minSdk = 26
        targetSdk = 37
        versionCode = 17
        versionName = "0.11.1"
        // The day this version was built, shown next to its number.
        val builtOn = LocalDate.now(ZoneId.of("America/Sao_Paulo")).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
        buildConfigField("String", "BUILT_ON", "\"$builtOn\"")
        buildConfigField("String", "UPLOAD_URL", "\"https://www.pt2vhf.com/meshmapper_upload.php\"")
    }
    signingConfigs {
        if (signingStore != null) {
            create("release") {
                storeFile = file(signingStore)
                storePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("ANDROID_KEY_ALIAS")
                keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
            }
        }
    }
    buildTypes {
        release {
            optimization { enable = true }
            signingConfig = signingConfigs.findByName("release")
        }
    }
    buildFeatures {
        buildConfig = true
        compose = true
    }
    // For APKs installed by hand: one per processor type, with MapLibre's large native library compressed.
    // Google Play does both by itself from the bundle.
    if (providers.gradleProperty("splitApks").isPresent) {
        splits {
            abi {
                isEnable = true
                reset()
                include("arm64-v8a", "armeabi-v7a", "x86_64")
            }
        }
        packaging { jniLibs { useLegacyPackaging = true } }
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
    implementation(libs.meshtastic.core)
    implementation(libs.meshtastic.ble)
    // The serial port library for computers comes with it, and Android uses the other one.
    implementation(libs.meshtastic.serial) { exclude(group = "com.fazecast") }
    implementation(project(":usbserial"))
    implementation(libs.coroutines.android)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(libs.androidx.core)
    implementation(libs.work)
    implementation(libs.maplibre)
    testImplementation(libs.junit)
    testImplementation(libs.test.core)
    testImplementation(libs.robolectric)
    testImplementation(libs.work.testing)
}
