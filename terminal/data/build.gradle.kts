plugins {
    id("com.android.library")
}

repositories {
    google()
    mavenCentral()
}

android {
    namespace = "terminal.data"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

dependencies {
    implementation(project(":terminal:domain"))
}
