plugins {
    id("com.android.application")
}

val droiddeskVersionCode = providers.gradleProperty("droiddeskVersionCode")
    .orNull?.toIntOrNull() ?: 1
val droiddeskVersionName = providers.gradleProperty("droiddeskVersionName")
    .orNull ?: "0.1.0"

val releaseKeystore = System.getenv("DROIDDESK_KEYSTORE")

android {
    namespace = "com.droiddesk.lsposed"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.droiddesk.lsposed"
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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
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
    // LSPosed legacy Xposed API (provided by the framework at runtime).
    compileOnly("de.robv.android.xposed:api:82")
}
