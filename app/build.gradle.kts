plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "de.lemke.pruefmal"
    compileSdk = 35

    defaultConfig {
        applicationId = "de.lemke.pruefmal"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "1.13"
    }

    // Fester Schlüssel im Projekt: jede gebaute Version (PC oder GitHub) lässt sich über die alte installieren
    signingConfigs {
        create("pruefmal") {
            storeFile = file("pruefmal.keystore")
            storePassword = "pruefmal2026"
            keyAlias = "pruefmal"
            keyPassword = "pruefmal2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("pruefmal")
        }
        debug {
            signingConfig = signingConfigs.getByName("pruefmal")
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
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("org.osmdroid:osmdroid-android:6.1.20")
}
