import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("com.android.compose.screenshot")
}

val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")

if (localPropertiesFile.exists()) {
    localPropertiesFile.inputStream().use { localProperties.load(it) }
}

// Release-подпись: файл ключа и пароли берутся только из env/local.properties (gitignored),
// никогда не коммитятся. Без JARVIS_KEYSTORE_FILE release собирается без подписи (как раньше).
val releaseKeystorePath = providers.environmentVariable("JARVIS_KEYSTORE_FILE").orNull
    ?: localProperties.getProperty("jarvis.keystore.file")
    ?: ""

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


android {
    namespace = "com.example.jarvis"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.example.jarvis"
        minSdk = 26
        targetSdk = 35
        versionCode = 600
        versionName = "0.5 (сборка 600)"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    }

    signingConfigs {
        create("release") {
            if (releaseKeystorePath.isNotBlank()) {
                storeFile = file(releaseKeystorePath)
                storeType = "PKCS12"
                storePassword = readSecret("jarvis.keystore.password", "JARVIS_KEYSTORE_PASSWORD")
                keyAlias = readSecret("jarvis.key.alias", "JARVIS_KEY_ALIAS").ifBlank { "jarvis-release" }
                keyPassword = readSecret("jarvis.key.password", "JARVIS_KEY_PASSWORD")
                    .ifBlank { readSecret("jarvis.keystore.password", "JARVIS_KEYSTORE_PASSWORD") }
            }
        }
    }

    buildTypes {
        debug { isDebuggable = true }
        release {
            if (releaseKeystorePath.isNotBlank()) signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    experimentalProperties["android.experimental.enableScreenshotTest"] = true

    buildFeatures {
        compose = true
        buildConfig = true
    }


    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    // activity-compose 1.9.2 требует Fragment >= 1.3.0 при использовании
    // registerForActivityResult; явная зависимость убирает старую транзитивную версию.
    implementation("androidx.fragment:fragment-ktx:1.8.5")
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
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    implementation("com.google.android.gms:play-services-nearby:19.3.0")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.18.0")
    implementation(project(":news-core"))

    testImplementation("junit:junit:4.13.2")
    screenshotTestImplementation("androidx.compose.ui:ui-tooling")
    screenshotTestImplementation("com.android.tools.screenshot:screenshot-validation-api:0.0.1-alpha16")
}
