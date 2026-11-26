/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import java.lang.ref.Reference
import java.lang.ref.WeakReference
import kotlin.test.*
import net.codesup.hardgraph.objectio.codecs.impl.ReferenceTableIdentityManager

/** Verifies JVM identity semantics and deterministically exercises the reference-queue cleanup path. */
class ReferenceTableIdentityManagerTest {
    private data class Value(var number: Int)

    @Test
    fun equalInstancesHaveIndependentHistoriesAndMutationPreservesIdentity() {
        val manager = ReferenceTableIdentityManager<Value>()
        val first = Value(1)
        val second = first.copy()
        val firstId = manager.obtainId(first)
        val secondId = manager.obtainId(second)
        assertNotEquals(firstId.objectId, secondId.objectId)
        first.number++
        assertEquals(firstId, manager.obtainId(first))
        val next = firstId.next()
        manager.assignId(first, next)
        assertEquals(next, manager.obtainId(first))
        assertEquals(secondId, manager.obtainId(second))
    }

    @Test
    fun nextAccessRemovesEnqueuedKeysAndPreservesLiveMappings() {
        val manager = ReferenceTableIdentityManager<Any>()
        val first = Any()
        val second = Any()
        val live = Any()
        manager.obtainId(first)
        manager.obtainId(second)
        val liveId = manager.obtainId(live)

        // Enqueue the actual table keys so this test exercises cleanup without depending on GC timing.
        val field = manager.javaClass.getDeclaredField("references").apply { isAccessible = true }
        val table = field.get(manager) as Map<*, *>
        val keys = table.keys.map { it as WeakReference<*> }
        val stale = keys.filter { it.get() !== live }
        assertEquals(2, stale.size)
        for (key in stale) {
            key.clear()
            assertTrue(key.enqueue())
        }
        assertNotEquals(stale.first(), stale.last())
        val next = liveId.next()
        manager.assignId(live, next)
        assertEquals(1, table.size)
        assertEquals(next, manager.obtainId(live))
        Reference.reachabilityFence(first)
        Reference.reachabilityFence(second)
    }
}
