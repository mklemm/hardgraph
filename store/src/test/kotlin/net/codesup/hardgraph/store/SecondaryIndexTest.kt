/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.nio.file.Path
import java.util.UUID
import kotlin.test.*
import net.codesup.hardgraph.objectio.codecs.impl.PropertySetterObjectBuilderStrategy
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.store.*
import org.junit.jupiter.api.io.TempDir

/** Checks persisted equality postings against immutable object histories and transactional graph changes. */
class SecondaryIndexTest {
    @TempDir lateinit var directory: Path
    data class Contact(val name: String)
    data class AddressBook(val contact: Contact)
    class Node(var label: String = "", var next: Node? = null)

    private val words = ProviderId("contact.words")
    private val binary = ProviderId("contact.binary")
    private val format = ProviderId("utf8")
    private fun words(value: Contact) = value.name.lowercase().split(" ").filter(String::isNotBlank).map(IndexKey::text)
    private fun ClassRegistryBuilder.contacts() {
        referenceClass<Contact>()
        indexProvider(words, Contact::class, format, ::words)
        binaryIndexProvider(binary, Contact::class, format) { input ->
            assertEquals(Contact::class.java.name, input.layout.className)
            listOf(IndexKey.text(input.payload.getString()))
        }
    }

    @Test
    fun backfillAndLiveWritesMatchScansAcrossHistoriesRollbackAndReopen() {
        val path = directory.resolve("words.mv")
        val first = VersionId(UUID.randomUUID())
        val second = first.next()
        val third = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { contacts() }
            store.session().use {
                it.put(first, Contact("Blue BLUE"))
                it.commit()
            }
            store.createIndex("words", words)
            store.createIndex("raw", binary)
            store.session().use { owner ->
                owner.put(second, Contact("Blue red"))
                owner.put(second, Contact("Blue red"))
                val third = owner.put(Contact("red"))
                owner.put(Contact(""))
                assertEquals(listOf(first, second), owner.lookupIndex("words", IndexKey.text("blue")))
                assertEquals(listOf(second, third).sorted(), owner.lookupIndex("words", IndexKey.text("red")))
                bytes.session().use { observer ->
                    assertEquals(listOf(first), observer.lookupIndex("words", IndexKey.text("blue")))
                }
                owner.commit()
                third
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { contacts() }
            store.session().use { session ->
                for (word in listOf("blue", "red", "", "missing")) {
                    val key = IndexKey.text(word)
                    val expected = session.query<Contact> { _, _, contact -> key in words(contact) }.map { it.first }.sorted()
                    assertEquals(expected, session.lookupIndex("words", key))
                }
                assertEquals(listOf(first), session.lookupIndex("raw", IndexKey.text("Blue BLUE")))
                session.delete(second)
                assertEquals(listOf(third), session.lookupIndex("words", IndexKey.text("red")))
                session.put(Contact("temporary"))
                session.rollback()
            }
            store.rebuildIndex("words")
            store.session().use {
                assertEquals(listOf(second, third).sorted(), it.lookupIndex("words", IndexKey.text("red")))
                assertTrue(it.lookupIndex("words", IndexKey.text("temporary")).isEmpty())
            }
            store.dropIndex("words")
            store.session().use {
                assertFailsWith<IllegalArgumentException> { it.lookupIndex("words", IndexKey.text("blue")) }
                assertEquals(listOf(second), it.lookupIndex("raw", IndexKey.text("Blue red")))
            }
        }
    }

