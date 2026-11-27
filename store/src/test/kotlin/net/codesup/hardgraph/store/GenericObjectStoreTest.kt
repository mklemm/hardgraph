/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.objectio.meta.persistent.readPayload
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.objectio.store.readSchema
import net.codesup.hardgraph.store.MVStoreByteStoreTest.BoxPair
import net.codesup.hardgraph.store.MVStoreByteStoreTest.GenericBase
import net.codesup.hardgraph.store.MVStoreByteStoreTest.NestedFixed
import net.codesup.hardgraph.store.MVStoreByteStoreTest.NestedReceipts
import net.codesup.hardgraph.store.MVStoreByteStoreTest.PolymorphicGenerics
import net.codesup.hardgraph.store.MVStoreByteStoreTest.Receipt
import net.codesup.hardgraph.store.MVStoreByteStoreTest.ReceiptBox
import net.codesup.hardgraph.store.MVStoreByteStoreTest.Swapped
import net.codesup.hardgraph.store.MVStoreByteStoreTest.TripleBox
import net.codesup.hardgraph.store.MVStoreByteStoreTest.UnboundHolder
import net.codesup.hardgraph.store.MVStoreByteStoreTest.UnboundSubtype
import org.junit.jupiter.api.io.TempDir

/** Exercises generic argument binding, polymorphic round trips and exact-type scans. */
class GenericObjectStoreTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun scansExactNestedArgumentsOrAllInstantiationsOfOneLayout() {
        val path = directory.resolve("generic-scans.mv")
        val pair = BoxPair(ReceiptBox(arrayListOf(7)), ReceiptBox(arrayListOf("seven")))
        val (numbersId, wordsId) = MVStoreByteStore(path).use { bytes ->
            val objects = bytes.objectStore { referenceClass<BoxPair>() }
            val identity = objects.classRegistry.layoutFor(ReceiptBox::class).identityManager
            objects.session().use { session ->
                session.put(pair)
                session.commit()
                identity.obtainId(pair.numbers) to identity.obtainId(pair.words)
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val (numbersType, wordsType) = bytes.session().use { raw ->
                raw.load(numbersId).type to raw.load(wordsId).type
            }
            assertEquals(numbersType.typeId, wordsType.typeId)
            assertEquals(numbersType.arguments.single().typeId, wordsType.arguments.single().typeId)
            assertNotEquals(numbersType.arguments.single().arguments, wordsType.arguments.single().arguments)
            bytes.objectStore().session().use { session ->
                assertEquals(listOf(numbersId to pair.numbers), session.findAll<ReceiptBox<ArrayList<Int>>>(numbersType))
                assertEquals(listOf(wordsId to pair.words), session.findAll<ReceiptBox<ArrayList<String>>>(wordsType))
                assertTrue(session.findAll<ReceiptBox<*>>(StoredType(numbersType.typeId)).isEmpty())
                assertEquals(mapOf(numbersId to pair.numbers, wordsId to pair.words),
                    session.findAllByLayout<ReceiptBox<*>>(numbersType.typeId).toMap())
            }
        }
    }

