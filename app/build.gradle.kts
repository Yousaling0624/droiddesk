plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// CI injects a monotonic build number; local builds keep the defaults.
val droiddeskVersionCode = providers.gradleProperty("droiddeskVersionCode")
    .orNull?.toIntOrNull() ?: 1
val droiddeskVersionName = providers.gradleProperty("droiddeskVersionName")
    .orNull ?: "0.1.0"

// CI provides a stable release key through environment variables. Local builds
// without them fall back to the debug signing config.
val releaseKeystore = System.getenv("DROIDDESK_KEYSTORE")

android {
    namespace = "com.droiddesk"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.droiddesk"
        minSdk = 31
        targetSdk = 37
        versionCode = droiddeskVersionCode
        versionName = droiddeskVersionName
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("DROIDDESK_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("DROIDDESK_KEY_ALIAS")
                keyPassword = System.getenv("DROIDDESK_KEY_PASSWORD")
            }
        }
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.0")
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")

    // LSPosed provides this at runtime in the hooked process. The same APK is
    // both the desktop app and the module, so this must stay compileOnly.
    compileOnly("de.robv.android.xposed:api:82")
}
