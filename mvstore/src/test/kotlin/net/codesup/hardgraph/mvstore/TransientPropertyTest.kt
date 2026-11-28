/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.codecs.ObjectBuilderStrategy
import java.math.BigInteger
import java.nio.file.Path
import kotlin.test.*
import org.junit.jupiter.api.io.TempDir
import net.codesup.hardgraph.core.meta.ClassRegistryBuilder
import net.codesup.hardgraph.core.meta.persistent.TransientDefault
import net.codesup.hardgraph.core.meta.persistent.readPayload
import net.codesup.hardgraph.core.store.objectStore
import net.codesup.hardgraph.core.store.readSchema
import net.codesup.hardgraph.core.codecs.impl.JavaFieldObjectBuilderStrategy
import net.codesup.hardgraph.core.codecs.impl.PropertySetterObjectBuilderStrategy

/** Exercises reconstruction policies independently of the physical ordered-property slots. */
class TransientPropertyTest {
    @TempDir lateinit var directory: Path

    data class AClass(val a: String, val b: BigInteger = BigInteger.valueOf(15), val c: String)

    @Test
    fun constructorDefaultKeepsMiddleDeclarationAndOmitsEveryPayloadByte() {
        val file = directory.resolve("constructor.mv")
        val id = MVStoreByteStore(file).use { bytes ->
            val store = bytes.objectStore {
                referenceClass<AClass> { property(AClass::b) { transient() } }
            }
            store.session().use { tx -> tx.put(AClass("A", BigInteger.TEN, "C")).also { tx.commit() } }
        }
        MVStoreByteStore(file).use { bytes ->
            val schema = bytes.readSchema()
            val fields = schema.orderedProperties(schema.latest(AClass::class.java.name)!!.id)
            assertEquals(listOf("a", "b", "c"), fields.map { it.name })
            assertEquals(listOf(false, true, false), fields.map { it.hasDeclaredDefault })
            assertEquals(TransientDefault.Declared, fields[1].transientDefault)
            bytes.session().use { tx ->
                val record = tx.load(id)
                assertContentEquals(byteArrayOf(0, 0, 0, 1, 65, 0, 0, 0, 1, 67), record.bytes)
                assertEquals(mapOf("a" to "A", "c" to "C"), schema.readPayload(record))
            }
            bytes.objectStore {}.session().use {
                assertEquals(AClass("A", c = "C"), it.get(id, AClass::class))
            }
        }
    }

    data class Calculation(
        val quantity: Int,
        val price: Int,
        val extended: Int = quantity * price,
        val description: String = "$quantity × $price = $extended",
    )

    @Test
    fun chainedConstructorDefaultsAreEvaluatedFromEachReopenedRecordsArguments() {
        val file = directory.resolve("expressions.mv")
        val expected = listOf(Calculation(2, 11), Calculation(7, 3))
        val ids = MVStoreByteStore(file).use { bytes ->
            val store = bytes.objectStore {
                referenceClass<Calculation> {
                    property(Calculation::extended) { transient() }
                    property(Calculation::description) { transient() }
                }
            }
            store.session().use { tx ->
                expected.map { tx.put(it.copy(extended = -1, description = "discarded")) }.also { tx.commit() }
            }
        }
        MVStoreByteStore(file).use { bytes ->
            bytes.objectStore {}.session().use { tx ->
                assertEquals(expected, ids.map { tx.get(it, Calculation::class) })
            }
            val schema = bytes.readSchema()
            bytes.session().use { tx ->
                ids.zip(expected).forEach { (id, value) ->
                    val record = tx.load(id)
                    assertEquals(2 * Int.SIZE_BYTES, record.bytes.size)
                    assertEquals(mapOf("quantity" to value.quantity, "price" to value.price), schema.readPayload(record))
                }
            }
        }
    }

