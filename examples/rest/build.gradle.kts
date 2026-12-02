/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
plugins {
    id("buildsrc.convention.kotlin-jvm")
    war
}

val payaraMicro by configurations.creating
dependencies {
    implementation(project(":hardgraph-web"))
    runtimeOnly(project(":mvstore"))
    runtimeOnly(libs.slf4jJul)
    testImplementation(kotlin("test"))
    payaraMicro("fish.payara.extras:payara-micro:7.2026.10") { isTransitive = false }
}

tasks.test {
    inputs.file(tasks.war.flatMap { it.archiveFile })
    systemProperty("example.war", tasks.war.get().archiveFile.get().asFile.absolutePath)
    systemProperty("payara.jar", payaraMicro.singleFile.absolutePath)
}

// Prefer the WAR's H2 version over Payara's bundled copy.
tasks.war {
    from("../timebill-common/src/main/webapp/WEB-INF/glassfish-web.xml") { into("WEB-INF") }
}

tasks.register<Exec>("runPayara") {
    group = "application"
    description = "Deploys the example REST service to Payara Micro."
    dependsOn(tasks.war)
    val file = providers.gradleProperty("storeFile").getOrElse(layout.buildDirectory.file("notes.mv").get().asFile.absolutePath)
    commandLine(File(System.getProperty("java.home"), "bin/java"), "-Dhardgraph.file=$file", "-jar", payaraMicro.singleFile.absolutePath,
        "--nocluster", "--contextroot", "/", "--port", providers.gradleProperty("httpPort").getOrElse("8080"),
        "--deploy", tasks.war.get().archiveFile.get().asFile.absolutePath)
}
