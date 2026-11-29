import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Game review: move classes, accuracy, explanations. Pure Kotlin, like the chess core.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_17
    }
}

dependencies {
    api(project(":core:chess"))
    api(project(":core:engine"))

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
