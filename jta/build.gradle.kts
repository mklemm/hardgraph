/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

plugins {
    id("buildsrc.convention.kotlin-jvm")
    `java-library`
}

dependencies {
    implementation(libs.kotlinLogging)
    api(project(":core"))
    api(libs.jakartaTransaction)

    testImplementation(project(":mvstore"))
    testImplementation(libs.narayanaJta)
    testImplementation(libs.weldSe)
    testImplementation(kotlin("test"))
}

tasks.test {
    systemProperty("hardgraph.crashTestClasspath", classpath.asPath)
}
