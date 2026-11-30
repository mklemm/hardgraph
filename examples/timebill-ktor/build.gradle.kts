/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */
plugins {
    id("buildsrc.convention.kotlin-jvm")
    application
}

dependencies {
    implementation(project(":core"))
    implementation(project(":maintenance"))
    runtimeOnly(project(":mvstore"))
    runtimeOnly(libs.slf4jJul)
    implementation(libs.ktorServerCio)
    implementation(libs.kotlinxSerialization)
    testImplementation(kotlin("test"))
    testImplementation(libs.ktorServerTestHost)
}

enhanceTimebill(sourceSets.main.get(), "compileKotlin")

kotlin.sourceSets.main {
    kotlin.srcDir("../timebill-common/src/main/kotlin")
    kotlin.srcDir(project(":timebill-fixture").file("src/testFixtures/kotlin"))
    kotlin.include("net/codesup/hardgraph/example/ktor/**", "**/SampleWorkspace.kt", "**/TimebillBrowserStore.kt",
        "net/codesup/hardgraph/timebill/model/**", "net/codesup/hardgraph/timebill/TimebillStore.kt",
        "com/kscs/timebill/model/InvoiceMailState.kt")
}

tasks.processResources {
    from("../timebill-common/src/main/webapp") {
        include("*.html", "*.css", "*.js")
        into("browser")
    }
}

application { mainClass.set("net.codesup.hardgraph.example.ktor.TimebillApplicationKt") }
val loggingConfig = timebillLogging()
tasks.run {
    val config = loggingConfig.flatMap { it.destinationFile }
    inputs.file(config)
    jvmArgumentProviders.add { listOf("-Djava.util.logging.config.file=${config.get().asFile.absolutePath}") }
    systemProperty("hardgraph.file", providers.gradleProperty("storeFile")
        .getOrElse(layout.buildDirectory.file("demo/timebill.mv").get().asFile.absolutePath))
    systemProperty("http.port", providers.gradleProperty("httpPort").getOrElse("8080"))
}
