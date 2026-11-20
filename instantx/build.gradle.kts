plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.soniscanningsolutions.instantx"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.soniscanningsolutions.instantx"
        minSdk = 26
        targetSdk = 35
        versionCode = 19
        versionName = "16.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    signingConfigs {
        val keyPath = providers.environmentVariable("INSTANTX_KEYSTORE").orNull
        if (keyPath != null) create("releaseKey") {
            storeFile = file(keyPath)
            storePassword = providers.environmentVariable("INSTANTX_STORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("INSTANTX_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("INSTANTX_KEY_PASSWORD").get()
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.findByName("releaseKey") }
    }
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.04.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.documentfile:documentfile:1.0.1")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}
