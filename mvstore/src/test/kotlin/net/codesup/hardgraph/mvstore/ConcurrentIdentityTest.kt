/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import java.nio.file.Path
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.objectStore
import org.junit.jupiter.api.io.TempDir

/** Exercises the shared default identity manager through independent MVStore transactions. */
class ConcurrentIdentityTest {
    @TempDir lateinit var directory: Path
    data class Item(val label: String)

    @Test
    fun concurrentSessionsObtainTheSameFullRevisionForOneInstance() {
        val path = directory.resolve("concurrent.mv")
        val item = Item("shared")
        val id = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { referenceClass<Item>() }
            val workers = 8
            val ready = CyclicBarrier(workers)
            val pool = Executors.newFixedThreadPool(workers)
            try {
                val lookups = List(workers) {
                    pool.submit<VersionId> {
                        store.session().use { session ->
                            val manager = session.service.classRegistry.layoutFor(Item::class).identityManager
                            ready.await(10, TimeUnit.SECONDS)
                            manager.obtainId(item)
                        }
                    }
                }
                val assigned = lookups.map { it.get(30, TimeUnit.SECONDS) }.distinct().single()
                store.session().use { session ->
                    assertEquals(assigned, session.put(item))
                    session.commit()
                }
                assigned
            } finally {
                pool.shutdownNow()
            }
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore().session().use { session -> assertEquals(item, session.get(id, Item::class)) }
        }
    }

    @Test
    fun reopeningStartsANewHistoryForTheRetainedInstanceAndRestoresTheDecodedRevisionId() {
        val path = directory.resolve("reopen.mv")
        val retained = Item("retained")
        val original = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { referenceClass<Item>() }.session().use { session ->
                session.put(retained).also { session.commit() }
            }
        }

        MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore()
            val decoded = store.session().use { it.get(original, Item::class) }
            assertEquals(retained, decoded)
            assertNotSame(retained, decoded)

            val newId = store.session().use { session ->
                val id = session.put(retained)
                assertNotEquals(original.objectId, id.objectId)
                assertEquals(original, session.put(decoded))
                session.commit()
                id
            }
            store.session().use { session ->
                assertEquals(original, session.latestId(original.objectId))
                assertEquals(newId, session.latestId(newId.objectId))
            }
        }
    }

    @Test
    fun liveInstanceKeepsItsImplicitAndExplicitIdsAcrossRollback() {
        MVStoreByteStore(directory.resolve("rollback.mv")).use { bytes ->
            val store = bytes.objectStore { referenceClass<Item>() }
            val item = Item("retry")
            val initial = store.session().use { session -> session.put(item).also { session.rollback() } }
            store.session().use { session ->
                assertNull(session.latestId(initial.objectId))
                assertEquals(initial, session.put(item))
                session.commit()
            }
            val explicit = initial.next()
            store.session().use { session -> session.put(explicit, item).also { session.rollback() } }
            store.session().use { session ->
                assertEquals(initial, session.latestId(initial.objectId))
                assertEquals(explicit, session.put(item))
                session.commit()
            }
        }
    }
}
