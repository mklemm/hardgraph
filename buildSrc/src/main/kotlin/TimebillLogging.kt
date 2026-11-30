/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.tasks.WriteProperties
import org.gradle.kotlin.dsl.register

/** Keep the server at INFO and let the Hardgraph category opt into more detail. */
fun Project.timebillLogging() = tasks.register<WriteProperties>("timebillLogging") {
    val level = providers.gradleProperty("hardgraphLogLevel").orElse("INFO").map {
        when (it.uppercase()) {
            "INFO" -> "INFO"
            "DEBUG" -> "FINE"
            "TRACE" -> "FINEST"
            else -> throw GradleException("hardgraphLogLevel must be INFO, DEBUG, or TRACE")
        }
    }
    destinationFile.set(layout.buildDirectory.file("timebill-logging.properties"))
    property("handlers", "java.util.logging.ConsoleHandler")
    property("java.util.logging.ConsoleHandler.level", "FINEST")
    property(".level", "INFO")
    property("net.codesup.hardgraph.level", level)
}
