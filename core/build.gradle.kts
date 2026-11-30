/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

plugins {
    // Apply the shared build logic from a convention plugin.
    // The shared code is located in `buildSrc/src/main/kotlin/kotlin-jvm.gradle.kts`.
    id("buildsrc.convention.kotlin-jvm")
    `java-test-fixtures`
    // Apply Kotlin Serialization plugin from `gradle/libs.versions.toml`.
    alias(libs.plugins.kotlinPluginSerialization)
}

dependencies {
    // Apply the kotlinx bundle of dependencies from the version catalog (`gradle/libs.versions.toml`).
    implementation(libs.bundles.kotlinxEcosystem)
    testImplementation(kotlin("test"))
    implementation(kotlin("reflect"))
}

val lazyEnhancerSource = rootProject.layout.projectDirectory.file("tools/LazyReferenceEnhancer.java")

tasks.register<JavaExec>("enhanceLazyReferences") {
    group = "build"
    description = "Enhances model classes listed in a manifest using the JDK source launcher."
    javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(25) }
    mainClass = lazyEnhancerSource.asFile.absolutePath
    val arguments = listOf("lazyManifest", "lazyInput", "lazyOutput").map { key ->
        providers.gradleProperty(key).orElse("")
    }
    argumentProviders.add(CommandLineArgumentProvider {
        arguments.map { it.get() }.also {
            require(it.none(String::isBlank)) { "Specify -PlazyManifest, -PlazyInput and -PlazyOutput" }
        }
    })
}

tasks.test {
    systemProperty("hardgraph.lazyEnhancer", lazyEnhancerSource.asFile.absolutePath)
}
