/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.nio.file.Path
import kotlin.test.*
import net.codesup.hardgraph.objectio.get
import net.codesup.hardgraph.objectio.meta.persistent.readPayload
import net.codesup.hardgraph.objectio.codecs.impl.*
import net.codesup.hardgraph.objectio.store.*
import org.junit.jupiter.api.io.TempDir

/** Exercises the built-in mutable builders against independently reopened immutable revisions. */
class MutableBuilderTest {
    @TempDir lateinit var directory: Path

    open class Parent {
        var inherited = ""
    }

    class Node : Parent() {
        var next: Node? = null
        var label: String = ""
            set(value) {
                field = value
                setterCalls++
            }
        var setterCalls = 0
            private set
        private var secret = ""
        val constant = "default"
        var computed: String
            get() = secret
            set(value) { secret = value }
        var decorated: String = ""
            get() = "[$field]"
            private set

        fun decorate(raw: String) { decorated = raw }
    }

    @Test
    fun setterInvokesPublicSettersAndPreservesImmutableRevisions() {
        val path = directory.resolve("setters.mv")
        val (first, second) = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                objectBuilderStrategy(PropertySetterObjectBuilderStrategy())
                referenceClass<Node>()
            }
            store.session().use { session ->
                val node = Node().apply {
                    inherited = "parent"
                    label = "original"
                    computed = "secret"
                    next = this
                }
                val first = session.put(node)
                node.label = "updated"
                val second = session.put(first.next(), node)
                session.commit()
                first to second
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val layout = schema.latest(Node::class.java.name)!!.layout
            assertEquals(PropertySetterObjectBuilderStrategy.providerId, layout.builderProvider)
            assertEquals(setOf("label", "computed", "next"), layout.propertyLayouts.map { it.name }.toSet())
            val parent = requireNotNull(schema.latest(Parent::class.java.name))
            assertEquals(parent.layout.propertyLayouts.single().localId, layout.propertyOrder.last().localId)
            assertEquals(parent.id.objectId, layout.propertyOrder.last().declaringHistory)
            bytes.objectStore().session().use { session ->
                val old = session.get<Node>(first)
                val latest = session.get<Node>(second)
                assertEquals("original", old.label)
                assertEquals("updated", latest.label)
                assertEquals("secret", latest.computed)
                assertEquals("parent", latest.inherited)
                assertEquals(1, latest.setterCalls)
                assertSame(old, old.next)
                assertSame(latest, latest.next)
                latest.label = "conflict"
                assertFailsWith<IllegalStateException> { session.put(second, latest) }
                assertFailsWith<IllegalStateException> { session.commit() }
            }
        }
    }

    @Test
    fun fieldsRoundTripPrivateStateAndBypassCustomAccessors() {
        val path = directory.resolve("fields.mv")
        val id = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                referenceClass<Parent> { builderProvider(JavaFieldObjectBuilderStrategy.providerId) }
                referenceClass<Node> { setObjectBuilderFactory(JavaFieldObjectBuilderFactory(Node::class)) }
            }
            store.session().use { session ->
                val node = Node().apply {
                    inherited = "parent"
                    label = "first"
                    label = "second"
                    computed = "private"
                    decorate("raw")
                    next = this
                }
                session.put(node).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val layout = schema.latest(Node::class.java.name)!!.layout
            assertEquals(JavaFieldObjectBuilderStrategy.providerId, layout.builderProvider)
            assertEquals(setOf("label", "next", "setterCalls", "secret", "decorated"), layout.propertyLayouts.map { it.name }.toSet())
            val wire = schema.readPayload(bytes.session().use { it.load(id) }) as Map<*, *>
            assertEquals("raw", wire["decorated"])
            bytes.objectStore(schema).session().use { session ->
                val node = session.get<Node>(id)
                assertEquals("second", node.label)
                assertEquals(2, node.setterCalls)
                assertEquals("[raw]", node.decorated)
                assertEquals("private", node.computed)
                assertEquals("parent", node.inherited)
                assertSame(node, node.next)
            }
        }
    }
}