    @Test
    fun historicalPersistentAndTransientRevisionsUseTheirOwnFieldSequences() {
        val file = directory.resolve("evolution.mv")
        fun write(transient: Boolean) = MVStoreByteStore(file).use { bytes ->
            val store = bytes.objectStore {
                referenceClass<AClass> { property(AClass::b) { if (transient) transient() else persistent() } }
            }
            store.session().use { tx -> tx.put(AClass("A", BigInteger.ONE, "C")).also { tx.commit() } }
        }
        val first = write(false)
        val middle = write(true)
        val last = write(false)
        MVStoreByteStore(file).use { bytes ->
            val schema = bytes.readSchema()
            val history = schema.history(schema.latest(AClass::class.java.name)!!.id.objectId)
            assertEquals(listOf(null, TransientDefault.Declared, null),
                history.map { schema.orderedProperties(it.id)[1].transientDefault })
            bytes.objectStore {}.session().use { tx ->
                assertEquals(BigInteger.ONE, tx.get(first, AClass::class).b)
                assertEquals(BigInteger.valueOf(15), tx.get(middle, AClass::class).b)
                assertEquals(BigInteger.ONE, tx.get(last, AClass::class).b)
            }
        }
    }

    @Test
    fun historicalRevisionsSelectTheirExactDefaultProviderAfterReopen() {
        val file = directory.resolve("supplier-versions.mv")
        val v1 = ProviderId("example.b", 1u)
        val v2 = ProviderId("example.b", 2u)
        val records = listOf(v1, v2).map { provider ->
            MVStoreByteStore(file).use { bytes ->
                val store = bytes.objectStore {
                    referenceClass<AClass> {
                        property(AClass::b) { transient(provider) { error("Supplier invoked while writing") } }
                    }
                }
                store.session().use { tx -> tx.put(AClass("a", c = "c")).also { tx.commit() } }
            }
        }
        MVStoreByteStore(file).use { bytes ->
            val schema = bytes.readSchema()
            val history = schema.history(schema.latest(AClass::class.java.name)!!.id.objectId)
            assertEquals(listOf(v1, v2), history.map { schema.orderedProperties(it.id)[1].defaultSupplierId })
            assertEquals(1, history.distinctBy { it.wireLayoutId }.size)
            val store = bytes.objectStore {
                transientDefaultProvider(v2) { BigInteger.TWO }
                transientDefaultProvider(v1) { BigInteger.ONE }
            }
            store.session().use { tx ->
                assertEquals(listOf(BigInteger.ONE, BigInteger.TWO), records.map { tx.get(it, AClass::class).b })
            }
            val latestOnly = bytes.objectStore { transientDefaultProvider(v2) { BigInteger.TWO } }
            latestOnly.session().use { tx ->
                assertEquals(BigInteger.TWO, tx.get(records.last(), AClass::class).b)
                assertContains(assertFailsWith<IllegalArgumentException> { tx.get(records.first(), AClass::class) }.message.orEmpty(), v1.toString())
            }
        }
    }

    open class Base(val cache: String?)
    class Child(cache: String?, val number: Int, val label: String = "count $number") : Base(cache)

    @Test
    fun inheritedSupplierIsInvokedPerConstructionAndConstructorDefaultsSeeOtherArguments() {
        val file = directory.resolve("inherited.mv")
        fun ClassRegistryBuilder.model(supply: () -> String) {
            referenceClass<Base> { property(Base::cache) { transient(ProviderId("base.cache"), supply) } }
            referenceClass<Child> { property(Child::label) { transient() } }
        }
        val id = MVStoreByteStore(file).use { bytes ->
            bytes.objectStore { model { error("Supplier called during write") } }.session().use { tx ->
                tx.put(Child("original", 42, "original")).also { tx.commit() }
            }
        }
        MVStoreByteStore(file).use { bytes ->
            var calls = 0
            val store = bytes.objectStore { model { "read ${++calls}" } }
            assertEquals(0, calls)
            repeat(2) { n ->
                store.session().use {
                    val child = it.get(id, Child::class)
                    assertEquals("read ${n + 1}", child.cache)
                    assertEquals("count 42", child.label)
                    assertSame(child, it.get(id, Child::class))
                }
            }
            assertEquals(2, calls)
            assertFailsWith<IllegalArgumentException> { bytes.objectStore { referenceClass<Base>() } }
        }
    }

