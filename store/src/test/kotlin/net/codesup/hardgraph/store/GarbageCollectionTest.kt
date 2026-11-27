/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.test.*
import net.codesup.hardgraph.objectio.store.*
import org.junit.jupiter.api.io.TempDir

/** Exercises reachability, edge accounting and exclusive maintenance against a persistent store. */
class GarbageCollectionTest {
    @TempDir lateinit var directory: Path
    data class Leaf(val name: String)
    data class Link(val target: Leaf)

    @Test
    fun removesOnlyUnreachableCyclesAndReleasesEveryEdgeToSurvivors() {
        val path = directory.resolve("cycle.mv")
        val leaf = VersionId(UUID.randomUUID())
        val a = VersionId(UUID.randomUUID())
        val b = a.next()
        val root = VersionId(UUID.randomUUID())
        MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { referenceClass<Leaf>() }
            store.session().use { session ->
                session.put(leaf, Leaf("survivor"))
                val rows = session.storeSession
                val type = rows.load(leaf).type
                fun edges(vararg children: VersionId) = StoredObject(type, byteArrayOf(), hardReferences = children.toList())
                rows.insertGraph(mapOf(a to edges(b), b to edges(a, leaf, leaf), root to edges(a)))
                rows.setPinned(root, true)
                session.commit()
            }
            assertEquals(0L, store.collectGarbage())
            store.session().use { session ->
                session.delete(root)
                assertEquals(1L, session.storeSession.load(a).incomingReferences)
                session.commit()
            }
            // Exercise the same sweep inside a transaction, then discard its removals and count updates.
            bytes.session().use { rows ->
                assertEquals(2L, rows.collectUnreachable())
                assertEquals(0L, rows.load(leaf).incomingReferences)
                rows.rollback()
            }
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.session().use { rows ->
                assertEquals(b, rows.latestId(a.objectId))
                assertEquals(2L, rows.load(leaf).incomingReferences)
            }
            assertEquals(2L, bytes.collectGarbage())
            assertEquals(0L, bytes.collectGarbage())
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore().session().use { session ->
                assertNull(session.latestId(a.objectId))
                assertEquals(0L, session.storeSession.load(leaf).incomingReferences)
                assertEquals(Leaf("survivor"), session.get(leaf, Leaf::class))
            }
        }
    }

    @Test
    fun aSoftReferenceDoesNotRetainAnUnpinnedRevision() {
        MVStoreByteStore(directory.resolve("soft.mv")).use { bytes ->
            val store = bytes.objectStore {
                referenceClass<Leaf>()
                referenceClass<Link> { property(Link::target) { softReference() } }
            }
            val leaf = Leaf("staged")
            val (id, link) = store.session().use { session ->
                val id = session.put(leaf, topLevel = false)
                val link = session.put(Link(leaf))
                session.commit()
                id to link
            }
            store.session().use { assertEquals(leaf, it.get(id, Leaf::class)) }
            assertEquals(1L, store.collectGarbage())
            bytes.session().use {
                assertNull(it.latestId(id.objectId))
                assertTrue(it.isPinned(link))
            }
        }
    }

    @Test
    fun waitsForAnOpenSessionAndObservesItsCommittedPin() {
        MVStoreByteStore(directory.resolve("maintenance.mv")).use { bytes ->
            val store = bytes.objectStore { referenceClass<Leaf>() }
            val worker = Executors.newSingleThreadExecutor()
            try {
                store.session().use { owner ->
                    val id = owner.put(Leaf("keep"), topLevel = false)
                    owner.put(Leaf("collect"), topLevel = false)
                    val started = CountDownLatch(1)
                    val collecting = worker.submit<Long> {
                        started.countDown()
                        store.collectGarbage()
                    }
                    assertTrue(started.await(5, TimeUnit.SECONDS))
                    assertFailsWith<TimeoutException> { collecting.get(100, TimeUnit.MILLISECONDS) }
                    owner.pin(id)
                    owner.commit()
                    assertEquals(1L, collecting.get(5, TimeUnit.SECONDS))
                    store.session().use { assertEquals(Leaf("keep"), it.get(id, Leaf::class)) }
                }
            } finally {
                worker.shutdownNow()
            }
        }
    }
}
