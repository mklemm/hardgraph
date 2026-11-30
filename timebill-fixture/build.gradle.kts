/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

plugins {
    id("buildsrc.convention.kotlin-jvm")
    `java-test-fixtures`
}

enhanceTimebill(sourceSets["testFixtures"], "compileTestFixturesKotlin")

dependencies {
    testFixturesApi(project(":mvstore"))
    "testFixturesApi"(project(":core"))
    testFixturesApi("jakarta.persistence:jakarta.persistence-api:3.2.0")
    testFixturesRuntimeOnly("org.eclipse.persistence:org.eclipse.persistence.jpa:5.0.0")
    testFixturesRuntimeOnly(libs.h2)
    testImplementation(kotlin("test"))
    testImplementation(kotlin("reflect"))

    testImplementation(project(":jta"))
    testImplementation(libs.narayanaJta)
}

tasks.register<JavaExec>("migrate") {
    group = "verification"
    description = "Imports a Timebill H2 snapshot into a new Hardgraph file and verifies it after reopening."
    classpath = sourceSets["testFixtures"].runtimeClasspath
    mainClass.set("net.codesup.hardgraph.timebill.MigrationKt")
}

tasks.test {
    inputs.files("local/tables.mv.db", "local/timebill.mv")
        .withPropertyName("developmentSnapshots")
        .optional()
}

tasks.test {
    useJUnitPlatform { excludeTags("benchmark") }
}

tasks.register<Test>("benchmark") {
    group = "verification"
    description = "Measures indexed Timebill graph inserts, month queries and primary-key reads."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("benchmark") }
    maxHeapSize = "2g"
    maxParallelForks = 1
    outputs.upToDateWhen { false }
    outputs.doNotCacheIf("Measurements depend on the current machine") { true }
    testLogging.showStandardStreams = true
}