    data class Edge(val target: AClass?, val value: String)
    @Test
    fun nullFallbackEmitsNoPresenceByteAndDoesNotStoreTheReferencedChild() {
        MVStoreByteStore(directory.resolve("null.mv")).use { bytes ->
            val store = bytes.objectStore { referenceClass<Edge> { property(Edge::target) { transient() } } }
            val id = store.session().use { tx ->
                tx.put(Edge(AClass("x", c = "y"), "")).also { tx.commit() }
            }
            bytes.session().use { tx ->
                assertEquals(1, tx.queryBytes { _, _, _ -> true }.size)
                assertTrue(tx.load(id).hardReferences.isEmpty())
                assertContentEquals(ByteArray(4), tx.load(id).bytes)
            }
            store.session().use { assertEquals(Edge(null, ""), it.get(id, Edge::class)) }
            assertFailsWith<IllegalStateException> {
                bytes.objectStore { referenceClass<Edge> { property(Edge::value) { transient() } } }
            }
        }
    }

    class MutableNode {
        var next: MutableNode? = null
        var label: String? = "initial label"
        var category = "initial category"
    }

    @Test
    fun setterBuilderResolvesHistoricalSuppliersOnThePublishedInstance() =
        checkMutableSupplierVersions(PropertySetterObjectBuilderStrategy())

    @Test
    fun fieldBuilderResolvesHistoricalSuppliersOnThePublishedInstance() =
        checkMutableSupplierVersions(JavaFieldObjectBuilderStrategy())

    private fun checkMutableSupplierVersions(strategy: ObjectBuilderStrategy) {
        val file = directory.resolve("mutable-history.mv")
        val v1 = ProviderId("mutable.label", 1u)
        val v2 = ProviderId("mutable.label", 2u)
        val ids = listOf(v1, v2).map { provider ->
            MVStoreByteStore(file).use { bytes ->
                val store = bytes.objectStore {
                    referenceClass<MutableNode> {
                        setObjectBuilderFactory(strategy.factory(MutableNode::class))
                        property(MutableNode::label) { transient(provider) { error("Supplier invoked during write") } }
                        property(MutableNode::category) { transient() }
                    }
                }
                val node = MutableNode().apply {
                    next = this
                    label = "discarded"
                    category = "discarded"
                }
                store.session().use { tx -> tx.put(node).also { tx.commit() } }
            }
        }
        MVStoreByteStore(file).use { bytes ->
            val calls = mutableListOf<ProviderId>()
            val store = bytes.objectStore {
                transientDefaultProvider(v2) { calls.add(v2); "new label" }
                transientDefaultProvider(v1) { calls.add(v1); null }
            }
            store.session().use { tx ->
                val nodes = ids.map { tx.get(it, MutableNode::class) }
                assertEquals(listOf(null, "new label"), nodes.map { it.label })
                nodes.zip(ids).forEach { (node, id) ->
                    assertEquals("initial category", node.category)
                    assertSame(node, node.next)
                    assertSame(node, tx.get(id, MutableNode::class))
                }
                assertEquals(listOf(v1, v2), calls)
            }
        }
    }

    class Mutable {
        var initialized = "initial"
        lateinit var supplied: String
    }

    @Test
    fun setterAndFieldBuildersPreserveInitializersAndPopulateSuppliedValues() {
        for (strategy in listOf(PropertySetterObjectBuilderStrategy(), JavaFieldObjectBuilderStrategy())) {
            MVStoreByteStore(directory.resolve("${strategy::class.simpleName}.mv")).use { bytes ->
                val store = bytes.objectStore {
                    referenceClass<Mutable> {
                        setObjectBuilderFactory(strategy.factory(Mutable::class))
                        property(Mutable::initialized) { transient() }
                        property(Mutable::supplied) { transient(ProviderId("mutable.supplied")) { "restored" } }
                    }
                }
                val id = store.session().use { tx ->
                    tx.put(Mutable().apply { initialized = "mutated" }).also { tx.commit() }
                }
                bytes.session().use { assertEquals(0, it.load(id).bytes.size) }
                val restored = store.session().use { it.get(id, Mutable::class) }
                assertEquals("initial", restored.initialized)
                assertEquals("restored", restored.supplied)
            }
        }
    }
}
