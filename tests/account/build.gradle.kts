// Versions are those of Flow (gradle/libs.versions.toml). Inside the Flow build, use its catalog.
plugins {
    kotlin("jvm") version "2.4.10"
    kotlin("plugin.serialization") version "2.4.10"
}

dependencies {
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    api("com.squareup.okhttp3:okhttp:5.4.0")
    testImplementation(kotlin("test"))
}

kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { targetCompatibility = JavaVersion.VERSION_17 }
tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "failed", "skipped") }
}

// The sources are those of the app.
sourceSets.main { kotlin.srcDir("../../overlay/app/src/main/java/app/rulla/account") }
