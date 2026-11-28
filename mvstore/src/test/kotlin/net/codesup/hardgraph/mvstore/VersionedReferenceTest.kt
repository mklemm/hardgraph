/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue
import net.codesup.hardgraph.core.meta.persistent.readPayload
import net.codesup.hardgraph.core.store.ByteStore
import net.codesup.hardgraph.core.store.ByteStoreSession
import net.codesup.hardgraph.core.store.StorePartition
import net.codesup.hardgraph.core.store.StoredObject
import net.codesup.hardgraph.core.store.StoredType
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.objectStore
import net.codesup.hardgraph.core.store.readSchema
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.GraphBranch
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.GraphRoot
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.Message
import net.codesup.hardgraph.mvstore.MVStoreByteStoreTest.VersionedLinks
import org.junit.jupiter.api.io.TempDir

/** Exercises exact and latest references, missing targets and identity preservation within a session. */
class VersionedReferenceTest {
    @TempDir
    lateinit var directory: Path

    interface Node
    data class PlainNode(val label: String) : Node
    data class NodeLinks(val abstraction: Node, val concrete: PlainNode)
    data class InterfaceLink(val node: Node)
    data class ConcreteLink(val node: PlainNode)

    @Test
    fun separateWritersShareTheTargetRevisionAcrossInterfaceAndConcreteProperties() {
        val path = directory.resolve("separate-reference-writers.mv")
        val (interfaceId, concreteId) = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { referenceClasses(InterfaceLink::class, ConcreteLink::class) }
            val shared = PlainNode("shared")
            val interfaceId = store.session().use { session ->
                session.put(InterfaceLink(shared)).also { session.commit() }
            }
            val concreteId = store.session().use { session ->
                session.put(ConcreteLink(shared)).also { session.commit() }
            }
            interfaceId to concreteId
        }

        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val targetId = bytes.session().use { records ->
                fun storedTarget(parent: VersionId): VersionId {
                    val fields = assertIs<Map<*, *>>(schema.readPayload(records.load(parent)))
                    return assertIs<VersionId>(fields["node"])
                }
                val targetId = storedTarget(interfaceId)
                assertEquals(targetId, storedTarget(concreteId))
                targetId
            }
            bytes.objectStore().session().use { reader ->
                val target = reader.get(targetId, PlainNode::class)
                assertSame(target, reader.get(interfaceId, InterfaceLink::class).node)
                assertSame(target, reader.get(concreteId, ConcreteLink::class).node)
            }
        }
    }

    @Test
    fun interfaceAndConcreteHardReferencesShareARevisionAndAReopenedInstance() {
        val path = directory.resolve("interface-and-concrete.mv")
        val (linksId, nodeId) = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { referenceClass<NodeLinks>() }
            val node = PlainNode("shared")
            val linksId = store.session().use { session ->
                session.put(NodeLinks(node, node)).also { session.commit() }
            }
            // A separate writer obtains the concrete node's ID without the graph writer's cache.
            val nodeId = store.session().use { session ->
                session.put(node, topLevel = false).also { session.commit() }
            }
            linksId to nodeId
        }

        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val record = bytes.session().use { it.load(linksId) }
            assertEquals(mapOf("abstraction" to nodeId, "concrete" to nodeId), schema.readPayload(record))

            bytes.objectStore().session().use { session ->
                val links = session.get(linksId, NodeLinks::class)
                assertSame(links.abstraction, links.concrete)
                assertSame(links.concrete, session.get(nodeId, PlainNode::class))
            }
        }
    }

    @Test
    fun resolvesHardAndSoftReferencesAcrossUnsignedUuidOrderAndReopen() {
        val file = directory.resolve("reference-versions.mv")
        val history = UUID.fromString("89abcdef-0123-4567-89ab-cdef01234567")
        val originalId = VersionId(history, UUID.fromString("7fffffff-ffff-7fff-bfff-ffffffffffff"))
        val updatedId = VersionId(history, UUID.fromString("80000000-0000-7000-8000-000000000000"))
        val lastId = updatedId.next()
        val original = Message("original")
        val updated = Message("updated")
        val key = VersionKeyType.encode(updatedId)
        assertContentEquals(
            java.util.HexFormat.of().parseHex("89abcdef0123456789abcdef0123456780000000000070008000000000000000"),
            key,
        )
        assertEquals(updatedId, VersionKeyType.decode(key))
        assertTrue(VersionKeyType().compare(VersionKeyType.encode(originalId), key) < 0)

        val holderId = MVStoreByteStore(file).use { store ->
            val objects = store.objectStore {
                referenceClass(VersionedLinks::class) {
                    property(VersionedLinks::soft) { softReference() }
                }
            }
            objects.session().use { session ->
                session.put(originalId, original)
                val id = session.put(VersionedLinks(original, original))
                assertEquals(48, session.storeSession.load(id).bytes.size)
                val links = session.get(id, VersionedLinks::class)
                assertSame(links.hard, links.soft)
                session.commit()
                id
            }
        }

        MVStoreByteStore(file).use { store ->
            val objects = store.objectStore()
            objects.session().use { writer ->
                writer.put(updatedId, updated)
                writer.put(lastId, Message("uncommitted"))
                assertEquals(lastId, writer.latestId(history))
                objects.session().use { reader -> assertEquals(originalId, reader.latestId(history)) }
                writer.rollback()
            }
            objects.session().use { writer ->
                val links = writer.get(holderId, VersionedLinks::class)
                writer.put(updatedId, updated)
                assertSame(links, writer.get(holderId, VersionedLinks::class))
                assertSame(links.hard, links.soft)
                val latest = writer.getLatest(history, Message::class)
                assertEquals(updated, latest)
                assertSame(latest, writer.get(updatedId, Message::class))
                writer.commit()
            }
            objects.session().use { writer ->
                assertFailsWith<IllegalStateException> { writer.put(updatedId, Message("overwrite")) }
                assertFailsWith<IllegalStateException> { writer.commit() }
            }
        }

        MVStoreByteStore(file).use { store ->
            val objects = store.objectStore()
            objects.session().use { session ->
                assertEquals(updatedId, session.latestId(history))
                assertEquals(updated, session.getLatest(history, Message::class))
                assertEquals(VersionedLinks(original, updated), session.get(holderId, VersionedLinks::class))
                session.delete(updatedId)
                assertEquals(originalId, session.latestId(history))
                assertEquals(null, session.latestId(UUID(0, 0)))
            }
        }
    }

    @Test
    fun resolvesExactHardReferencesWhenMultipleGraphNodeVersionsCoexist() {
        val file = directory.resolve("hard-reference-graph.mv")
        val rootId = VersionId(UUID.randomUUID())
        val branchId = VersionId(UUID.randomUUID())
        val leafId = VersionId(UUID.randomUUID())
        val leafRevision = leafId.next()
        val branchRevision = branchId.next()
        val rootRevision = rootId.next()
        val originalLeaf = Message("original")
        val revisedLeaf = Message("revised")
        val originalBranch = GraphBranch(originalLeaf)
        val revisedBranch = GraphBranch(revisedLeaf)

        MVStoreByteStore(file).use { store ->
            val objects = store.objectStore { referenceClass(GraphRoot::class) }
            objects.session().use { session ->
                session.put(leafId, originalLeaf)
                session.put(branchId, originalBranch)
                session.put(rootId, GraphRoot(originalBranch, originalBranch, originalLeaf))
                session.commit()
            }
            objects.session().use { session ->
                session.put(leafRevision, revisedLeaf)
                session.put(branchRevision, revisedBranch)
                session.put(rootRevision, GraphRoot(originalBranch, revisedBranch, revisedLeaf))
                session.commit()
            }
        }

        MVStoreByteStore(file).use { store ->
            store.objectStore().session().use { session ->
                assertEquals(branchRevision, session.latestId(branchId.objectId))
                assertEquals(leafRevision, session.latestId(leafId.objectId))

                val original = session.get(rootId, GraphRoot::class)
                assertEquals(originalLeaf, original.left.leaf)
                assertSame(original.left, original.right)
                assertSame(original.left.leaf, original.direct)

                val revised = session.get(rootRevision, GraphRoot::class)
                assertEquals(originalLeaf, revised.left.leaf)
                assertEquals(revisedLeaf, revised.right.leaf)
                assertNotSame(revised.left, revised.right)
                assertNotSame(revised.left.leaf, revised.right.leaf)
                assertSame(revised.right.leaf, revised.direct)
            }
        }
    }

    @Test
    fun findReportsBothIdsForDamagedHardReference() {
        val file = directory.resolve("dangling-reference.mv")
        val damagedId = VersionId(UUID.randomUUID())
        val childId = VersionId(UUID.randomUUID())
        MVStoreByteStore(file).use { bytes ->
            val objects = bytes.objectStore { referenceClass(GraphBranch::class) }
            objects.session().use { session ->
                val child = Message("child")
                session.put(childId, child, topLevel = false)
                val parent = session.put(GraphBranch(child))
                val record = session.storeSession.load(parent)
                // Simulate an inconsistent raw import without an outgoing edge manifest.
                session.storeSession.store(damagedId, record.type, record.bytes)
                session.delete(parent)
                session.commit()
            }
            objects.session().use { session ->
                assertEquals(null, session.find(childId, Message::class))
                val failure = assertFailsWith<NoSuchElementException> { session.find(damagedId, GraphBranch::class) }
                assertTrue(failure.message.orEmpty().contains(damagedId.toString()))
                assertTrue(failure.message.orEmpty().contains(childId.toString()))
            }
        }
    }

    @Test
    fun reusesDecodedReferencesAcrossReadsInTheSameSession() {
        MVStoreByteStore(directory.resolve("repeated-graph-reads.mv")).use { store ->
            val loads = mutableListOf<VersionId>()
            val countingStore = object : ByteStore by store {
                override fun session(): ByteStoreSession {
                    val backing = store.session()
                    return object : ByteStoreSession by backing {
                        override fun load(id: VersionId, partition: StorePartition): StoredObject {
                            if (partition == StorePartition.Objects) loads.add(id)
                            return backing.load(id, partition)
                        }
                    }
                }
            }
            val objects = countingStore.objectStore { referenceClass(GraphRoot::class) }
            val leaf = Message("shared")
            val branch = GraphBranch(leaf)
            val (firstRootId, secondRootId, leafId) = objects.session().use { session ->
                val leafId = session.put(leaf)
                val first = session.put(GraphRoot(branch, branch, leaf))
                val second = session.put(GraphRoot(branch, branch, leaf))
                session.commit()
                Triple(first, second, leafId)
            }

            loads.clear()
            objects.session().use { session ->
                val first = session.get(firstRootId, GraphRoot::class)
                assertEquals(3, loads.size)
                assertSame(first, session.get(firstRootId, GraphRoot::class))
                assertSame(first, session.find(firstRootId, GraphRoot::class))
                assertSame(first.left, first.right)
                assertSame(first.left.leaf, first.direct)
                assertSame(first.direct, session.get(leafId, Message::class))
                assertEquals(3, loads.size)

                val second = session.get(secondRootId, GraphRoot::class)
                assertNotSame(first, second)
                assertSame(first.left, second.left)
                assertSame(first.direct, second.direct)
                assertEquals(listOf(secondRootId), loads.drop(3))

                val type = StoredType(objects.classRegistry.layoutFor(GraphRoot::class).versionId)
                assertSame(first, session.findAll<GraphRoot>(type).toMap().getValue(firstRootId))
                val queried = session.query<Any> { _, id, _ -> id == firstRootId }.single().second
                assertSame(first, queried)
                assertEquals(4, loads.size)

                session.delete(leafId)
                assertSame(first.direct, session.find(leafId, Message::class))
            }
        }
    }

    @Test
    fun retriesAMissingReadAndChecksCachedTypesAcrossASessionWrite() {
        MVStoreByteStore(directory.resolve("read-write-cache.mv")).use { store ->
            val objects = store.objectStore { referenceClasses(Message::class, GraphRoot::class) }
            objects.session().use { session ->
                val id = VersionId(UUID.randomUUID())
                assertEquals(null, session.find(id, Message::class))
                session.put(id, Message("first"))
                val first = session.get(id, Message::class)
                assertFailsWith<IllegalArgumentException> { session.get(id, GraphRoot::class) }

                val secondId = session.put(id.next(), Message("second"))
                assertSame(first, session.get(id, Message::class))
                assertEquals(Message("second"), session.get(secondId, Message::class))
                session.commit()
            }
        }
    }

    @Test
    fun keepsEqualObjectsWithDifferentIdsDistinctAcrossSessions() {
        MVStoreByteStore(directory.resolve("distinct-reference-reads.mv")).use { store ->
            val objects = store.objectStore { referenceClass(GraphRoot::class) }
            val left = Message("equal")
            val right = Message("equal")
            val id = objects.session().use { session ->
                session.put(GraphRoot(GraphBranch(left), GraphBranch(right), right)).also { session.commit() }
            }

            val first = objects.session().use { it.get(id, GraphRoot::class) }
            val second = objects.session().use { it.get(id, GraphRoot::class) }
            assertEquals(first, second)
            assertNotSame(first, second)
            assertNotSame(first.direct, second.direct)
            for (graph in listOf(first, second)) {
                assertEquals(graph.left.leaf, graph.right.leaf)
                assertNotSame(graph.left.leaf, graph.right.leaf)
                assertSame(graph.right.leaf, graph.direct)
            }
        }
    }
}
