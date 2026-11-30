/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.tasks.JavaExec
import org.gradle.api.tasks.SourceSet
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.gradle.jvm.toolchain.JavaToolchainService
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.named
import org.gradle.kotlin.dsl.register
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

/** Compile the shared model normally, then publish the enhanced directory as the source set output. */
fun Project.enhanceTimebill(sourceSet: SourceSet, compileTaskName: String) {
    val compile = tasks.named<KotlinCompile>(compileTaskName)
    val input = compile.flatMap { it.destinationDirectory }
    val output = layout.buildDirectory.dir("enhanced-classes/${sourceSet.name}")
    val tool = rootProject.layout.projectDirectory.file("tools/LazyReferenceEnhancer.java")
    val manifest = rootProject.layout.projectDirectory.file("timebill-fixture/lazy-references.txt")
    val toolchains = extensions.getByType<JavaToolchainService>()

    val task = tasks.register<JavaExec>(sourceSet.getTaskName("enhance", "Timebill")) {
        javaLauncher.set(toolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(25))
        })
        mainClass.set(tool.asFile.absolutePath)
        dependsOn(compile)
        inputs.files(tool, manifest)
        inputs.dir(input)
        outputs.dir(output)
        argumentProviders.add {
            listOf(manifest.asFile.absolutePath, input.get().asFile.absolutePath, output.get().asFile.absolutePath)
        }
        doFirst { output.get().asFile.deleteRecursively() }
    }
    tasks.named(sourceSet.classesTaskName) { dependsOn(task) }
    tasks.named<Jar>(sourceSet.jarTaskName) {
        // Kotlin can contribute its compiler directory directly to the JAR as well.
        eachFile {
            if (file.toPath().startsWith(input.get().asFile.toPath())) exclude()
        }
    }
    (sourceSet.output.classesDirs as ConfigurableFileCollection).apply {
        setFrom(output, tasks.named<JavaCompile>(sourceSet.compileJavaTaskName).flatMap { it.destinationDirectory })
        builtBy(task)
    }
}
