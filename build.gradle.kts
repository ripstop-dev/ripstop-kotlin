plugins {
    kotlin("jvm") version "2.2.0"
    `java-library`
    `maven-publish`
}

group = "dev.ripstop"
version = "0.1.0"

repositories { mavenCentral() }

dependencies {
    // The only dependency, and a deliberate one. The JVM has had Ed25519 in
    // JCA since Java 15, but Android does not expose it below API 33, and an
    // SDK whose signature checking silently stops working on most of the
    // installed base would be worse than useless. ed25519-java is ~100 KB, pure Java,
    // and works everywhere this library does.
    implementation("net.i2p.crypto:eddsa:0.3.0")

    // Ships inside Android. Declared `compileOnly` so Android apps don't get a
    // duplicate, and pulled in for JVM tests and non-Android consumers.
    compileOnly("org.json:json:20240303")
    testImplementation("org.json:json:20240303")

    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
}

kotlin {
    compilerOptions {
        // Android's minimum, not the build machine's maximum: this library has
        // to run on the phones people actually have.
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
        freeCompilerArgs.add("-Xjsr305=strict")
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

tasks.test { useJUnitPlatform() }
