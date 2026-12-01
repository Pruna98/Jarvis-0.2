
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")

if (localPropertiesFile.exists()) {
    localPropertiesFile.inputStream().use {
        localProperties.load(it)
    }
}

fun readSecret(propertyName: String, environmentName: String): String {
    return providers.environmentVariable(environmentName).orNull
        ?: providers.gradleProperty(propertyName).orNull
        ?: localProperties.getProperty(propertyName)
        ?: ""
}

fun buildConfigString(value: String): String {
    val escaped = value
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")

    return "\"$escaped\""
}

val llmBaseUrl = readSecret("LLM_BASE_URL", "LLM_BASE_URL")
    .ifBlank { "https://api.openai.com/v1" }

val llmApiKey = readSecret("LLM_API_KEY", "LLM_API_KEY")
val llmModel = readSecret("LLM_MODEL", "LLM_MODEL")
    .ifBlank { "gpt-4o-mini" }

val elevenLabsApiKey = readSecret(
    "ELEVENLABS_API_KEY",
    "ELEVENLABS_API_KEY"
)

val elevenLabsVoiceId = readSecret(
    "ELEVENLABS_VOICE_ID",
    "ELEVENLABS_VOICE_ID"
)

android {
    namespace = "com.example.jarvis"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.jarvis"

        minSdk = 26
        targetSdk = 35

        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField(
            "String",
            "LLM_BASE_URL",
            buildConfigString(llmBaseUrl)
        )

        buildConfigField(
            "String",
            "LLM_API_KEY",
            buildConfigString(llmApiKey)
        )

        buildConfigField(
            "String",
            "LLM_MODEL",
            buildConfigString(llmModel)
        )

        buildConfigField(
            "String",
            "ELEVENLABS_API_KEY",
            buildConfigString(elevenLabsApiKey)
        )

        buildConfigField(
            "String",
            "ELEVENLABS_VOICE_ID",
            buildConfigString(elevenLabsVoiceId)
        )
    }

    buildTypes {
        debug {
            isDebuggable = true
        }

        release {
            isMinifyEnabled = false
            isShrinkResources = false

            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")

    implementation(platform("androidx.compose:compose-bom:2024.09.03"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    debugImplementation("androidx.compose.ui:ui-tooling")

    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.5")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    implementation("com.google.android.gms:play-services-nearby:19.3.0")
}
