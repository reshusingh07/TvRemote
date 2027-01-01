plugins {
    alias(libs.plugins.androidLibrary)
}

android {
    namespace = "com.tvremote.firetv"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig { minSdk = 26 }
    testFixtures { enable = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":tv-core"))
    testFixturesImplementation(testFixtures(project(":tv-androidtv")))
    testImplementation(testFixtures(project(":tv-androidtv")))
    testImplementation(libs.kotlin.test.junit)
    // Android's JSON classes are empty in plain tests on the computer.
    testImplementation(libs.robolectric)
}
