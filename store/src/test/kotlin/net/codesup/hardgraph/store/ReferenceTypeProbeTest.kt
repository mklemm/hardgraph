/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.nio.file.Path
import java.util.UUID
import kotlin.test.*
import net.codesup.hardgraph.objectio.meta.Identifiable
import net.codesup.hardgraph.objectio.meta.IdentifiableIdentityManager
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.objectio.store.*
import org.junit.jupiter.api.io.TempDir

/** Verifies transactional type probes and the reference writer's handling of their results. */
class ReferenceTypeProbeTest {
    @TempDir lateinit var directory: Path

    data class Box<T>(override val id: VersionId, val value: T) : Identifiable
    data class TextPair(val first: Box<List<String>>, val second: Box<List<String>>)
    data class Numbers(val box: Box<List<Int>>)

    @Test
    fun missingAndPresentProbesRespectPartitionVisibilityAndNestedTypeArguments() {
        val file = directory.resolve("headers.mv")
        fun id() = VersionId(UUID.randomUUID())
        val target = id()
        val edge = id()
        val inner = StoredTypeRef(id(), true, TypeKind.ReferenceType)
        val outer = StoredTypeRef(id(), false, TypeKind.ValueType, listOf(inner))
        val type = StoredType(id(), listOf(outer))
        MVStoreByteStore(file).use { store ->
            store.session().use { writer ->
                assertNull(writer.probeType(target))
                writer.insert(edge, StoredType(inner.typeId), byteArrayOf())
                writer.insert(target, type, byteArrayOf(1, 2), hardReferences = listOf(edge))
                assertEquals(type, writer.probeType(target))
                assertNull(writer.probeType(target, StorePartition.Meta))
                store.session().use { observer -> assertNull(observer.probeType(target)) }
                writer.commit()
            }
        }
        MVStoreByteStore(file).use { store ->
            store.session().use { session ->
                assertEquals(type, session.probeType(target))
                session.delete(target)
                assertNull(session.probeType(target))
                session.rollback()
            }
            store.session().use { assertEquals(type, it.probeType(target)) }
        }
    }

    @Test
    fun writerInsertsMissingTargetAndRejectsReuseWithDifferentNestedArgument() {
        val file = directory.resolve("generic-reference.mv")
        val child = Box(VersionId(UUID.randomUUID()), listOf("saved"))
        val root = MVStoreByteStore(file).use { bytes ->
            val probes = mutableListOf<StoredType?>()
            val tracked = object : ByteStore by bytes {
                override fun session(): ByteStoreSession {
                    val delegate = bytes.session()
                    return object : ByteStoreSession by delegate {
                        override fun probeType(id: VersionId, partition: StorePartition): StoredType? =
                            delegate.probeType(id, partition).also {
                                if (id == child.id && partition == StorePartition.Objects) probes.add(it)
                            }

                        override fun load(id: VersionId, partition: StorePartition): StoredObject {
                            check(id != child.id || partition != StorePartition.Objects) { "Loaded child payload during write" }
                            return delegate.load(id, partition)
                        }
                    }
                }
            }
            val store = tracked.objectStore {
                referenceClass(Box::class) { identityManager(IdentifiableIdentityManager()) }
                referenceClasses(TextPair::class, Numbers::class)
            }
            val root = store.session().use { session ->
                session.put(TextPair(child, child)).also { session.commit() }
            }
            assertEquals(2, probes.size)
            assertNull(probes.first())
            assertNotNull(probes.last())
            store.session().use { session ->
                val failure = assertFailsWith<IllegalArgumentException> {
                    session.put(Numbers(Box(child.id, listOf(1))))
                }
                assertContains(failure.message.orEmpty(), "incompatible type metadata")
                assertFailsWith<IllegalStateException> { session.commit() }
            }
            root
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.objectStore().session().use { session ->
                val restored = session.get(root, TextPair::class)
                assertEquals(child, restored.first)
                assertSame(restored.first, restored.second)
            }
        }
    }
}
