plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "app.sakixi.telephone"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.sakixi.telephone"
        minSdk = 34
        targetSdk = 36
        versionCode = 2
        versionName = "0.1.0-beta"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    implementation(project(":commun"))
}
