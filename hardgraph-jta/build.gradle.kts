/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

plugins {
    id("buildsrc.convention.kotlin-jvm")
    `java-library`
}

dependencies {
    api(project(":objectio"))
    api(libs.jakartaTransaction)

    testImplementation(project(":store"))
    testImplementation(libs.narayanaJta)
    testImplementation(libs.weldSe)
    testImplementation(kotlin("test"))
}
