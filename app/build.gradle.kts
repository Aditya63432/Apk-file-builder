plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.marketmind.ai"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.marketmind.ai"
        minSdk = 26
        targetSdk = 35
        // The GitHub build number, so every new APK counts as an update of the one before.
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "2.0.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
    }

    // The permanent key comes from GitHub secrets. It is never stored in this repository.
    val keyFile = System.getenv("SIGNING_KEYSTORE")
    signingConfigs {
        if (!keyFile.isNullOrBlank()) create("permanent") {
            storeFile = file(keyFile)
            storePassword = System.getenv("SIGNING_PASSWORD")
            keyAlias = "marketmind"
            keyPassword = System.getenv("SIGNING_PASSWORD")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Falls back to a throwaway debug key when no permanent key is set up. An APK signed that way cannot
            // be installed over an earlier one.
            signingConfig = signingConfigs.findByName("permanent") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    lint { checkReleaseBuilds = false }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.10.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
