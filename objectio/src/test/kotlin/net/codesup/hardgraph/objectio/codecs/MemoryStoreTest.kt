/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import java.util.UUID
import kotlin.test.*
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.VersionId

/** Verifies commit-time revision checks in the in-memory byte-store fixture. */
class MemoryStoreTest {
    @Test
    fun failedSweepRollsBackRemovalsAndReleasesMaintenanceAccess() {
        val survivor = VersionId(UUID.randomUUID())
        val garbage = VersionId(UUID.randomUUID())
        val type = StoredType(VersionId(UUID.randomUUID()))
        val rows = mutableMapOf(
            survivor to StoredObject(type, byteArrayOf(), pinned = true),
            garbage to StoredObject(type, byteArrayOf(), hardReferences = listOf(garbage, survivor)),
        )
        val bytes = MemoryStore(rows)
        val failure = assertFailsWith<IllegalStateException> { bytes.collectGarbage() }
        assertContains(failure.message.orEmpty(), "Invalid reference count")
        bytes.session().use { session ->
            assertEquals(listOf(garbage, survivor), session.load(garbage).hardReferences)
            assertEquals(0L, session.load(survivor).incomingReferences)
        }
        rows[survivor] = rows.getValue(survivor).copy(incomingReferences = 1)
        assertEquals(1L, bytes.collectGarbage())
        assertEquals(0L, rows.getValue(survivor).incomingReferences)
    }

    @Test
    fun overlappingRawInsertsPreserveTheWinningLeafAndItsBookkeeping() {
        val bytes = MemoryStore()
        val id = VersionId(UUID.randomUUID())
        val type = StoredType(VersionId(UUID.randomUUID()))
        val payload = byteArrayOf(42)
        bytes.session().use { identical ->
            bytes.session().use { conflicting ->
                identical.store(id, type, payload)
                conflicting.store(id, type, byteArrayOf(0))
                bytes.session().use { winner ->
                    winner.store(id, type, payload)
                    winner.setPinned(id, true)
                    winner.insert(id.next(), type, byteArrayOf(), hardReferences = listOf(id))
                    winner.commit()
                }
                identical.commit()
                assertFailsWith<IllegalStateException> { conflicting.commit() }
            }
        }
        bytes.session().use { session ->
            val leaf = session.load(id)
            assertContentEquals(payload, leaf.bytes)
            assertTrue(leaf.pinned)
            assertEquals(1L, leaf.incomingReferences)
        }
    }
}
