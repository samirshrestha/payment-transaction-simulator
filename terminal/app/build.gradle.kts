plugins {
    id("com.android.application")
}

repositories {
    google()
    mavenCentral()
}

android {
    namespace = "terminal.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "terminal.app"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    implementation(project(":terminal:domain"))
    implementation(project(":terminal:data"))
    implementation(project(":terminal:ui"))
}
