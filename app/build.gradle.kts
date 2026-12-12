plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "net.namsky.strinovastats"
    compileSdk = 35

    defaultConfig {
        applicationId = "net.namsky.strinovastats"
        minSdk = 26
        targetSdk = 35
        versionCode = 22
        versionName = "2.0.2"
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
    implementation("androidx.work:work-runtime-ktx:2.12.0")
}
