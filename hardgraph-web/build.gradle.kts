/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
plugins {
    id("buildsrc.convention.kotlin-jvm")
    `java-library`
}

dependencies {
    api(project(":core"))
    implementation(project(":mvstore-api"))
    implementation("org.jetbrains.kotlinx:kotlinx-html-jvm:0.12.0")
    implementation(project(":maintenance")) {
        // The WAR selects its backend. Header inspection uses the optional provider capability.
        exclude(group = "net.codesup.hardgraph", module = "mvstore")
        exclude(group = "net.codesup.hardgraph", module = "hardgraph-mvstore")
    }
    compileOnlyApi("jakarta.platform:jakarta.jakartaee-api:11.0.0")
    implementation(kotlin("reflect"))
}
