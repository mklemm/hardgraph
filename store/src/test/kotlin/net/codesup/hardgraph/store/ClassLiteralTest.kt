/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.nio.file.Path
import kotlin.reflect.KClass
import kotlin.test.*
import net.codesup.hardgraph.objectio.meta.persistent.readPayload
import net.codesup.hardgraph.objectio.store.*
import org.junit.jupiter.api.io.TempDir

/** Verifies class literals against their JVM identity and their structural wire representation. */
class ClassLiteralTest {
    @TempDir lateinit var directory: Path

    class Nested
    data class Literal(val type: KClass<*>)

    @Test
    fun reopensJvmClassLiteralsForTypedAndStructuralReads() {
        val path = directory.resolve("class-literals.mv")
        val literals = listOf(
            Nested::class, String::class, Boolean::class, Byte::class, Char::class, Short::class,
            Int::class, Long::class, Float::class, Double::class, Void.TYPE.kotlin,
            IntArray::class, Array<String>::class, Array<Nested>::class, Array<IntArray>::class,
            Array<Array<Nested>>::class,
        )
        val ids = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { referenceClass<Literal>() }.session().use { session ->
                literals.map { session.put(Literal(it)) }.also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            bytes.session().use { records ->
                for ((id, literal) in ids.zip(literals)) {
                    assertEquals(mapOf("type" to literal.java.name), schema.readPayload(records.load(id)))
                }
            }
            bytes.objectStore(schema).session().use { session ->
                for ((id, literal) in ids.zip(literals)) {
                    assertSame(literal.java, session.get(id, Literal::class).type.java)
                }
            }
        }
    }
}
