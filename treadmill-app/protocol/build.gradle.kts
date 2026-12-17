// Pure Kotlin byte-level codecs for treadmill and sensor BLE protocols.
// No Android dependencies, so every frame format is unit tested on the JVM.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":domain"))

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
}
