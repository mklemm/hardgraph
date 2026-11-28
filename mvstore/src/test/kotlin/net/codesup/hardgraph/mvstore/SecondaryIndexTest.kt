/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.nio.file.Path
import java.util.UUID
import kotlin.test.*
import net.codesup.hardgraph.core.codecs.impl.PropertySetterObjectBuilderStrategy
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.meta.ClassRegistryBuilder
import net.codesup.hardgraph.core.store.*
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
    fun enumeratesDistinctBinaryKeysAndResolvesExactRevisionsAfterReopen() {
        val path = directory.resolve("browse.mv")
        val empty = IndexKey.bytes(byteArrayOf())
        val prefix = IndexKey.bytes(byteArrayOf(-1))
        val longer = IndexKey.bytes(byteArrayOf(-1, 0))
        val first = VersionId(UUID.randomUUID())
        val second = first.next()
        MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                referenceClass<Contact>()
                indexProvider(binary, Contact::class, format) {
                    if (it.name == "first") listOf(empty, prefix) else listOf(prefix, longer)
                }
            }
            store.createIndex("contacts", binary)
            store.session().use { writer ->
                writer.put(first, Contact("first"))
                writer.put(second, Contact("second"))
                bytes.session().use { assertTrue(it.indexKeys("contacts").isEmpty()) }
                writer.commit()
            }
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.session().use { reader ->
                val keys = reader.indexKeys("contacts")
                assertEquals(3, keys.size)
                assertEquals(setOf(empty, prefix, longer), keys.toSet())
                assertEquals(listOf(first), reader.lookupIndex("contacts", empty))
                assertEquals(listOf(first, second), reader.lookupIndex("contacts", prefix))
                assertEquals(listOf(second), reader.lookupIndex("contacts", longer))
            }
        }
    }

    @Test
    fun statisticsCountCommittedRevisionsAndDistinctActiveKeysAcrossReopen() {
        val path = directory.resolve("overview.mv")
        val empty = StoreStatistics(0, 0, 0, 0, 0, 0, emptyMap())
        val expected = MVStoreByteStore(path).use { bytes ->
            assertEquals(empty, bytes.statistics())
            val store = bytes.objectStore { contacts() }
            store.createIndex("words", words)
            store.createIndex("raw", binary)
            val first = VersionId(UUID.randomUUID())
            store.session().use {
                it.put(first, Contact("blue"))
                it.put(first.next(), Contact("blue red"))
                it.put(Contact("red"), topLevel = false)
                assertEquals(mapOf("words" to 0L, "raw" to 0L), bytes.statistics().indexKeyCounts)
                it.commit()
            }
            val published = bytes.readSchema().classLayouts.map { it.id }
            val layout = store.classRegistry.layoutFor(Contact::class).id
            bytes.session().use { tx ->
                // Add a second metadata revision and an unrelated metadata row to exercise the header filter.
                val descriptor = tx.load(layout, StorePartition.Meta)
                tx.store(layout.next(), descriptor.type, descriptor.bytes, StorePartition.Meta)
                tx.store(VersionId(UUID.randomUUID()), StoredType(layout), byteArrayOf(), StorePartition.Meta)
                tx.commit()
            }
            StoreStatistics(published.distinctBy { it.objectId }.size.toLong(), published.size + 1L,
                2, 1, 2, 2, mapOf("words" to 2L, "raw" to 3L)).also {
                assertEquals(it, bytes.statistics())
            }
        }
        MVStoreByteStore(path).use { assertEquals(expected, it.statistics()) }
    }

    @Test
    fun indexPublicationSharesCommittedRevisionsOnlyAfterSuccessfulBackfill() {
        MVStoreByteStore(directory.resolve("index-publication.mv")).use { bytes ->
            val indexedLayouts = mutableSetOf<VersionId>()
            val observed = object : ByteStore by bytes {
                override fun session(): ByteStoreSession {
                    val tx = bytes.session()
                    return object : ByteStoreSession by tx {
                        override fun advanceSchemaHead(className: String, expected: VersionId?, revision: VersionId) {
                            check(revision !in indexedLayouts) { "Index creation already published $className" }
                            tx.advanceSchemaHead(className, expected, revision)
                        }
                    }
                }
            }
            var fail = true
            val store = observed.objectStore {
                referenceClass<Contact>()
                binaryIndexProvider(binary, Contact::class, format) {
                    check(!fail) { "Injected backfill failure" }
                    listOf(IndexKey.text("contact"))
                }
            }
            val layout = store.classRegistry.layoutFor(Contact::class).id
            bytes.session().use { tx ->
                // The binary provider uses only the header and accepts an empty payload.
                tx.store(VersionId(UUID.randomUUID()), StoredType(layout), byteArrayOf())
                tx.commit()
            }
            val failure = assertFailsWith<IllegalStateException> { store.createIndex("contacts", binary) }
            assertContains(failure.message.orEmpty(), "Injected backfill failure")
            assertTrue(bytes.readSchema().classLayouts.isEmpty())
            fail = false
            store.createIndex("contacts", binary)
            indexedLayouts.addAll(bytes.readSchema().classLayouts.map { it.id })
            assertContains(indexedLayouts, layout)
            store.publishSchema()
            assertEquals(layout, bytes.readSchema().latest(Contact::class.java.name)?.id)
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
    fun onlineReplacementReconcilesWritesDeletesAndCollectionAcrossBothSnapshots() {
        val path = directory.resolve("online.mv")
        val interrupted = directory.resolve("interrupted.mv")
        val replacement = ProviderId("contact.upper")
        val backfill = CountDownLatch(1)
        val resumeBackfill = CountDownLatch(1)
        val replay = CountDownLatch(1)
        val resumeReplay = CountDownLatch(1)
        val extracted = AtomicInteger()
        val base = IndexKey.text("base")

        MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                contacts()
                indexProvider(replacement, Contact::class, ProviderId("uppercase")) {
                    if (extracted.incrementAndGet() == 257) {
                        backfill.countDown()
                        check(resumeBackfill.await(15, TimeUnit.SECONDS))
                    }
                    if (it.name == "during scan") {
                        replay.countDown()
                        check(resumeReplay.await(15, TimeUnit.SECONDS))
                    }
                    listOf(IndexKey.text(it.name.uppercase()))
                }
            }
            store.createIndex("words", words)
            val original = store.session().use { session ->
                List(260) { session.put(Contact("base")) }.also { session.commit() }
            }
            val executor = Executors.newSingleThreadExecutor()
            val spanning = store.session()
            try {
                val started = CountDownLatch(1)
                val task = executor.submit {
                    started.countDown()
                    store.rebuildIndex("words", replacement)
                }
                assertTrue(started.await(10, TimeUnit.SECONDS))
                spanning.put(Contact("orphan"), topLevel = false)
                spanning.commit()
                assertTrue(backfill.await(10, TimeUnit.SECONDS))
                val added = store.session().use { session ->
                    assertEquals(original.sorted(), session.lookupIndex("words", base))
                    session.delete(original.first())
                    session.put(Contact("during scan")).also { session.commit() }
                }
                store.session().use { session ->
                    session.delete(original.last())
                    session.put(Contact("rolled back"))
                    session.rollback()
                }
                assertEquals(1L, store.collectGarbage())

                // A synced file image with a committed shadow batch and journal, before cleanup or activation.
                Files.copy(path, interrupted)
                resumeBackfill.countDown()
                assertTrue(replay.await(10, TimeUnit.SECONDS))
                store.session().use { session ->
                    assertEquals(listOf(added), session.lookupIndex("words", IndexKey.text("during")))
                    session.delete(added)
                    session.put(Contact("during replay"))
                    session.commit()
                }
                resumeReplay.countDown()
                task.get(15, TimeUnit.SECONDS)
            } finally {
                spanning.close()
                resumeBackfill.countDown()
                resumeReplay.countDown()
                executor.shutdownNow()
            }
        }

        MVStoreByteStore(interrupted).use { bytes ->
            val store = bytes.objectStore { contacts() }
            bytes.session().use { assertEquals(words, it.indexes().single().extractor) }
            store.session().use { session ->
                for (word in listOf("base", "orphan", "during", "rolled", "BASE")) {
                    val key = IndexKey.text(word)
                    val expected = session.query<Contact> { _, _, value -> key in words(value) }.map { it.first }.sorted()
                    assertEquals(expected, session.lookupIndex("words", key))
                }
                assertEquals(1, session.lookupIndex("words", IndexKey.text("during")).size)
            }
            store.rebuildIndex("words")
        }
        MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { contacts() }
            bytes.session().use { assertEquals(replacement, it.indexes().single().extractor) }
            store.session().use { session ->
                for (word in listOf("BASE", "base", "ORPHAN", "ROLLED BACK", "DURING SCAN", "DURING REPLAY")) {
                    val expected = session.query<Contact> { _, _, value -> value.name.uppercase() == word }.map { it.first }.sorted()
                    assertEquals(expected, session.lookupIndex("words", IndexKey.text(word)))
                }
                assertEquals(259, session.lookupIndex("words", IndexKey.text("BASE")).size)
                assertEquals(1, session.lookupIndex("words", IndexKey.text("DURING REPLAY")).size)
            }
        }
    }

    @Test
    fun reopenAfterActivationReclaimsRetiredGenerationAndKeepsPublishedDefinition() {
        val path = directory.resolve("activated.mv")
        val replacement = ProviderId("contact.upper")
        val generation = MVSecondaryIndexes.GENERATION_PREFIX + UUID.randomUUID()
        val id = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { contacts() }
            store.createIndex("words", words)
            val id = store.session().use { session -> session.put(Contact("one")).also { session.commit() } }
            // Stop at the durable cutover boundary, before the rebuild worker reclaims retired maps.
            bytes.session().use { worker ->
                worker.indexes.begin("words", generation)
                worker.indexes.add(generation, id, setOf(IndexKey.text("ONE")))
                worker.commit()
            }
            bytes.session().use { worker ->
                val definition = worker.indexes().single().copy(extractor = replacement)
                worker.indexes.activate(definition, generation)
                worker.commit()
            }
            id
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.session().use {
                assertEquals(replacement, it.indexes().single().extractor)
                assertEquals(listOf(id), it.lookupIndex("words", IndexKey.text("ONE")))
                assertTrue(it.lookupIndex("words", IndexKey.text("one")).isEmpty())
            }
        }
        org.h2.mvstore.MVStore.Builder().fileName(path.toString()).readOnly().open().use { file ->
            assertEquals(listOf(generation), file.mapNames.filter { it.startsWith(MVSecondaryIndexes.GENERATION_PREFIX) })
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
