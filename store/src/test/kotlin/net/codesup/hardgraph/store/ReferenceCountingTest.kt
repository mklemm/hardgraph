/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.store.MVStoreByteStoreTest.GraphBranch
import net.codesup.hardgraph.store.MVStoreByteStoreTest.GraphRoot
import net.codesup.hardgraph.store.MVStoreByteStoreTest.Message
import org.junit.jupiter.api.io.TempDir

/** Verifies root pins, shared reference counts, immutable retries and rollback. */
class ReferenceCountingTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun persistsRootPinsPerRevisionAndRollsBackPinChanges() {
        val file = directory.resolve("root-pins.mv")
        val missingId = VersionId(UUID.randomUUID())
        val (branchId, storedChildId) = MVStoreByteStore(file).use { store ->
            val objects = store.objectStore { referenceClass(GraphBranch::class) }
            val (branchId, storedChildId) = objects.session().use { session ->
                val rootId = session.put(GraphBranch(Message("child")))
                val child = session.get(rootId, GraphBranch::class).leaf
                val storedChildId = objects.classRegistry.layoutFor(Message::class).identityManager.obtainId(child)
                assertTrue(session.isPinned(rootId))
                assertFalse(session.isPinned(storedChildId))
                assertTrue(session.pin(storedChildId))
                assertFalse(session.pin(storedChildId))
                assertSame(child, session.get(storedChildId, Message::class))
                session.commit()
                rootId to storedChildId
            }
            objects.session().use { session ->
                assertTrue(session.unpin(storedChildId))
                assertFalse(session.unpin(storedChildId))
                assertFalse(session.isPinned(storedChildId))
                session.rollback()
            }
            branchId to storedChildId
        }

