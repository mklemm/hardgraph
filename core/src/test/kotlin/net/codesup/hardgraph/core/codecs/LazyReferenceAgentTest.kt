/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import java.io.File

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.reflect.full.primaryConstructor
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.codesup.hardgraph.core.meta.ClassRegistry
import net.codesup.hardgraph.core.meta.persistent.StoredClassRegistry
import net.codesup.hardgraph.core.store.ByteStore
import net.codesup.hardgraph.core.store.ByteStoreSession
import net.codesup.hardgraph.core.store.ObjectStore
import net.codesup.hardgraph.core.store.StorePartition
import net.codesup.hardgraph.core.store.VersionId
import org.junit.jupiter.api.io.TempDir

class LazyReferenceAgentTest {
    @TempDir lateinit var directory: Path

    private val java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
    private val name = AgentFixtureOwner::class.java.name
    private val classEntry = name.replace('.', '/') + ".class"
    private val bytes get() = AgentFixtureOwner::class.java.classLoader.getResourceAsStream(classEntry)!!.use { it.readAllBytes() }
    private val manifest = "META-INF/lazy-references.txt"
    private val manifestText get() = "$name#legacyTarget\n"

    @Test
    fun startupAgentMatchesBuildTimeEnhancementOnUnenhancedJar() {
        val jar = modelJar("original.jar", includeManifest = true)
        val enhanced = directory.resolve("enhanced.jar")
        val offline = launch(java, System.getProperty("hardgraph.lazyEnhancer"), jar.toString(), enhanced.toString())
        assertEquals(0, offline.exit, offline.output)
        val buildTime = fork(enhanced, agent = false, expectEnhancement = true)
        val loadTime = fork(jar, agent = true, expectEnhancement = true)
        assertEquals(0, buildTime.exit, buildTime.output)
        assertEquals(0, loadTime.exit, loadTime.output)
        fun summary(output: String) = output.lineSequence().single { it.startsWith("MODEL ") }
        assertEquals(summary(buildTime.output), summary(loadTime.output))
        val alreadyEnhanced = fork(enhanced, agent = true, expectEnhancement = true)
        assertEquals(0, alreadyEnhanced.exit, alreadyEnhanced.output)
        assertFalse(alreadyEnhanced.output.contains("Cannot enhance"))
    }

    @Test
    fun agentWarnsAndLeavesUnlistedOriginUnchanged() {
        val jar = modelJar("no-manifest.jar", includeManifest = false)
        val run = fork(jar, agent = true, expectEnhancement = false)
        assertEquals(0, run.exit, run.output)
        assertTrue(run.output.lineSequence().any {
            it.contains("No $manifest") && it.contains(jar.fileName.toString())
        }, run.output)
    }

    @Test
    fun explicitAgentManifestCanEnableAnOriginWithoutAnEmbeddedManifest() {
        val jar = modelJar("external-manifest.jar", includeManifest = false)
        val explicit = directory.resolve("manifest.txt").also { it.writeText(manifestText) }
        val run = fork(jar, agent = true, expectEnhancement = true, explicitManifest = explicit)
        assertEquals(0, run.exit, run.output)
    }

    @Test
    fun agentReportsInvalidManifestThroughLoggingProvider() {
        val jar = modelJar("invalid-manifest.jar", includeManifest = false)
        val explicit = directory.resolve("invalid.txt").also { it.writeText("invalid entry") }
        val run = fork(jar, agent = true, expectEnhancement = false, explicitManifest = explicit)
        assertEquals(0, run.exit, run.output)
        assertContains(run.output, "SEVERE: Could not read the configured manifest")
        assertContains(run.output, "Expected binary.class.Name#property")
    }

    @Test
    fun agentReportsRejectedClassTransformationThroughLoggingProvider() {
        val jar = modelJar("unsupported-property.jar", includeManifest = false)
        val explicit = directory.resolve("unsupported.txt").also { it.writeText("$name#unknownProperty") }
        val run = fork(jar, agent = true, expectEnhancement = false, explicitManifest = explicit)
        assertEquals(0, run.exit, run.output)
        assertContains(run.output, "SEVERE: Cannot enhance ${name.replace('.', '/')}")
        assertContains(run.output, "manifest properties must have constructor backing fields")
    }

    @Test
    fun commandLineUsesResourceManifestOrFailsWithoutCreatingOutput() {
        val input = directory.resolve("classes")
        input.resolve(classEntry).also { it.parent.createDirectories(); it.writeBytes(bytes) }
        val output = directory.resolve("enhanced-classes")
        val tool = System.getProperty("hardgraph.lazyEnhancer")
        val explicit = directory.resolve("absent.txt")
        val missing = launch(java, tool, explicit.toString(), input.toString(), output.toString())
        assertTrue(missing.exit != 0)
        assertContains(missing.output, "No lazy-reference manifest found")
        assertFalse(Files.exists(output))

        input.resolve(manifest).also { it.parent.createDirectories(); it.writeText(manifestText) }
        val fallback = launch(java, tool, explicit.toString(), input.toString(), output.toString())
        assertEquals(0, fallback.exit, fallback.output)
        assertFalse(bytes.contentEquals(Files.readAllBytes(output.resolve(classEntry))))
    }

