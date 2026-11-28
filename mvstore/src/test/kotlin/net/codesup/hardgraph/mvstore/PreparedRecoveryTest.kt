/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.store.*
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.nio.file.Files
import jdk.jfr.Recording
import jdk.jfr.consumer.RecordingFile
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.test.*

/** Verifies storage-level coordinator decisions in independent processes without graceful shutdown. */
class PreparedRecoveryTest {
    @TempDir lateinit var directory: Path

    data class Leaf(val value: String = "")
    data class Root(val leaf: Leaf)

    companion object {
        private val branch = PreparedBranchId(-77, byteArrayOf(7, 0, -1), byteArrayOf(3, -2))
        private val key = IndexKey.text("sample")
        private val rootId = VersionId(UUID(0, 17), UUID(0x7000, Long.MIN_VALUE))

        private fun model(bytes: MVStoreByteStore, changeLeaf: Boolean = false) = bytes.objectStore {
            referenceClass<Leaf> {
                if (changeLeaf) property(Leaf::value) { transient() }
            }
            referenceClass<Root>()
            indexProvider(ProviderId("leaf"), Leaf::class, ProviderId("text")) { listOf(key) }
        }

        @JvmStatic fun main(args: Array<String>) {
            val bytes = MVStoreByteStore(Path.of(args[0]), forceOnCommit = false)
            when (args[1]) {
                "prepare" -> {
                    val store = model(bytes)
                    store.createIndex("leaves", ProviderId("leaf"))
                    val session = store.session()
                    session.put(rootId, Root(Leaf("pending")))
                    check(session.prepare(branch))
                }
                "commit" -> check(bytes.commitPrepared(branch))
                "rollback" -> check(bytes.rollbackPrepared(branch))
                else -> error("Unexpected decision")
            }
            Runtime.getRuntime().halt(37)
        }
    }

    private fun crash(file: Path, operation: String) {
        val log = directory.resolve("$operation.log").toFile()
        val process = ProcessBuilder(Path.of(System.getProperty("java.home"), "bin/java").toString(),
            "-cp", System.getProperty("hardgraph.crashTestClasspath"), javaClass.name, file.toString(), operation)
            .redirectErrorStream(true).redirectOutput(log).start()
        try {
            assertTrue(process.waitFor(45, TimeUnit.SECONDS), "Timed out during $operation")
            assertEquals(37, process.exitValue(), log.readText())
        } finally {
            if (process.isAlive) process.destroyForcibly().waitFor()
        }
    }

    @Test fun commitAfterCrash() = recover("commit")
    @Test fun rollbackAfterCrash() = recover("rollback")

    private fun recover(decision: String) {
        val file = directory.resolve("prepared.mv")
        crash(file, "prepare")
        MVStoreByteStore(file).use { bytes ->
            assertEquals(setOf(branch), bytes.preparedBranches())
            assertFailsWith<IllegalStateException> { bytes.collectGarbage() }
            assertFailsWith<IllegalStateException> { bytes.dropIndex("leaves") }
            bytes.session().use { reader ->
                assertNull(reader.probeType(rootId))
                assertNull(reader.schemaHead(Root::class.java.name))
                assertTrue(reader.lookupIndex("leaves", key).isEmpty())
                val current = assertNotNull(reader.schemaHead(Leaf::class.java.name))
                assertFailsWith<IllegalStateException> {
                    reader.advanceSchemaHead(Leaf::class.java.name, current, current.next())
                }
            }
            val competing = model(bytes, changeLeaf = true)
            assertNotNull(competing.classRegistry.layoutFor(Leaf::class).updatedVersion)
            assertFailsWith<IllegalStateException> { competing.publishSchema() }
        }
        // Phase two needs only the branch ID, and its result must survive another abrupt exit.
        crash(file, decision)
        MVStoreByteStore(file).use { bytes ->
            assertTrue(bytes.preparedBranches().isEmpty())
            assertFalse(bytes.commitPrepared(branch))
            assertFalse(bytes.rollbackPrepared(branch))
            bytes.session().use { reader ->
                if (decision == "commit") {
                    val root = reader.load(rootId)
                    assertTrue(root.pinned)
                    val leaf = root.hardReferences.single()
                    assertEquals(1L, reader.load(leaf).incomingReferences)
                    assertEquals(listOf(leaf), reader.lookupIndex("leaves", key))
                    assertEquals(root.type.typeId, reader.schemaHead(Root::class.java.name))
                    model(bytes).session().use { assertEquals(Root(Leaf("pending")), it.get(rootId, Root::class)) }
                } else {
                    assertNull(reader.probeType(rootId))
                    assertTrue(reader.queryBytes { _, _, _ -> true }.isEmpty())
                    assertNull(reader.schemaHead(Root::class.java.name))
                    assertTrue(reader.lookupIndex("leaves", key).isEmpty())
                }
            }
            val competing = model(bytes, changeLeaf = true)
            val proposed = assertNotNull(competing.classRegistry.layoutFor(Leaf::class).updatedVersion)
            competing.publishSchema()
            assertEquals(proposed.id, bytes.readSchema().latest(Leaf::class.java.name)?.id)
            bytes.dropIndex("leaves")
        }
    }

