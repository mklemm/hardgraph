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
    implementation(project(":mvstore"))
    implementation("org.jetbrains.kotlinx:kotlinx-html-jvm:0.12.0")
    implementation("org.jetbrains.kotlin-wrappers:kotlin-css:2026.11.1")
    implementation("org.apache.xmlgraphics:batik-dom:1.20")
    testImplementation(testFixtures(project(":timebill-fixture")))
    testImplementation(kotlin("test"))
}

tasks.register<JavaExec>("timesheetDiagram") {
    group = "documentation"
    description = "Renders the Timebill fixture's Timesheet layout as SVG."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("net.codesup.hardgraph.maintenance.TimesheetExampleKt")
    args(layout.projectDirectory.file("examples/timesheet.svg").asFile.absolutePath,
        layout.projectDirectory.file("examples/timesheet.html").asFile.absolutePath)
}

tasks.register<JavaExec>("timesheetRevisionDiagram") {
    group = "documentation"
    description = "Renders stored Timesheet and Task revisions in a copy of the local Timebill fixture."
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("net.codesup.hardgraph.maintenance.TimesheetRevisionExampleKt")
    args(rootProject.file("timebill-fixture/local/timebill.mv"), layout.projectDirectory.file("examples/timesheet-revision.svg").asFile,
        layout.projectDirectory.file("examples/task-revision.svg").asFile)
}