    private fun modelJar(filename: String, includeManifest: Boolean): Path =
        directory.resolve(filename).also { path ->
            JarOutputStream(Files.newOutputStream(path)).use { jar ->
                jar.putNextEntry(JarEntry(classEntry))
                jar.write(bytes)
                jar.closeEntry()
                if (includeManifest) {
                    jar.putNextEntry(JarEntry(manifest))
                    jar.write(manifestText.encodeToByteArray())
                    jar.closeEntry()
                }
            }
        }

    private fun fork(model: Path, agent: Boolean, expectEnhancement: Boolean, explicitManifest: Path? = null): Result {
        val classpath = model.toString() + File.pathSeparator + System.getProperty("hardgraph.lazyAgent.testClasspath")
        val options = if (agent) {
            val option = "-javaagent:${System.getProperty("hardgraph.lazyAgent")}"
            listOf(if (explicitManifest == null) option else "$option=$explicitManifest")
        } else emptyList()
        return launch(*(listOf(java) + options + listOf("-Duser.language=en", "-Duser.country=US", "-cp", classpath, AgentFixtureMain::class.java.name,
            model.toString(), expectEnhancement.toString())).toTypedArray())
    }

    private data class Result(val exit: Int, val output: String)

    private fun launch(vararg command: String): Result {
        val log = Files.createTempFile(directory, "fork-", ".log")
        val process = ProcessBuilder(*command).redirectErrorStream(true).redirectOutput(log.toFile()).start()
        try {
            assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Forked JVM timed out")
            return Result(process.exitValue(), Files.readString(log))
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor()
        }
    }
}

data class AgentFixtureOwner(val legacyTarget: LazyFixtureTarget)

object AgentFixtureMain {
    @JvmStatic
    fun main(args: Array<String>) {
        // Touch the class before any registry is constructed and ensure it came from the test JAR.
        val model = AgentFixtureOwner::class
        assertEquals(Path.of(args[0]).toRealPath(), Path.of(model.java.protectionDomain.codeSource.location.toURI()).toRealPath())
        val enhanced = args[1].toBooleanStrict()
        assertEquals(enhanced, model.java.declaredConstructors.any { it.isSynthetic })
        if (!enhanced) return

        val primary = requireNotNull(model.primaryConstructor)
        val target = LazyFixtureTarget("from an existing record")
        assertEquals(target, primary.call(target).legacyTarget)
        val original = ClassRegistry.build { referenceClasses(LazyFixturePrevious::class, LazyFixtureTarget::class) }
        val memory = MemoryStore()
        val reads = mutableListOf<VersionId>()
        val bytes = object : ByteStore by memory {
            override fun session(): ByteStoreSession {
                val delegate = memory.session()
                return object : ByteStoreSession by delegate {
                    override fun load(id: VersionId, partition: StorePartition) =
                        delegate.load(id, partition).also { if (partition == StorePartition.Objects) reads += id }
                }
            }
        }
        val writer = ObjectStore(bytes, original, original.createCodecs())
        val (record, targetId) = writer.session().use { session ->
            val targetId = session.put(target)
            val record = session.put(LazyFixturePrevious(target))
            session.commit()
            record to targetId
        }
        val history = StoredClassRegistry(original.classes.map { checkNotNull(it.updatedVersion) })
        for (lazy in listOf(true, false)) {
            val registry = ClassRegistry.fromStored(history) {
                referenceClass(model) {
                    readAlias(LazyFixturePrevious::class.java.name)
                    property(AgentFixtureOwner::legacyTarget) { lazyResolution(lazy) }
                }
                referenceClass<LazyFixtureTarget>()
            }
            val store = ObjectStore(bytes, registry, registry.createCodecs())
            reads.clear()
            val owner = store.session().use { it.get(record, model) }
            assertEquals(if (lazy) listOf(record) else listOf(record, targetId), reads)
            if (lazy) {
                val failure = runCatching { owner.legacyTarget }.exceptionOrNull()
                assertTrue(failure is IllegalStateException && failure.message.orEmpty().contains("session closed"))
                reads.clear()
                store.session().use {
                    val loaded = it.get(record, model)
                    assertEquals(listOf(record), reads)
                    assertEquals(target, loaded.legacyTarget)
                    assertEquals(listOf(record, targetId), reads)
                }
            } else {
                assertEquals(target, owner.legacyTarget)
                val fields = registry.layoutFor(model).propertyLayouts.map { it.storedName to it.type.typeKind }
                println("MODEL ${primary.parameters.map { it.name to it.type }} $fields")
            }
        }
    }
}