    @Test
    fun roundTripsAThreeParameterClassUsingValueDelegates() {
        val file = directory.resolve("generic-delegates.mv")
        val original = TripleBox("receipt", arrayListOf(Receipt(42), null), true)

        val (id, storedArguments) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClasses(TripleBox::class, Receipt::class) }
            server.session().use { session ->
                val context = session.codecContext
                val receiptLayout = server.classRegistry.layoutFor(Receipt::class)
                val name = TypeRef<String>(checkNotNull(PrimitiveCodecs.idFor(String::class)), false, TypeKind.Primitive)
                val item = TypeRef<Receipt>(receiptLayout.id, false, TypeKind.ReferenceType)
                val flag = TypeRef<Boolean>(checkNotNull(PrimitiveCodecs.idFor(Boolean::class)), false, TypeKind.Primitive)
                val delegates = listOf(context.argumentFor(name), context.argumentFor(item), context.argumentFor(flag))
                val codec = context.getCodecByClass(TripleBox::class)
                val id = context.store(original, codec, delegates)
                val stored = session.storeSession.load(id).type.arguments
                assertEquals(listOf(name.typeId, item.typeId, flag.typeId), stored.map { assertIs<StoredTypeRef>(it).typeId })
                session.commit()
                id to stored
            }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            server.session().use { session ->
                assertEquals(storedArguments, session.storeSession.load(id).type.arguments)
                assertEquals(original, session.get(id, TripleBox::class))
            }
        }
    }

    @Test
    fun roundTripsPolymorphicGenericSubtypesWithReorderedAndNestedArguments() {
        val file = directory.resolve("generic-subtypes.mv")
        val original = PolymorphicGenerics(
            Swapped(Receipt(42), "inline"),
            NestedFixed(arrayListOf(Receipt(43))),
        )
        val id = MVStoreByteStore(file).use { store ->
            val server = store.objectStore {
                valueClasses(GenericBase::class, Swapped::class)
                referenceClasses(NestedFixed::class, Receipt::class)
                referenceClass(PolymorphicGenerics::class) {
                    property(PolymorphicGenerics::reference) { typeKind = TypeKind.ReferenceType }
                }
            }
            server.session().use { session -> session.put(original).also { session.commit() } }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            server.session().use { session ->
                val fields = assertIs<Map<*, *>>(store.readSchema().readPayload(store.session().use { it.load(id) }))
                val inline = assertIs<Map<*, *>>(fields["inline"])
                assertIs<VersionId>(inline["x"])
                assertEquals("inline", inline["y"])
                assertIs<VersionId>(fields["reference"])
                val restored = session.get(id, PolymorphicGenerics::class)
                assertIs<Swapped<*, *>>(restored.inline)
                val reference = assertIs<NestedFixed<*>>(restored.reference)
                assertEquals(original, restored)
                val layout = server.classRegistry.layoutFor(NestedFixed::class)
                val record = session.storeSession.load(layout.identityManager.obtainId(reference))
                assertEquals(layout.id, record.type.typeId)
                val childType = assertIs<StoredTypeRef>(record.type.arguments.single())
                assertEquals(server.classRegistry.layoutFor(Receipt::class).id, childType.typeId)
            }
        }
    }

    @Test
    fun rejectsAPolymorphicSubtypeWithAnUnboundRuntimeParameter() {
        val file = directory.resolve("unbound-subtype.mv")
        MVStoreByteStore(file).use { store ->
            val server = store.objectStore {
                valueClasses(GenericBase::class, UnboundSubtype::class)
                referenceClass(UnboundHolder::class)
            }
            server.session().use { session ->
                val failure = assertFailsWith<IllegalArgumentException> {
                    session.put(UnboundHolder(UnboundSubtype("bound", 42)))
                }
                assertContains(checkNotNull(failure.message), "Cannot infer type parameter Y")
            }
        }
    }

    @Test
    fun roundTripsNestedTypeArgumentsAcrossReopen() {
        val file = directory.resolve("nested-type-arguments.mv")
        val original = NestedReceipts(arrayListOf(arrayListOf(Receipt(42), null), arrayListOf()))
        val (id, containerId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore {
                referenceClass(NestedReceipts::class) {
                    property(NestedReceipts::values) { typeKind = TypeKind.ReferenceType }
                }
            }
            val id = server.session().use { session -> session.put(original).also { session.commit() } }
            val containerId = server.classRegistry.layoutFor(ArrayList::class).identityManager.obtainId(original.values)
            id to containerId
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            server.session().use { session ->
                val restored = session.get(id, NestedReceipts::class)
                assertEquals(original, restored)
                val innerType = assertIs<StoredTypeRef>(session.storeSession.load(containerId).type.arguments.single())
                val receiptType = innerType.arguments.single()
                assertEquals(
                    StoredTypeRef(server.classRegistry.layoutFor(Receipt::class).id, true, TypeKind.ReferenceType),
                    receiptType,
                )
            }
        }
    }
}