    @Test fun prepareAndBothDecisionsForceAnUnforcedStore() {
        val file = directory.resolve("forces.mv")
        val other = PreparedBranchId(branch.formatId, branch.globalId, byteArrayOf(0))
        MVStoreByteStore(file, forceOnCommit = false).use { bytes ->
            fun countForces(operation: String, action: () -> Unit): Int {
                val events = directory.resolve("$operation.jfr")
                Recording().use { recording ->
                    recording.enable("jdk.FileForce").withoutThreshold().withoutStackTrace()
                    recording.start()
                    action()
                    recording.stop()
                    recording.dump(events)
                }
                return RecordingFile.readAllEvents(events).count {
                    it.eventType.name == "jdk.FileForce" && Files.isSameFile(file, Path.of(it.getString("path")))
                }
            }
            assertEquals(2, countForces("prepare") {
                for ((branchId, rowId) in listOf(branch to rootId, other to rootId.next())) {
                    bytes.session().use {
                        it.store(rowId, StoredType(rootId), byteArrayOf(7))
                        assertTrue(it.prepare(branchId))
                    }
                }
            })
            assertEquals(setOf(branch, other), bytes.preparedBranches())
            assertEquals(1, countForces("commit") { assertTrue(bytes.commitPrepared(branch)) })
            assertEquals(1, countForces("rollback") { assertTrue(bytes.rollbackPrepared(other)) })
        }
    }

    @Test fun readOnlyDuplicateAndStalePrepares() {
        MVStoreByteStore(directory.resolve("live.mv")).use { bytes ->
            bytes.session().use { assertFalse(it.prepare(branch)) }
            assertTrue(bytes.preparedBranches().isEmpty())
            bytes.session().use {
                it.expectSchemaHead(rootId, "obsolete")
                assertFailsWith<IllegalStateException> { it.prepare(branch) }
            }
            val type = StoredType(rootId)
            bytes.session().use {
                it.store(rootId, type, byteArrayOf(1))
                assertTrue(it.prepare(branch))
            }
            val duplicate = rootId.next()
            bytes.session().use {
                it.store(duplicate, type, byteArrayOf(2))
                assertFailsWith<IllegalArgumentException> { it.prepare(branch) }
            }
            assertTrue(bytes.commitPrepared(branch))
            bytes.session().use {
                assertNotNull(it.probeType(rootId))
                assertNull(it.probeType(duplicate))
                it.expectSchemaHead(rootId, "obsolete")
                it.store(duplicate, type, byteArrayOf(3))
                assertFailsWith<IllegalStateException> { it.prepare(branch) }
            }
            assertTrue(bytes.preparedBranches().isEmpty())
        }
    }
}
