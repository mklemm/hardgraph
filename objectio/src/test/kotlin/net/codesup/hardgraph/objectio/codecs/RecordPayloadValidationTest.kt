/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import kotlin.test.*
import net.codesup.hardgraph.objectio.IdentityManager
import net.codesup.hardgraph.objectio.Session
import net.codesup.hardgraph.objectio.codecs.impl.ReferenceTableIdentityManager
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.VersionId

/** Verifies that an incomplete decode cannot publish an instance or commit its transaction. */
class RecordPayloadValidationTest {
    data class Sample(val value: Int)

    @Test
    fun rejectsTrailingBytesOnDirectRead() = checkRead { session, id, _ ->
        session.get(id, Sample::class)
    }

    @Test
    fun rejectsTrailingBytesBeforeQueryPredicate() = checkRead { session, _, _ ->
        session.query<Sample> { _, _, _ -> fail("Predicate received a partially decoded record") }
    }

    @Test
    fun rejectsTrailingBytesOnTypedScan() = checkRead { session, _, type ->
        session.findAll<Sample>(type)
    }

    @Test
    fun rejectsTrailingBytesOnLayoutScan() = checkRead { session, _, type ->
        session.findAllByLayout<Sample>(type.typeId)
    }

    private fun checkRead(read: (Session, VersionId, StoredType) -> Unit) {
        val identities = ReferenceTableIdentityManager<Sample>()
        var assignments = 0
        var decodes = 0
        val manager = object : IdentityManager<Sample> by identities {
            override fun assignId(any: Sample, id: VersionId) {
                assignments++
                identities.assignId(any, id)
            }
        }
        testClasses {
            referenceClass<Sample> {
                identityManager(manager)
                codecFormat("test.prefix-reader")
                encoder { _, value -> putInt(value.value).putByte(42) }
                decoder { _, _ ->
                    decodes++
                    Sample(getInt()) // Deliberately leave the final byte unread.
                }
            }
        }.use { (session) ->
            val id = session.put(Sample(17))
            val type = session.storeSession.load(id).type
            val first = assertFailsWith<IllegalArgumentException> { read(session, id, type) }
            assertContains(first.message.orEmpty(), id.toString())
            assertContains(first.message.orEmpty(), "1 unread")
            assertTrue(session.storeSession.rollbackOnly.isMarked)
            assertFailsWith<IllegalArgumentException> { session.get(id, Sample::class) }
            assertEquals(2, decodes)
            assertEquals(0, assignments)
            assertSame(first, assertFailsWith<IllegalStateException> { session.commit() }.cause)
            session.service.session().use { fresh -> assertNull(fresh.find(id, Sample::class)) }
        }
    }
}
