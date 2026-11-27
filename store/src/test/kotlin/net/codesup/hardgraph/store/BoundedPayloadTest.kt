/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.math.BigInteger
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.file.Path
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.test.*
import net.codesup.hardgraph.objectio.InvalidRecordLengthException
import net.codesup.hardgraph.objectio.Session
import net.codesup.hardgraph.objectio.meta.persistent.readPayload
import net.codesup.hardgraph.objectio.store.*
import org.junit.jupiter.api.io.TempDir

/** Checks length-prefixed string and binary scalars through typed and schema-only record readers. */
class BoundedPayloadTest {
    @TempDir lateinit var directory: Path

    data class Text(val text: String)

    @Test
    fun rejectsInvalidStringLengths() = checkLengths(Text("valid"), Text::class)

    @Test
    fun rejectsInvalidByteArrayLengths() = checkLengths(BigInteger.TEN, BigInteger::class)

    private fun <T : Any> checkLengths(value: T, type: KClass<T>) {
        MVStoreByteStore(directory.resolve("lengths.mv")).use { bytes ->
            val objects = bytes.objectStore { referenceClass<Text>() }
            val validId = objects.session().use { session -> session.put(value).also { session.commit() } }
            val storedType = bytes.session().use { it.load(validId).type }
            val schema = bytes.readSchema()
            for (length in listOf(-1, Int.MAX_VALUE)) {
                val payload = ByteBuffer.allocate(Int.SIZE_BYTES + 1).putInt(length).put(1).array()
                val malformed = StoredObject(storedType, payload)
                val failure = assertFails { schema.readPayload(malformed) }
                if (length < 0) assertIs<InvalidRecordLengthException>(failure)
                else assertIs<BufferUnderflowException>(failure)

                fun checkRead(read: (Session, VersionId) -> Unit) {
                    val id = VersionId(UUID.randomUUID())
                    objects.session().use { session ->
                        session.storeSession.store(id, storedType, payload)
                        val error = assertFails { read(session, id) }
                        assertEquals(failure::class, error::class)
                        assertSame(error, assertFailsWith<IllegalStateException> { session.commit() }.cause)
                    }
                    bytes.session().use { assertFailsWith<NoSuchElementException> { it.load(id) } }
                }
                checkRead { session, id -> session.get(id, type) }
                checkRead { session, _ -> session.findAll<T>(storedType) }
                checkRead { session, _ -> session.findAllByLayout<T>(storedType.typeId) }
                checkRead { session, bad -> session.query<T> { _, id, _ ->
                    assertNotEquals(bad, id)
                    true
                } }
            }
        }
    }
}