        MVStoreByteStore(file).use { store ->
            val objects = store.objectStore()
            val newChildId = storedChildId.next()
            objects.session().use { session ->
                assertTrue(session.isPinned(branchId))
                assertTrue(session.isPinned(storedChildId))
                session.put(newChildId, Message("new revision"), topLevel = false)
                assertFalse(session.isPinned(newChildId))
                assertTrue(session.unpin(storedChildId))
                assertFailsWith<NoSuchElementException> { session.pin(missingId) }
                assertFailsWith<NoSuchElementException> { session.unpin(missingId) }
                session.commit()
            }
            objects.session().use { session ->
                assertFalse(session.isPinned(storedChildId))
                assertFalse(session.isPinned(newChildId))
                assertEquals(Message("child"), session.get(branchId, GraphBranch::class).leaf)
            }
        }
    }

    @Test
    fun referencedLeafSurvivesIdenticalAndConflictingRawRetriesAfterReopen() {
        val file = directory.resolve("immutable-leaf.mv")
        val leaf = Message("original")
        val (leafId, parentId) = MVStoreByteStore(file).use { bytes ->
            bytes.objectStore { referenceClass<GraphBranch>() }.session().use { session ->
                val leafId = session.put(leaf)
                val parentId = session.put(GraphBranch(leaf))
                session.commit()
                leafId to parentId
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.session().use { session ->
                val record = session.load(leafId)
                assertEquals(1L, record.incomingReferences)
                session.store(leafId, record.type, record.bytes.copyOf())
                assertFailsWith<IllegalStateException> { session.store(leafId, record.type, byteArrayOf()) }
                val parent = session.load(parentId)
                assertFailsWith<IllegalStateException> { session.store(leafId, parent.type, record.bytes) }
                // The raw API supplies zero outgoing edges, even when type and payload match.
                assertFailsWith<IllegalStateException> { session.store(parentId, parent.type, parent.bytes) }
                session.commit()
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.objectStore().session().use { session ->
                val restored = session.get(parentId, GraphBranch::class).leaf
                assertEquals(leaf, restored)
                assertSame(restored, session.get(leafId, Message::class))
                assertTrue(session.isPinned(leafId))
                assertEquals(1L, session.storeSession.load(leafId).incomingReferences)
            }
        }
    }

    @Test
    fun releasesSharedChildrenOnceAcrossRollbackAndReopen() {
        val file = directory.resolve("shared-child-collection.mv")
        val first = VersionId(UUID.randomUUID())
        val second = first.next()
        val childId = VersionId(UUID.randomUUID())
        val child = Message("shared")
        MVStoreByteStore(file).use { bytes ->
            val objects = bytes.objectStore { referenceClass(GraphRoot::class) }
            objects.session().use { session ->
                session.put(childId, child, topLevel = false)
                val branch = GraphBranch(child)
                val parent = GraphRoot(branch, branch, child)
                session.put(first, parent)
                session.put(first, parent)
                session.put(second, GraphRoot(branch, branch, child))
                session.delete(childId)
                // Two direct edges and one edge from the shared branch.
                assertEquals(3L, session.storeSession.load(childId).incomingReferences)
                session.commit()
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.objectStore().session().use { session ->
                session.delete(first)
                session.delete(first)
                assertEquals(2L, session.storeSession.load(childId).incomingReferences)
                session.rollback()
            }
            bytes.objectStore().session().use { session ->
                assertEquals(3L, session.storeSession.load(childId).incomingReferences)
                session.delete(first)
                session.delete(first)
                session.commit()
            }
        }
        MVStoreByteStore(file).use { bytes ->
            val objects = bytes.objectStore()
            objects.session().use { session ->
                assertEquals(null, session.find(first, GraphRoot::class))
                val surviving = session.get(second, GraphRoot::class)
                assertSame(surviving.direct, surviving.left.leaf)
                assertEquals(2L, session.storeSession.load(childId).incomingReferences)
                session.delete(second)
                assertEquals(null, session.find(childId, Message::class))
                session.rollback()
            }
            objects.session().use { session ->
                assertEquals(child, session.get(second, GraphRoot::class).direct)
                session.delete(second)
                session.commit()
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.session().use { session ->
                assertTrue(session.queryBytes { _, _, _ -> true }.isEmpty())
            }
        }
    }

    @Test
    fun failedEdgeInsertionCanBeCaughtWithoutCommittingPartialCounts() {
        val file = directory.resolve("missing-edge.mv")
        val type = StoredType(VersionId(UUID.randomUUID()))
        val target = VersionId(UUID.randomUUID())
        val source = VersionId(UUID.randomUUID())
        val missing = VersionId(UUID.randomUUID())
        MVStoreByteStore(file).use { bytes ->
            bytes.session().use { session ->
                session.insert(target, type, byteArrayOf())
                assertFailsWith<IllegalStateException> {
                    session.insert(source, type, byteArrayOf(), hardReferences = listOf(target, missing))
                }
                session.commit()
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.session().use { session ->
                assertEquals(0L, session.load(target).incomingReferences)
                assertFailsWith<NoSuchElementException> { session.load(source) }
            }
        }
    }

    @Test
    fun pinnedChildSurvivesLastParentUntilExplicitDelete() {
        val file = directory.resolve("pinned-child-collection.mv")
        val childId = VersionId(UUID.randomUUID())
        val parentId = MVStoreByteStore(file).use { bytes ->
            bytes.objectStore { referenceClass(GraphBranch::class) }.session().use { session ->
                val child = Message("pinned")
                session.put(childId, child, topLevel = false)
                val parent = session.put(GraphBranch(child))
                session.pin(childId)
                session.delete(parent)
                assertEquals(0L, session.storeSession.load(childId).incomingReferences)
                session.commit()
                parent
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.objectStore().session().use { session ->
                assertEquals(null, session.find(parentId, GraphBranch::class))
                assertTrue(session.isPinned(childId))
                assertEquals(Message("pinned"), session.get(childId, Message::class))
                session.delete(childId)
                session.delete(childId)
                assertEquals(null, session.find(childId, Message::class))
                session.commit()
            }
        }
    }
}
