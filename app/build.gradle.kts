plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.wire)
}

android {
    namespace = "com.tvremote.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }
    defaultConfig {
        applicationId = "com.tvremote.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.0.1-poc"
    }
    signingConfigs {
        create("release") {
            storeFile = file("release.keystore")
            storePassword = "tvremote123"
            keyAlias = "tvremote"
            keyPassword = "tvremote123"
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("release")
            optimization { enable = true }
        }
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

wire {
    kotlin {}
}

dependencies {
    implementation(project(":tv-androidtv"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.wire.runtime)
    debugImplementation(libs.compose.ui.tooling)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(testFixtures(project(":tv-androidtv")))
    testImplementation(libs.kotlin.test.junit)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
}
