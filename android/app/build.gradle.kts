plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "kr.ac.cbnu.campusshade"
    compileSdk = 35

    defaultConfig {
        applicationId = "kr.ac.cbnu.campusshade"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        // The campus API. The emulator reaches the host's localhost at 10.0.2.2;
        // pass -PAPI_BASE_URL=http://<lan-ip>:8000/ for a phone on the same Wi-Fi.
        val apiBaseUrl = providers.gradleProperty("API_BASE_URL")
            .orElse("http://10.0.2.2:8000/")
            .get()
        buildConfigField("String", "API_BASE_URL", "\"$apiBaseUrl\"")

        // Team key for uploading opensrc1~5 readings (POST /sensor/opensrc/upload/).
        // Never commit it: put OPENSRC_KEY=... in ~/.gradle/gradle.properties or pass
        // -POPENSRC_KEY=...; without it the app does not upload opensrc readings.
        val opensrcKey = providers.gradleProperty("OPENSRC_KEY").orElse("").get()
            .replace("\\", "\\\\").replace("\"", "\\\"")
        buildConfigField("String", "OPENSRC_KEY", "\"$opensrcKey\"")
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("com.google.android.material:material:1.12.0")
    implementation("org.maplibre.gl:android-sdk-opengl:13.4.1")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    testImplementation("junit:junit:4.13.2")
    // Android's org.json is a stub in local unit tests; this is the real one.
    testImplementation("org.json:json:20240303")
}
