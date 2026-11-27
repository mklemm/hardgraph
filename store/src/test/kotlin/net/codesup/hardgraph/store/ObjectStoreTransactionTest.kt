/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import net.codesup.hardgraph.objectio.codecs.testClasses
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.store.MVStoreByteStoreTest.Envelope
import net.codesup.hardgraph.store.MVStoreByteStoreTest.GraphBranch
import net.codesup.hardgraph.store.MVStoreByteStoreTest.Message
import net.codesup.hardgraph.store.MVStoreByteStoreTest.Receipt
import org.junit.jupiter.api.io.TempDir

/** Verifies atomic object and metadata writes across commits, overlapping sessions, rollback and reopen. */
class ObjectStoreTransactionTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun failedParentEncoderRollsBackChildAndEarlierWritesOnCommit() {
        val path = directory.resolve("failed-graph-write.mv")
        val childId = VersionId(UUID.randomUUID())
        val failure = IllegalStateException("failed after encoding child")
        MVStoreByteStore(path).use { bytes ->
            val objects = bytes.objectStore {
                referenceClass<Message>()
                referenceClass<GraphBranch> {
                    codecFormat("test.failing-branch", 1u)
                    encoder { context, branch ->
                        context.writeHardReference(this, context.store(childId, branch.leaf))
                        throw failure
                    }
                    decoder { _, _ -> error("No failed graph should be readable") }
                }
            }
            objects.session().use { session ->
                val earlier = session.put(Message("earlier write"))
                assertSame(failure, assertFailsWith<IllegalStateException> {
                    session.put(GraphBranch(Message("child")))
                })
                assertEquals(Message("child"), session.get(childId, Message::class))
                assertTrue(session.isPinned(earlier))
                assertSame(failure, assertFailsWith<IllegalStateException> { session.commit() }.cause)
            }
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.session().use { session ->
                for (partition in StorePartition.entries) {
                    assertTrue(session.queryBytes(partition) { _, _, _ -> true }.isEmpty())
                }
            }
        }
    }

    @Test
    fun persistsPayloadAndMetadataTogetherAcrossReopen() {
        val file = directory.resolve("objects.mv")
        val id = VersionId(UUID.randomUUID())
        val nextId = id.next()
        val originalType = StoredType(VersionId(UUID.randomUUID()))
        val replacementType = StoredType(
            typeId = VersionId(UUID.randomUUID()),
            elementType = StoredTypeRef(VersionId(UUID.randomUUID()), true, TypeKind.ReferenceType),
            mapKeyType = StoredTypeRef(VersionId(UUID.randomUUID()), false, TypeKind.ValueType),
        )
        val original = byteArrayOf(0, -1, 42)
        MVStoreByteStore(file).use { backend ->
            backend.session().use { store ->
                assertFailsWith<NoSuchElementException> { store.load(id) }
                store.store(id, originalType, original)
                original[0] = 99
                store.load(id).bytes[1] = 99
                store.commit()
            }
        }

        MVStoreByteStore(file).use { backend ->
            backend.session().use { store ->
                val record = store.load(id)
                assertEquals(originalType, record.type)
                assertContentEquals(byteArrayOf(0, -1, 42), record.bytes)
                store.store(nextId, replacementType, byteArrayOf())
                store.commit()
            }
        }

        MVStoreByteStore(file).use { backend ->
            backend.session().use { store ->
                val record = store.load(nextId)
                assertEquals(replacementType, record.type)
                assertContentEquals(byteArrayOf(), record.bytes)
            }
        }
    }

    @Test
    fun decodesAnObjectFromAReopenedStore() {
        val file = directory.resolve("objects.mv")
        val message = Message("Grüße")
        val (id, registry) = MVStoreByteStore(file).use { store ->
            testClasses(store) { referenceClass(Message::class) }.use { fixture ->
                val id = fixture.session.put(message)
                fixture.session.commit()
                id to fixture.classRegistry
            }
        }

        MVStoreByteStore(file).use { store ->
            testClasses(store, registry).use { fixture ->
                assertEquals(message, fixture.session.get(id, Message::class))
            }
        }
    }

    @Test
    fun reloadsRegistryMetadataAndDecodesAnObjectGraphAfterReopen() {
        val file = directory.resolve("metadata.mv")
        val message = Message("Grüße")
        val original = Envelope(message, message)
        val (id, layoutIds) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClasses(Envelope::class, Message::class) }
            val id = server.session().use { session ->
                session.put(original).also { session.commit() }
            }
            id to server.classRegistry.classes
                .filter { it.kClass in setOf(Envelope::class, Message::class, Any::class) }
                .associate { it.kClass to it.id }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClasses(Message::class, Envelope::class) }
            val registry = server.classRegistry
            assertEquals(layoutIds, registry.classes.filter { it.kClass in layoutIds }.associate { it.kClass to it.id })
            assertEquals(layoutIds.values.toSet(), storedLayoutIds(store))
            val envelopeTypeId = registry.layoutFor(Envelope::class).id
            val messageTypeId = registry.layoutFor(Message::class).id
            assertNotEquals(envelopeTypeId, messageTypeId)

            server.session().use { session ->
                assertEquals(envelopeTypeId, session.storeSession.load(id).type.typeId)
                val restored = session.get(id, Envelope::class)
                assertEquals(original, restored)
                assertSame(restored.first, restored.second)
                val messageId = registry.layoutFor(Message::class).identityManager.obtainId(restored.first)
                assertEquals(messageTypeId, session.storeSession.load(messageId).type.typeId)
            }
        }
    }

    @Test
    fun preservesExistingAndNewLayoutIdsAcrossReopen() {
        val file = directory.resolve("extended-registry.mv")
        val message = Message("Grüße")
        val receipt = Receipt(42)

        val (messageId, originalLayoutIds) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(Message::class) }
            val id = server.session().use { session ->
                session.put(message).also { session.commit() }
            }
            id to server.classRegistry.classes.filter { it.kClass == Message::class || it.kClass == Receipt::class }.associate { it.kClass to it.id }
        }

        val (receiptId, receiptLayoutId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(Receipt::class) }
            val layoutIds = server.classRegistry.classes.filter { it.kClass == Message::class || it.kClass == Receipt::class }.associate { it.kClass to it.id }
            val newLayoutId = layoutIds.getValue(Receipt::class)
            assertEquals(originalLayoutIds, layoutIds - Receipt::class)
            assertFalse(newLayoutId in originalLayoutIds.values)
            val id = server.session().use { session ->
                session.put(receipt).also { session.commit() }
            }
            id to newLayoutId
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            val layoutIds = server.classRegistry.classes.filter { it.kClass == Message::class || it.kClass == Receipt::class }.associate { it.kClass to it.id }
            assertEquals(originalLayoutIds + (Receipt::class to receiptLayoutId), layoutIds)
            server.session().use { session ->
                assertEquals(message, session.get(messageId, Message::class))
                assertEquals(receipt, session.get(receiptId, Receipt::class))
            }
        }
    }

    @Test
    fun persistsOnlyTheCommittedSessionsObjectAndLayout() {
        val file = directory.resolve("session-metadata.mv")
        val message = Message("committed")
        val receipt = Receipt(42)
        val (messageId, receiptId, committedLayoutIds) = MVStoreByteStore(file).use { store ->
            val committingServer = store.objectStore { referenceClass(Message::class) }
            val rollingBackServer = store.objectStore { referenceClass(Receipt::class) }

            committingServer.session().use { writer ->
                rollingBackServer.session().use { other ->
                    val messageId = writer.put(message)
                    val receiptId = other.put(receipt)
                    assertEquals(receipt, other.get(receiptId, Receipt::class))

                    writer.commit()
                    other.rollback()
                    Triple(messageId, receiptId, committingServer.classRegistry.classes.filter { it.kClass == Message::class }.associate { it.kClass to it.id })
                }
            }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            val layoutIds = server.classRegistry.classes.filter { it.kClass == Message::class || it.kClass == Receipt::class }.associate { it.kClass to it.id }
            assertEquals(committedLayoutIds, layoutIds)
            assertFalse(Receipt::class in layoutIds)
            server.session().use { session ->
                assertEquals(committedLayoutIds.getValue(Message::class), session.storeSession.load(messageId).type.typeId)
                assertEquals(message, session.get(messageId, Message::class))
                assertFailsWith<NoSuchElementException> { session.storeSession.load(receiptId) }
            }
        }
    }

    @Test
    fun persistsObjectsAndLayoutsFromTwoOverlappingCommits() {
        val file = directory.resolve("overlapping-commits.mv")
        val message = Message("first commit")
        val receipt = Receipt(42)
        val (messageRecord, receiptRecord) = MVStoreByteStore(file).use { store ->
            store.objectStore().session().use { it.commit() }
            val firstServer = store.objectStore { referenceClass(Message::class) }
            val secondServer = store.objectStore { referenceClass(Receipt::class) }
            firstServer.session().use { first ->
                secondServer.session().use { second ->
                    val messageId = first.put(message)
                    val receiptId = second.put(receipt)
                    first.commit()
                    second.commit()
                    (messageId to firstServer.classRegistry.layoutFor(Message::class).id) to
                        (receiptId to secondServer.classRegistry.layoutFor(Receipt::class).id)
                }
            }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            val (messageId, messageLayoutId) = messageRecord
            val (receiptId, receiptLayoutId) = receiptRecord
            assertEquals(messageLayoutId, server.classRegistry.layoutFor(Message::class).id)
            assertEquals(receiptLayoutId, server.classRegistry.layoutFor(Receipt::class).id)
            server.session().use { session ->
                assertEquals(message, session.get(messageId, Message::class))
                assertEquals(receipt, session.get(receiptId, Receipt::class))
            }
        }
    }

    @Test
    fun commitsTwoOverlappingSessionsUsingTheSamePersistedLayoutId() {
        val file = directory.resolve("shared-layout-commits.mv")
        val firstReceipt = Receipt(42)
        val secondReceipt = Receipt(43)
        val layoutId = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(Receipt::class) }
            server.session().use { session ->
                val id = session.put(Receipt(0))
                session.delete(id)
                session.commit()
            }
            server.classRegistry.layoutFor(Receipt::class).id
        }

        val (firstId, secondId) = MVStoreByteStore(file).use { store ->
            val firstServer = store.objectStore()
            val secondServer = store.objectStore()
            assertEquals(layoutId, firstServer.classRegistry.layoutFor(Receipt::class).id)
            assertEquals(layoutId, secondServer.classRegistry.layoutFor(Receipt::class).id)
            firstServer.session().use { first ->
                secondServer.session().use { second ->
                    val firstId = first.put(firstReceipt)
                    val secondId = second.put(secondReceipt)
                    first.commit()
                    second.commit()
                    firstId to secondId
                }
            }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            assertEquals(layoutId, server.classRegistry.layoutFor(Receipt::class).id)
            server.session().use { session ->
                assertEquals(layoutId, session.storeSession.load(firstId).type.typeId)
                assertEquals(layoutId, session.storeSession.load(secondId).type.typeId)
                assertEquals(firstReceipt, session.get(firstId, Receipt::class))
                assertEquals(secondReceipt, session.get(secondId, Receipt::class))
            }
        }
    }

    @Test
    fun preservesTheSharedLayoutWhenOneOverlappingSessionRollsBack() {
        val file = directory.resolve("shared-layout-rollback.mv")
        val committed = Receipt(42)
        val discarded = Receipt(43)
        val layoutId = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(Receipt::class) }
            server.session().use { session ->
                val id = session.put(Receipt(0))
                session.delete(id)
                session.commit()
            }
            server.classRegistry.layoutFor(Receipt::class).id
        }

        val (committedId, discardedId) = MVStoreByteStore(file).use { store ->
            val firstServer = store.objectStore()
            val secondServer = store.objectStore()
            firstServer.session().use { first ->
                secondServer.session().use { second ->
                    val firstId = first.put(committed)
                    val secondId = second.put(discarded)
                    assertEquals(layoutId, first.storeSession.load(firstId).type.typeId)
                    assertEquals(layoutId, second.storeSession.load(secondId).type.typeId)
                    first.commit()
                    second.rollback()
                    firstId to secondId
                }
            }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            assertEquals(layoutId, server.classRegistry.layoutFor(Receipt::class).id)
            server.session().use { session ->
                assertEquals(layoutId, session.storeSession.load(committedId).type.typeId)
                assertEquals(committed, session.get(committedId, Receipt::class))
                assertFailsWith<NoSuchElementException> { session.get(discardedId, Receipt::class) }
            }
        }
    }

    @Test
    fun rejectsAConflictingLayoutIdFromAnOverlappingSession() {
        val file = directory.resolve("conflicting-layouts.mv")
        val committed = Receipt(42)
        val rejected = Receipt(43)
        val (committedId, rejectedId, committedLayoutId) = MVStoreByteStore(file).use { store ->
            // Share the default layout IDs so the conflict is specific to Receipt.
            store.objectStore().session().use { it.commit() }
            val firstServer = store.objectStore { referenceClass(Receipt::class) }
            val secondServer = store.objectStore { referenceClass(Receipt::class) }
            val firstLayoutId = firstServer.classRegistry.layoutFor(Receipt::class).id
            val secondLayoutId = secondServer.classRegistry.layoutFor(Receipt::class).id
            assertNotEquals(firstLayoutId, secondLayoutId)

            firstServer.session().use { first ->
                secondServer.session().use { second ->
                    val firstId = first.put(committed)
                    val secondId = second.put(rejected)
                    assertNotEquals(firstId, secondId)
                    assertEquals(secondLayoutId, second.storeSession.load(secondId).type.typeId)
                    first.commit()
                    val failure = assertFailsWith<IllegalStateException> { second.commit() }
                    assertContains(checkNotNull(failure.message), "Layout ID for ${Receipt::class.java.name}")
                    Triple(firstId, secondId, firstLayoutId)
                }
            }
        }

        val retriedId = MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            assertEquals(committedLayoutId, server.classRegistry.layoutFor(Receipt::class).id)
            assertEquals(setOf(committedLayoutId, server.classRegistry.layoutFor(Any::class).id), storedLayoutIds(store))
            server.session().use { session ->
                assertEquals(committedLayoutId, session.storeSession.load(committedId).type.typeId)
                assertEquals(committed, session.get(committedId, Receipt::class))
                assertFailsWith<NoSuchElementException> { session.storeSession.load(rejectedId) }
                val id = session.put(rejected)
                assertEquals(committedLayoutId, session.storeSession.load(id).type.typeId)
                session.commit()
                id
            }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            assertEquals(committedLayoutId, server.classRegistry.layoutFor(Receipt::class).id)
            server.session().use { session ->
                assertEquals(committedLayoutId, session.storeSession.load(committedId).type.typeId)
                assertEquals(committedLayoutId, session.storeSession.load(retriedId).type.typeId)
                assertEquals(committed, session.get(committedId, Receipt::class))
                assertEquals(rejected, session.get(retriedId, Receipt::class))
            }
        }
    }

    @Test
    fun rollbackDiscardsNewLayoutAndObjectAcrossReopen() {
        val file = directory.resolve("rolled-back-registry.mv")
        val message = Message("Grüße")
        val receipt = Receipt(42)

        val (messageId, originalLayoutIds) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(Message::class) }
            val id = server.session().use { session ->
                session.put(message).also { session.commit() }
            }
            id to server.classRegistry.classes.filter { it.kClass == Message::class || it.kClass == Receipt::class }.associate { it.kClass to it.id }
        }

        val (receiptId, receiptLayoutId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(Receipt::class) }
            val layoutId = server.classRegistry.layoutFor(Receipt::class).id
            val id = server.session().use { session ->
                val id = session.put(receipt)
                assertEquals(layoutId, session.storeSession.load(id).type.typeId)
                assertEquals(receipt, session.get(id, Receipt::class))
                session.rollback()
                id
            }
            id to layoutId
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            val layoutIds = server.classRegistry.classes.filter { it.kClass == Message::class || it.kClass == Receipt::class }.associate { it.kClass to it.id }
            assertFalse(Receipt::class in layoutIds)
            assertFalse(receiptLayoutId in layoutIds.values)
            assertEquals(originalLayoutIds, layoutIds)
            server.session().use { session ->
                assertFailsWith<NoSuchElementException> { session.storeSession.load(receiptId) }
                assertEquals(message, session.get(messageId, Message::class))
            }
        }
    }

    @Test
    fun retriesAnObjectGraphInANewSessionAfterRollback() {
        val file = directory.resolve("retry.mv")
        val message = Message("retry")
        val original = Envelope(message, message)
        val (id, registry) = MVStoreByteStore(file).use { store ->
            val (firstId, messageId, registry) = testClasses(store) {
                referenceClasses(Envelope::class, Message::class)
            }.use { fixture ->
                val firstId = fixture.session.put(original)
                val messageId = fixture.classRegistry.layoutFor(Message::class).identityManager.obtainId(message)
                assertEquals(original, fixture.session.get(firstId, Envelope::class))
                fixture.session.rollback()
                Triple(firstId, messageId, fixture.classRegistry)
            }

            testClasses(store, registry).use { fixture ->
                assertFailsWith<NoSuchElementException> { fixture.session.storeSession.load(firstId) }
                assertFailsWith<NoSuchElementException> { fixture.session.storeSession.load(messageId) }

                val retriedId = fixture.session.put(original)
                assertEquals(firstId, retriedId)
                fixture.session.commit()
                retriedId to registry
            }
        }

        MVStoreByteStore(file).use { store ->
            testClasses(store, registry).use { fixture ->
                val restored = fixture.session.get(id, Envelope::class)
                assertEquals(original, restored)
                assertSame(restored.first, restored.second)
            }
        }
    }
}