    @Test
    fun emptyIndexSurvivesReopenAndMissingKeysCannotSilentlyOmitRawWrites() {
        val path = directory.resolve("empty.mv")
        MVStoreByteStore(path).use { bytes -> bytes.objectStore { contacts() }.createIndex("words", words) }
        MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { contacts() }
            val layout = store.classRegistry.layoutFor(Contact::class)
            val id = VersionId(UUID.randomUUID())
            bytes.session().use { raw ->
                assertEquals(layout.id.objectId, raw.indexes().single().targetHistory)
                assertFailsWith<IllegalArgumentException> { raw.store(id, StoredType(layout.id), byteArrayOf()) }
                assertFailsWith<NoSuchElementException> { raw.load(id) }
                raw.commit()
            }
            val noProviders = bytes.objectStore()
            noProviders.session().use { session ->
                assertFailsWith<IllegalArgumentException> { session.put(id, Contact("missing")) }
                assertFailsWith<IllegalStateException> { session.commit() }
            }
            store.session().use { session ->
                session.put(id, Contact("Alice"))
                session.commit()
            }
            noProviders.session().use {
                assertEquals(listOf(id), it.lookupIndex("words", IndexKey.text("alice")))
                it.delete(id)
                it.commit()
            }
            noProviders.session().use { assertTrue(it.lookupIndex("words", IndexKey.text("alice")).isEmpty()) }
        }
    }

    @Test
    fun failedReplacementRestoresPreviousDefinitionAndAllPostings() {
        val path = directory.resolve("rebuild.mv")
        val upper = ProviderId(words.name, 2u)
        val ids = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                contacts()
                indexProvider(upper, Contact::class, format) {
                    check(it.name != "two") { "Unsupported historical value" }
                    listOf(IndexKey.text(it.name.uppercase()))
                }
            }
            val ids = store.session().use { session ->
                listOf(session.put(Contact("one")), session.put(Contact("two"))).also { session.commit() }
            }
            store.createIndex("words", words)
            assertFailsWith<IllegalStateException> { store.rebuildIndex("words", upper) }
            ids
        }
        MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                contacts()
                indexProvider(upper, Contact::class, format) { listOf(IndexKey.text(it.name.uppercase())) }
            }
            bytes.session().use {
                assertEquals(words, it.indexes().single().extractor)
                assertEquals(listOf(ids[0]), it.lookupIndex("words", IndexKey.text("one")))
                assertEquals(listOf(ids[1]), it.lookupIndex("words", IndexKey.text("two")))
            }
            store.rebuildIndex("words", upper)
            bytes.session().use {
                assertEquals(upper, it.indexes().single().extractor)
                assertTrue(it.lookupIndex("words", IndexKey.text("one")).isEmpty())
                assertEquals(listOf(ids[0]), it.lookupIndex("words", IndexKey.text("ONE")))
            }
        }
    }

    @Test
    fun binaryIndexReadsEachHistoricalWireFormatAndAcceptsValidatedRawBatches() {
        val path = directory.resolve("index-evolution.mv")
        val exact = ProviderId("contact.exact")
        fun ClassRegistryBuilder.configure(version: UInt) {
            binaryIndexProvider(exact, Contact::class, format) { input ->
                val encoding = input.layout.payloadEncoding as PayloadEncoding.Codec
                if (encoding.formatVersion == 2u) check(input.payload.getByte() == 42.toByte())
                listOf(IndexKey.text(input.payload.getString()))
            }
            referenceClass<Contact> {
                codecFormat("test.contact", version)
                encoder { _, value ->
                    if (version == 2u) putByte(42)
                    putString(value.name)
                }
                decoder { _, _ ->
                    if (version == 2u) check(getByte() == 42.toByte())
                    Contact(getString())
                }
            }
        }
        val old = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { configure(1u) }
            store.createIndex("exact", exact)
            store.session().use { session -> session.put(Contact("shared")).also { session.commit() } }
        }
        MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { configure(2u) }
            val current = store.session().use { session -> session.put(Contact("shared")).also { session.commit() } }
            val copy = VersionId(UUID.randomUUID())
            val key = IndexKey.text("shared")
            bytes.session().use { raw ->
                val definition = raw.indexes().single()
                val historical = raw.load(old)
                assertNotEquals(historical.type.typeId, raw.load(current).type.typeId)
                val batch = mapOf(copy to historical.copy(pinned = false))
                val stale = definition.copy(keyFormat = ProviderId("old-format"))
                assertFailsWith<IllegalArgumentException> {
                    raw.insertGraph(batch, indexKeys = mapOf(copy to mapOf(stale to setOf(key))))
                }
                raw.insertGraph(batch, indexKeys = mapOf(copy to mapOf(definition to setOf(key))))
                raw.commit()
            }
            store.rebuildIndex("exact")
            store.session().use {
                assertEquals(listOf(old, current, copy).sorted(), it.lookupIndex("exact", key))
            }
        }
    }

    @Test
    fun cascadingDeletionRemovesOnlyTheCollectedChildsEntries() {
        MVStoreByteStore(directory.resolve("cascade.mv")).use { bytes ->
            val store = bytes.objectStore {
                contacts()
                referenceClass<AddressBook>()
            }
            store.createIndex("words", words)
            val key = IndexKey.text("shared")
            store.session().use { session ->
                val child = Contact("shared")
                val separate = session.put(Contact("shared"))
                val first = session.put(AddressBook(child))
                val second = session.put(AddressBook(child))
                assertEquals(2, session.lookupIndex("words", key).size)
                session.delete(first)
                assertEquals(2, session.lookupIndex("words", key).size)
                session.delete(second)
                assertEquals(listOf(separate), session.lookupIndex("words", key))
                session.commit()
            }
        }
    }

    @Test
    fun cyclicBatchAndGarbageCollectionMaintainMembershipWithoutRetainingRows() {
        val path = directory.resolve("cycle.mv")
        val labels = ProviderId("node.label")
        MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                objectBuilderStrategy(PropertySetterObjectBuilderStrategy())
                referenceClass<Node>()
                indexProvider(labels, Node::class, format) { listOf(IndexKey.text(it.label)) }
            }
            store.createIndex("nodes", labels)
            store.session().use { owner ->
                val a = Node("same")
                a.next = Node("same", a)
                owner.put(a, topLevel = false)
                assertEquals(2, owner.lookupIndex("nodes", IndexKey.text("same")).size)
                owner.commit()
            }
        }
        MVStoreByteStore(path).use { bytes ->
            assertEquals(2L, bytes.collectGarbage())
            bytes.session().use { assertTrue(it.lookupIndex("nodes", IndexKey.text("same")).isEmpty()) }
        }
    }
}
