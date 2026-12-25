plugins {
    alias(libs.plugins.android.library)
}

// usb-serial-for-android 3.12.0, unchanged, from https://github.com/mik3y/usb-serial-for-android (MIT, see LICENSE.txt).
// Its author publishes it only on JitPack, so its sources are kept here instead of adding that repository.
android {
    namespace = "com.hoho.android.usbserial"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
    }
    buildFeatures { buildConfig = true }
    // Not ours to change.
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(libs.androidx.annotation)
}
