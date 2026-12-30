import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Kotlin murni tanpa Android, supaya bisa dipakai lagi di versi Windows.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation(libs.junit)
}
