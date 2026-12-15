pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

rootProject.name = "payment-transaction-simulator"

include(":host")
include(":terminal:domain", ":terminal:data", ":terminal:ui", ":terminal:app")
