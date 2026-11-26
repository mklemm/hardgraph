/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.nio.file.Path
import java.util.UUID
import kotlin.reflect.KProperty1
import kotlin.test.*
import net.codesup.hardgraph.objectio.get
import net.codesup.hardgraph.objectio.codecs.*
import net.codesup.hardgraph.objectio.meta.*
import net.codesup.hardgraph.objectio.store.*
import org.junit.jupiter.api.io.TempDir

/** Verifies revision identity, construction failures and edge accounting for cyclic records. */
class CyclicObjectGraphTest {
    @TempDir lateinit var directory: Path

    class Node(var label: String = "", var next: Node? = null)

    private class SetterFactory(private val finish: (Node) -> Unit = {}) : ObjectBuilderFactory<Node> {
        override val providerId = ProviderId("test.node.setter")
        override fun resolveProperties(): Set<KProperty1<Node, *>> = setOf(Node::label, Node::next)
        override fun objectBuilder(classLayout: ClassLayout<Node>) = object : ObjectBuilder<Node> {
            override val instanceUnderConstruction = Node()
            override fun accept(value: BuilderValue<Node>) {
                require(value is BuilderValue.Property<*, *>)
                when (value.layout.prop.name) {
                    "label" -> instanceUnderConstruction.label = value.decoded.value as String
                    "next" -> instanceUnderConstruction.next = value.decoded.value as Node?
                }
            }
            override fun build() = instanceUnderConstruction.also(finish)
        }
    }

    @Test
    fun reopensCyclesFromEitherRootAndRetainsEachInsertedEdgeOnce() {
        val path = directory.resolve("cycles.mv")
        val aId = VersionId(UUID.randomUUID())
        val selfId = VersionId(UUID.randomUUID())
        val factory = SetterFactory()
        val bId = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { referenceClass<Node> { setObjectBuilderFactory(factory) } }
            store.session().use { session ->
                val a = Node("a")
                a.next = Node("b", a)
                session.put(aId, a)
                session.put(aId, a)
                val self = Node("self")
                self.next = self
                session.put(selfId, self)
                session.commit()
            }
            bytes.session().use { records ->
                val a = records.load(aId)
                val b = a.hardReferences.single()
                assertEquals(1L, a.incomingReferences)
                assertEquals(1L, records.load(b).incomingReferences)
                assertEquals(listOf(aId), records.load(b).hardReferences)
                assertEquals(1L, records.load(selfId).incomingReferences)
                b
            }
        }
        MVStoreByteStore(path).use { bytes ->
            var fail = true
            val reader = SetterFactory { if (fail && it.label == "a") error("injected build failure") }
            val store = bytes.objectStore(bytes.readSchema()) {
                builderProvider(reader.providerId, Node::class) { reader }
            }
            store.session().use { session ->
                assertEquals("injected build failure", assertFailsWith<IllegalStateException> { session.get<Node>(aId) }.message)
                fail = false
                val b = session.get<Node>(bId)
                val a = session.get<Node>(aId)
                assertSame(b, a.next)
                assertSame(a, b.next)
                val self = session.get<Node>(selfId)
                assertSame(self, self.next)
            }
            store.session().use { session ->
                val a = session.get<Node>(aId)
                assertSame(a, a.next!!.next)
            }
        }
    }

    @Test
    fun softSelfReferenceResolvesWithoutRetainingTheRevision() {
        val path = directory.resolve("soft.mv")
        val factory = SetterFactory()
        val id = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                referenceClass<Node> {
                    setObjectBuilderFactory(factory)
                    property(Node::next) { softReference() }
                }
            }
            store.session().use { session ->
                val node = Node("soft")
                node.next = node
                session.put(node).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val record = bytes.session().use { it.load(id) }
            assertTrue(record.hardReferences.isEmpty())
            assertEquals(0L, record.incomingReferences)
            bytes.objectStore(bytes.readSchema()) {
                builderProvider(factory.providerId, Node::class) { factory }
            }.session().use { session ->
                val node = session.get<Node>(id)
                assertSame(node, node.next)
            }
        }
    }

    @Test
    fun allInlineCycleFailsBeforeCommit() {
        MVStoreByteStore(directory.resolve("inline.mv")).use { bytes ->
            val store = bytes.objectStore {
                referenceClass<Node> { property(Node::next) { type { inlineValue() } } }
            }
            store.session().use { session ->
                val node = Node("inline")
                node.next = node
                assertContains(assertFailsWith<IllegalStateException> { session.put(node) }.message.orEmpty(), "Inline cycle")
                assertFailsWith<IllegalStateException> { session.commit() }
            }
        }
    }

    @Test
    fun failedGraphInsertRestoresRowsAndReferenceCounts() {
        MVStoreByteStore(directory.resolve("batch.mv")).use { bytes ->
            val a = VersionId(UUID.randomUUID())
            val b = VersionId(UUID.randomUUID())
            val missing = VersionId(UUID.randomUUID())
            val type = StoredType(VersionId(UUID.randomUUID()))
            bytes.session().use { session ->
                session.insert(a, type, byteArrayOf(1))
                val broken = StoredObject(type, byteArrayOf(2), hardReferences = listOf(a, b, missing))
                assertFailsWith<IllegalStateException> { session.insertGraph(mapOf(b to broken)) }
                assertEquals(0L, session.load(a).incomingReferences)
                assertFailsWith<NoSuchElementException> { session.load(b) }
                session.commit()
            }
        }
    }

    @Test
    fun constructorOnlyBuilderReportsTheBackReference() {
        MVStoreByteStore(directory.resolve("constructor.mv")).use { bytes ->
            val store = bytes.objectStore { referenceClass<Node>() }
            val id = store.session().use { session ->
                val node = Node("self")
                node.next = node
                session.put(node).also { session.commit() }
            }
            store.session().use { session ->
                val failure = assertFailsWith<IllegalStateException> { session.get<Node>(id) }
                assertContains(failure.message.orEmpty(), "$id -> $id")
            }
        }
    }
}
