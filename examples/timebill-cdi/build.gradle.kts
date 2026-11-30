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
    implementation(project(":jta")) { exclude(group = "jakarta.transaction", module = "jakarta.transaction-api") }
    implementation(project(":maintenance"))
    runtimeOnly(project(":mvstore"))
    runtimeOnly(libs.slf4jJul)
    compileOnly("jakarta.platform:jakarta.jakartaee-api:11.0.0")
    testImplementation(kotlin("test"))
    testImplementation("jakarta.platform:jakarta.jakartaee-api:11.0.0")
    payaraMicro("fish.payara.extras:payara-micro:7.2026.10") { isTransitive = false }
}

// Reuse the immutable fixture model without deploying its JPA persistence unit.
enhanceTimebill(sourceSets.main.get(), "compileKotlin")

kotlin.sourceSets.main {
    kotlin.srcDir("../timebill-common/src/main/kotlin")
    kotlin.srcDir(project(":timebill-fixture").file("src/testFixtures/kotlin"))
    kotlin.include("net/codesup/hardgraph/example/**", "net/codesup/hardgraph/timebill/model/**",
        "net/codesup/hardgraph/timebill/TimebillStore.kt", "com/kscs/timebill/model/InvoiceMailState.kt")
}

tasks.war { webAppDirectory.set(file("../timebill-common/src/main/webapp")) }

val loggingConfig = timebillLogging()
tasks.register<Exec>("runPayara") {
    val config = loggingConfig.flatMap { it.destinationFile }
    inputs.file(config)
    group = "application"
    description = "Serves the Hardgraph schema browser with Payara Micro."
    dependsOn(tasks.war)
    // Launch as an executable JAR so the JVM honors Payara's manifest module-access options.
    val file = providers.gradleProperty("storeFile").getOrElse(layout.buildDirectory.file("demo/timebill.mv").get().asFile.absolutePath)
    commandLine(File(System.getProperty("java.home"), "bin/java"), "-Dhardgraph.file=$file", "-jar", payaraMicro.singleFile.absolutePath, "--nocluster", "--contextroot", "/",
        "--logProperties", config.get().asFile.absolutePath,
        "--port", providers.gradleProperty("httpPort").getOrElse("8080"),
        "--deploy", tasks.war.get().archiveFile.get().asFile.absolutePath)
}

// Deploy the actual application with one additional, test-only transactional resource.
val rollbackTestWar by tasks.registering(Zip::class) {
    archiveFileName.set("rollback-test.war")
    destinationDirectory.set(layout.buildDirectory.dir("test-deployment"))
    dependsOn(tasks.war)
    from(zipTree(tasks.war.get().archiveFile.get().asFile))
    into("WEB-INF/classes") {
        from(sourceSets.test.get().output.classesDirs)
        include("**/rollback/WorkspaceRollbackResource.class")
    }
}

tasks.test {
    inputs.file(rollbackTestWar.flatMap { it.archiveFile })
    inputs.files(payaraMicro)
    systemProperty("rollback.war", rollbackTestWar.get().archiveFile.get().asFile.absolutePath)
    systemProperty("payara.jar", payaraMicro.singleFile.absolutePath)
}
