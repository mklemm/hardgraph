/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

import org.gradle.api.component.AdhocComponentWithVariants
import org.jetbrains.dokka.gradle.DokkaExtension

plugins {
    base
    id("org.jetbrains.dokka") version "2.2.0" apply false
    id("org.jreleaser") version "1.20.0"
}

// Keys are local Gradle project names. Values are the artifactIds published to Maven.
val artifactIds = mapOf(
    "core" to "hardgraph-core",
    "mvstore-api" to "hardgraph-mvstore-api",
    "jta" to "hardgraph-jta",
    "maintenance" to "hardgraph-maintenance",
    "hardgraph-web" to "hardgraph-web",
    "mvstore" to "hardgraph-mvstore",
    "hardgraph-mvstore-se-bom" to "hardgraph-mvstore-se-bom",
).mapValues { (module, defaultId) ->
    providers.gradleProperty("artifactId.$module").getOrElse(defaultId)
}
require(artifactIds.values.distinct().size == artifactIds.size) { "Published Maven artifactIds must be unique" }
val bom = "hardgraph-mvstore-se-bom"
val releaseVersion = providers.gradleProperty("releaseVersion").get()
val publishGitHubRelease = providers.gradleProperty("githubRelease").map { it.toBooleanStrict() }.getOrElse(false)
val repositoryUrl = "https://github.com/mklemm/hardgraph"
val stagingPath = "build/staging-deploy/$releaseVersion"

group = "net.codesup.hardgraph"
allprojects { version = releaseVersion }

configure(artifactIds.keys.map { project(":$it") }) {
    group = rootProject.group
    apply(plugin = "maven-publish")
    val publishedId = artifactIds.getValue(name)
    val isPlatform = name == bom
    val componentName = if (isPlatform) "javaPlatform" else "java"

    val publication = extensions.getByType<PublishingExtension>().run {
        repositories.maven {
            name = "staging"
            url = rootProject.file(stagingPath).toURI()
        }
        publications.create<MavenPublication>("maven") {
            artifactId = publishedId
            pom {
                name.set("Hardgraph $publishedId")
                description.set(when (project.name) {
                    "core" -> "Hardgraph object store API, codecs and persistent schema model"
                    "mvstore-api" -> "Typed settings for the Hardgraph MVStore backend"
                    "mvstore" -> "Hardgraph storage provider for H2 MVStore"
                    "maintenance" -> "Hardgraph schema and record layout diagrams"
                    "hardgraph-web" -> "Jakarta REST resources for Hardgraph object stores"
                    "jta" -> "Hardgraph integration with Jakarta Transactions"
                    else -> "Bill of materials for local Java SE applications using Hardgraph MVStore"
                })
                url.set(repositoryUrl)
                licenses { license {
                    name.set("MIT License")
                    url.set("$repositoryUrl/blob/main/LICENSE.txt")
                    distribution.set("repo")
                } }
                developers { developer {
                    id.set("mklemm")
                    name.set("Mirko Klemm")
                    email.set("mklemm@codesup.net")
                } }
                scm {
                    connection.set("scm:git:https://github.com/mklemm/hardgraph.git")
                    developerConnection.set("scm:git:ssh://git@github.com/mklemm/hardgraph.git")
                    url.set(repositoryUrl)
                }
            }
        }
    }
    components.matching { it.name == componentName }.all { publication.from(this) }

    if (!isPlatform) {
        apply(plugin = "org.jetbrains.dokka")
        extensions.configure<DokkaExtension> {
            dokkaSourceSets.configureEach {
                jdkVersion.set(25)
            }
        }
        pluginManager.withPlugin("java") {
            extensions.getByType<JavaPluginExtension>().withSourcesJar()
        }
        val documentation = tasks.register<Jar>("publishedJavadocJar") {
            archiveClassifier.set("javadoc")
            from(tasks.named("dokkaGeneratePublicationHtml").map { it.outputs.files })
        }
        publication.artifact(documentation)
        pluginManager.withPlugin("java-test-fixtures") {
            val java = components["java"] as AdhocComponentWithVariants
            for (variant in listOf("testFixturesApiElements", "testFixturesRuntimeElements")) {
                java.withVariantsFromConfiguration(configurations[variant]) { skip() }
            }
        }
    }
}

jreleaser {
    project {
        name.set("hardgraph")
        description.set("Embedded JVM object store with immutable revisions")
        authors.add("Mirko Klemm")
        license.set("MIT")
    }
    release {
        if (publishGitHubRelease) {
            github {
                enabled.set(true)
                repoOwner.set("mklemm")
                name.set("hardgraph")
                tagName.set("v{{projectVersion}}")
                releaseName.set("Hardgraph {{projectVersion}}")
                changelog { enabled.set(false) }
                releaseNotes { enabled.set(true) }
                milestone { close.set(false) }
            }
        } else {
            generic {
                enabled.set(true)
                skipTag.set(true)
                skipRelease.set(true)
                token.set("unused")
            }
        }
    }
    signing {
        setActive("ALWAYS")
        armored.set(true)
        setMode("FILE")
        publicKey.set(System.getProperty("user.home") + "/.gnupg/public.pgp")
        secretKey.set(System.getProperty("user.home") + "/.gnupg/private.pgp")
    }
    deploy.maven.mavenCentral.create("sonatype") {
        setActive("RELEASE")
        url.set("https://central.sonatype.com/api/v1/publisher")
        stagingRepository(stagingPath)
    }
}
