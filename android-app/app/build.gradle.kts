import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) {
        file.inputStream().use { load(it) }
    }
}

val geminiApiKey: String = System.getenv("GEMINI_API_KEY")
    ?: localProps.getProperty("GEMINI_API_KEY")
    ?: ""

android {
    namespace = "com.glider.agent"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.glider.agent"
        minSdk = 26
        targetSdk = 35
        versionCode = (project.findProperty("gliderVersionCode") as? String)?.toIntOrNull() ?: 120
        versionName = (project.findProperty("gliderVersionName") as? String)?.takeIf { it.isNotBlank() } ?: "1.2.0"

        // Inject Gemini API key at build time (never hardcoded in source)
        buildConfigField("String", "GEMINI_API_KEY", "\"$geminiApiKey\"")
    }

    signingConfigs {
        val ksPath = System.getenv("RELEASE_KEYSTORE_PATH")
        val ksPass = System.getenv("RELEASE_KEYSTORE_PASSWORD")
        val kAlias = System.getenv("RELEASE_KEY_ALIAS")
        val kPass = System.getenv("RELEASE_KEY_PASSWORD")
        if (!ksPath.isNullOrBlank() && file(ksPath).exists() && !ksPass.isNullOrBlank() && !kAlias.isNullOrBlank()) {
            create("release") {
                storeFile = file(ksPath)
                storePassword = ksPass
                keyAlias = kAlias
                keyPassword = if (!kPass.isNullOrBlank()) kPass else ksPass
            }
        }
    }

    buildTypes {
        release {
            isDebuggable = false
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
