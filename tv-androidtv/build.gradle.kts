plugins {
    alias(libs.plugins.androidLibrary)
    alias(libs.plugins.wire)
}

android {
    namespace = "com.tvremote.androidtv"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig { minSdk = 26 }
    // The socket option set through android.system.Os does nothing in tests on the computer.
    testOptions { unitTests.isReturnDefaultValues = true }
    testFixtures { enable = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

wire {
    kotlin {}
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    implementation(libs.wire.runtime)
    testFixturesImplementation(libs.wire.runtime)
    testImplementation(libs.kotlin.test.junit)
}
