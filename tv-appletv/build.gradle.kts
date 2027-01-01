plugins {
    alias(libs.plugins.androidLibrary)
}

android {
    namespace = "com.tvremote.appletv"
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

dependencies {
    api(project(":tv-core"))
    // Android has Ed25519 and X25519 only from version 13, and ChaCha20 from 9.
    implementation(libs.bouncycastle)
    testFixturesImplementation(libs.bouncycastle)
    testImplementation(libs.kotlin.test.junit)
}
