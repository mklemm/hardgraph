/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

plugins {
    // Apply the shared build logic from a convention plugin.
    // The shared code is located in `buildSrc/src/main/kotlin/kotlin-jvm.gradle.kts`.
    id("buildsrc.convention.kotlin-jvm")

    `java-library`
}
dependencies {
    implementation(libs.kotlinLogging)
    api(project(":mvstore-api"))
    implementation(libs.h2)
    testImplementation(testFixtures(project(":core")))
    testImplementation(kotlin("test"))
}

tasks.test {
    systemProperty("hardgraph.crashTestClasspath", classpath.asPath)
}
