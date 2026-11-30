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
    implementation(libs.kotlinLogging)
    implementation(libs.slf4jApi)
    testRuntimeOnly(libs.slf4jJul)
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
    val manifest = providers.gradleProperty("lazyManifest").orElse("")
    val input = providers.gradleProperty("lazyInput").orElse("")
    val output = providers.gradleProperty("lazyOutput").orElse("")
    argumentProviders.add(CommandLineArgumentProvider {
        require(input.get().isNotBlank() && output.get().isNotBlank()) { "Specify -PlazyInput and -PlazyOutput" }
        listOf(manifest.get(), input.get(), output.get()).filter(String::isNotBlank)
    })
}

val agentLogging by configurations.creating
dependencies { agentLogging(libs.slf4jApi) }

val agentClasses = tasks.register<JavaCompile>("compileLazyReferenceAgent") {
    source(lazyEnhancerSource, rootProject.layout.projectDirectory.file("tools/LazyReferenceAgent.java"))
    classpath = agentLogging
    destinationDirectory.set(layout.buildDirectory.dir("classes/lazy-reference-agent"))
    javaCompiler.set(javaToolchains.compilerFor { languageVersion.set(JavaLanguageVersion.of(25)) })
}

val lazyReferenceAgent = tasks.register<Jar>("lazyReferenceAgent") {
    archiveBaseName.set("hardgraph-lazy-reference-agent")
    from(agentClasses)
    manifest.attributes("Premain-Class" to "LazyReferenceAgent")
}

tasks.test {
    val agent = lazyReferenceAgent.flatMap { it.archiveFile }
    val forkClasspath = sourceSets.test.get().runtimeClasspath
    inputs.file(agent)
    jvmArgumentProviders.add(CommandLineArgumentProvider {
        listOf("-Dhardgraph.lazyAgent=${agent.get().asFile.absolutePath}",
            "-Dhardgraph.lazyAgent.testClasspath=${forkClasspath.asPath}")
    })
    systemProperty("hardgraph.lazyEnhancer", lazyEnhancerSource.asFile.absolutePath)
}
