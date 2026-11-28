/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
plugins {
    id("buildsrc.convention.kotlin-jvm")
    war
}

val distribution by configurations.creating
val wildflyVersion = "42.0.0.Final"
dependencies {
    implementation(project(":jta")) { exclude(group = "jakarta.transaction", module = "jakarta.transaction-api") }
    runtimeOnly(project(":mvstore"))
    compileOnly("jakarta.platform:jakarta.jakartaee-api:11.0.0")
    testImplementation(kotlin("test"))
    distribution("org.wildfly:wildfly-dist:$wildflyVersion@zip")
}

val server = layout.buildDirectory.dir("server")
val installWildFly by tasks.registering(Sync::class) {
    from(zipTree(distribution.singleFile))
    into(server)
}

tasks.test {
    dependsOn(installWildFly, tasks.war)
    inputs.file(tasks.war.flatMap { it.archiveFile })
    inputs.property("wildflyVersion", wildflyVersion)
    systemProperty("wildfly.home", server.get().dir("wildfly-$wildflyVersion").asFile.absolutePath)
    systemProperty("fixture.war", tasks.war.get().archiveFile.get().asFile.absolutePath)
}

// Make the JDK types registered by the standard Hardgraph model visible to the deployment.
tasks.war {
    manifest.attributes("Dependencies" to "jdk.httpserver,jdk.compiler,java.desktop,java.management,java.scripting")
}
