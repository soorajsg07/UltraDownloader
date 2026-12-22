
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.soorajsg.ultradownloader"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.soorajsg.ultradownloader"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    buildFeatures {
        compose = true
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
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")

    // WebView ad filtering engine. Filter subscriptions are downloaded only
    // after the user enables ad blocking in Browser Settings.
    implementation("com.github.Edsuns.AdblockAndroid:ad-filter:master-SNAPSHOT") {
        // The upstream module declares Anko UI helpers that its runtime source
        // does not use. Exclude this obsolete dependency group.
        exclude(group = "org.jetbrains.anko")
    }
}
