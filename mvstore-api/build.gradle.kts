/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

plugins {
    id("buildsrc.convention.kotlin-jvm")
    `java-library`
}

dependencies {
    api(project(":api"))
    testImplementation(kotlin("test"))
    testRuntimeOnly(project(":mvstore"))
}
