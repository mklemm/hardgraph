package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.codecs.testClasses
import net.codesup.hardgraph.objectio.meta.ClassLayoutHistory
import net.codesup.hardgraph.objectio.meta.ClassLayoutVersion
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.StoredClassLayout
import net.codesup.hardgraph.objectio.meta.StoredClassRegistry
import net.codesup.hardgraph.objectio.meta.StoredPropertyLayout
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.StoredTypeRef
import net.codesup.hardgraph.objectio.stream.StreamDataSink
import org.h2.mvstore.MVMap
import org.h2.mvstore.MVStore
import org.h2.mvstore.tx.TransactionStore
import org.h2.mvstore.type.ByteArrayDataType
import org.h2.mvstore.type.ObjectDataType
import org.h2.mvstore.type.StringDataType
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame

class MVStoreObjectStoreTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun sessionsIsolatePendingWritesAndEndIndependently() {
        val file = directory.resolve("sessions.mv")
        val committedId = UUID.randomUUID()
        val discardedId = UUID.randomUUID()
        val type = StoredType(UUID.randomUUID())
        val payload = byteArrayOf(42)

        MVStoreObjectStore(file).use { store ->
            store.session().use { writer ->
                store.session().use { other ->
                    writer.store(committedId, type, payload)
                    other.store(discardedId, type, payload)
                    assertContentEquals(payload, writer.load(committedId).bytes)
                    assertFailsWith<NoSuchElementException> { other.load(committedId) }
                    assertFailsWith<NoSuchElementException> { writer.load(discardedId) }

                    writer.commit()
                    assertFailsWith<IllegalStateException> { writer.load(committedId) }
                    assertContentEquals(payload, other.load(committedId).bytes)
                    other.rollback()
                    assertFailsWith<IllegalStateException> { other.store(discardedId, type, payload) }
                }
            }
        }

        MVStoreObjectStore(file).use { store ->
            store.session().use { reader ->
                assertContentEquals(payload, reader.load(committedId).bytes)
                assertFailsWith<NoSuchElementException> { reader.load(discardedId) }
            }
        }
    }

    @Test
    fun closingSessionsAndStoreRollsBackUnfinishedTransactions() {
        val file = directory.resolve("unfinished.mv")
        val sessionId = UUID.randomUUID()
        val storeId = UUID.randomUUID()
        val type = StoredType(UUID.randomUUID())
        val payload = byteArrayOf(42)

        val unfinished = MVStoreObjectStore(file).use { store ->
            store.session().use { it.store(sessionId, type, payload) }
            store.session().also {
                assertFailsWith<NoSuchElementException> { it.load(sessionId) }
                it.store(storeId, type, payload)
            }
        }
        assertFailsWith<IllegalStateException> { unfinished.commit() }

        MVStoreObjectStore(file).use { store ->
            store.session().use { reader ->
                assertFailsWith<NoSuchElementException> { reader.load(sessionId) }
                assertFailsWith<NoSuchElementException> { reader.load(storeId) }
            }
        }
    }

    @Test
    fun recoversAnUnfinishedTransactionAfterAnInterruptedClose() {
        val file = directory.resolve("recovery.mv")
        val pendingId = UUID.randomUUID()
        val committedId = UUID.randomUUID()
        val type = StoredType(UUID.randomUUID())
        val payload = byteArrayOf(42)
        MVStoreObjectStore(file).use { store ->
            store.session().use {
                it.store(committedId, type, payload)
                it.commit()
            }
        }

        val database = MVStore.Builder().fileName(file.toString()).autoCommitDisabled().open()
        try {
            val transactions = TransactionStore(database).also { it.init() }
            val pending = transactions.begin().openMap(
                "hardgraph.objects.tx", ObjectDataType(), ByteArrayDataType.INSTANCE,
            )
            pending[pendingId] = checkNotNull(pending[committedId])
            database.commit()
        } finally {
            database.closeImmediately()
        }

        MVStoreObjectStore(file).use { store ->
            store.session().use { reader ->
                assertContentEquals(payload, reader.load(committedId).bytes)
                assertFailsWith<NoSuchElementException> { reader.load(pendingId) }
            }
        }
    }

    @Test
    fun persistsPayloadAndMetadataTogetherAcrossReopen() {
        val file = directory.resolve("objects.mv")
        val id = UUID.randomUUID()
        val originalType = StoredType(UUID.randomUUID())
        val replacementType = StoredType(
            typeId = UUID.randomUUID(),
            elementType = StoredTypeRef(UUID.randomUUID(), true, TypeKind.ReferenceType),
            mapKeyType = StoredTypeRef(UUID.randomUUID(), false, TypeKind.ValueType),
        )
        val original = byteArrayOf(0, -1, 42)
        MVStoreObjectStore(file).use { store ->
            assertFailsWith<NoSuchElementException> { store.load(id) }
            store.store(id, originalType, original)
            original[0] = 99
            store.load(id).bytes[1] = 99
            store.commit()
        }

        MVStoreObjectStore(file).use { store ->
            val record = store.load(id)
            assertEquals(originalType, record.type)
            assertContentEquals(byteArrayOf(0, -1, 42), record.bytes)
            store.store(id, replacementType, byteArrayOf())
            store.commit()
        }

        MVStoreObjectStore(file).use { store ->
            val record = store.load(id)
            assertEquals(replacementType, record.type)
            assertContentEquals(byteArrayOf(), record.bytes)
        }
    }

    @Test
    fun rollsBackPendingInsertsAndOverwrites() {
        val file = directory.resolve("rollback.mv")
        val originalId = UUID.randomUUID()
        val newId = UUID.randomUUID()
        val originalType = StoredType(UUID.randomUUID())
        val replacementType = StoredType(UUID.randomUUID())
        val original = byteArrayOf(1)
        val replacement = byteArrayOf(2)

        MVStoreObjectStore(file).use { backend ->
            val store: ObjectStore = backend
            store.store(newId, replacementType, replacement)
            store.rollback()
            assertFailsWith<NoSuchElementException> { store.load(newId) }

            store.store(originalId, originalType, original)
            store.commit()

            store.store(originalId, replacementType, replacement)
            store.store(newId, replacementType, replacement)
            assertEquals(replacementType, store.load(originalId).type)
            assertContentEquals(replacement, store.load(newId).bytes)
            store.rollback()
            assertEquals(originalType, store.load(originalId).type)
            assertContentEquals(original, store.load(originalId).bytes)
            assertFailsWith<NoSuchElementException> { store.load(newId) }

            store.store(newId, replacementType, replacement)
            store.commit()
        }

        MVStoreObjectStore(file).use { store ->
            assertContentEquals(original, store.load(originalId).bytes)
            assertContentEquals(replacement, store.load(newId).bytes)
        }
    }

    @Test
    fun closeDiscardsPendingWritesEvenWhenTheyExceedTheDefaultAutoCommitBuffer() {
        val file = directory.resolve("close.mv")
        val committedId = UUID.randomUUID()
        val pendingIds = List(32) { UUID.randomUUID() }
        val type = StoredType(UUID.randomUUID())
        val committed = byteArrayOf(1)
        val pending = ByteArray(1024 * 1024) { 2 }

        MVStoreObjectStore(file).use { store ->
            store.store(committedId, type, committed)
            store.commit()
            store.store(committedId, type, pending)
            for (id in pendingIds) {
                store.store(id, type, pending)
            }
        }

        MVStoreObjectStore(file).use { store ->
            assertContentEquals(committed, store.load(committedId).bytes)
            for (id in pendingIds) {
                assertFailsWith<NoSuchElementException> { store.load(id) }
            }
        }
    }

    @Test
    fun migratesLegacyStringKeysToTheTransactionalUuidMap() {
        val file = directory.resolve("legacy.mv")
        val id = UUID.randomUUID()
        val type = StoredType(
            typeId = UUID.randomUUID(),
            elementType = StoredTypeRef(UUID.randomUUID(), true, TypeKind.ReferenceType),
            mapKeyType = StoredTypeRef(UUID.randomUUID(), false, TypeKind.ValueType),
        )
        val payload = byteArrayOf(0, -1, 42)
        val legacyRecord = writeLegacyRecord(file, id, type, payload)

        repeat(2) {
            MVStoreObjectStore(file).use { store ->
                val record = store.load(id)
                assertEquals(type, record.type)
                assertContentEquals(payload, record.bytes)
            }
        }

        MVStore.Builder().fileName(file.toString()).readOnly().open().use { database ->
            assertFalse(database.hasMap("hardgraph.objects"))
            val transactions = TransactionStore(database).also { it.init() }
            val transaction = transactions.begin()
            try {
                val objects = transaction.openMap(
                    "hardgraph.objects.tx", ObjectDataType(), ByteArrayDataType.INSTANCE,
                )
                assertEquals(listOf(id), objects.keys.toList())
                assertContentEquals(legacyRecord, objects[id])
            } finally {
                transaction.rollback()
            }
        }
    }

    @Test
    fun migratesRawUuidKeysAndPrefersNewerMapsForDuplicateKeys() {
        val file = directory.resolve("both-maps.mv")
        val id = UUID.randomUUID()
        val legacyOnlyId = UUID.randomUUID()
        val rawUuidId = UUID.randomUUID()
        val currentType = StoredType(UUID.randomUUID())
        val legacyType = StoredType(UUID.randomUUID())
        val currentPayload = byteArrayOf(1)
        val legacyPayload = byteArrayOf(2)
        MVStoreObjectStore(file).use {
            it.store(id, currentType, currentPayload)
            it.commit()
        }
        val legacyRecord = writeLegacyRecord(file, id, legacyType, legacyPayload)
        writeLegacyRecord(file, legacyOnlyId, legacyType, legacyPayload)
        writeLegacyRecord(file, rawUuidId, legacyType, byteArrayOf(3))

        MVStore.open(file.toString()).use { database ->
            val objects = database.openMap(
                "hardgraph.objects.uuid",
                MVMap.Builder<UUID, ByteArray>()
                    .keyType(ObjectDataType())
                    .valueType(ByteArrayDataType.INSTANCE),
            )
            objects[id] = legacyRecord
            objects[rawUuidId] = legacyRecord
        }

        MVStoreObjectStore(file).use { store ->
            val current = store.load(id)
            assertEquals(currentType, current.type)
            assertContentEquals(currentPayload, current.bytes)
            val migrated = store.load(legacyOnlyId)
            assertEquals(legacyType, migrated.type)
            assertContentEquals(legacyPayload, migrated.bytes)
            assertContentEquals(legacyPayload, store.load(rawUuidId).bytes)
        }

        MVStore.Builder().fileName(file.toString()).readOnly().open().use { database ->
            assertFalse(database.hasMap("hardgraph.objects"))
            assertFalse(database.hasMap("hardgraph.objects.uuid"))
        }
    }

    @Test
    fun decodesAnObjectFromAReopenedStore() {
        val file = directory.resolve("objects.mv")
        val message = Message("Grüße")
        val (id, registry) = MVStoreObjectStore(file).use { store ->
            testClasses(store) { referenceClass(Message::class) }.use { fixture ->
                val id = fixture.session.put(message)
                fixture.session.commit()
                id to fixture.classRegistry
            }
        }

        MVStoreObjectStore(file).use { store ->
            testClasses(store, registry).use { fixture ->
                assertEquals(message, fixture.session.get(id, Message::class))
            }
        }
    }

    @Test
    fun reloadsRegistryMetadataAfterReopeningTheStore() {
        val file = directory.resolve("metadata.mv")
        val message = Message("Grüße")
        val (metadataId, metadataRegistry, expected) = MVStoreObjectStore(file).use { store ->
            val metadata = testClasses(store) {
                referenceClasses(Envelope::class, Message::class)
            }.use { fixture ->
                fixture.session.put(Envelope(message, message))
                fixture.session.commit()
                val versions = fixture.session.service.metadataTracker.storedTypes
                // Use the registered ArrayList codec for each metadata sequence.
                val histories = listOf(Envelope::class, Message::class).mapTo(ArrayList()) { type ->
                    val layout = fixture.classRegistry.layoutFor(type)
                    val version = versions.getValue(layout.id)
                    val storedLayout = version.layout.copy(propertyLayouts = ArrayList(version.layout.propertyLayouts))
                    ClassLayoutHistory(layout.id, arrayListOf(version.copy(layout = storedLayout)))
                }
                StoredClassRegistry(histories)
            }

            testClasses(store) {
                referenceClass(StoredClassRegistry::class)
                valueClasses(
                    ClassLayoutHistory::class,
                    ClassLayoutVersion::class,
                    StoredClassLayout::class,
                    StoredPropertyLayout::class,
                    StoredTypeRef::class,
                )
                simpleValueClasses {
                    ser<TypeKind>({ putString(it.name) }, { TypeKind.valueOf(getString()) })
                }
            }.use { fixture ->
                val id = fixture.session.put(metadata)
                fixture.session.commit()
                Triple(id, fixture.classRegistry, metadata)
            }
        }

        MVStoreObjectStore(file).use { store ->
            testClasses(store, metadataRegistry).use { fixture ->
                val restored = fixture.session.get(metadataId, StoredClassRegistry::class)
                assertEquals(expected, restored)
                val (envelopeLayout, messageLayout) = restored.classLayoutHistories.map { it.versions.single().layout }
                assertEquals(setOf("first", "second"), envelopeLayout.propertyLayouts.map { it.name }.toSet())
                assertEquals("text", messageLayout.propertyLayouts.single().name)
            }
        }
    }

    @Test
    fun decodesAnObjectGraphUsingLayoutHistoryAfterReopen() {
        val file = directory.resolve("graph.mv")
        val message = Message("Grüße")
        val original = Envelope(message, message)
        val (id, history) = MVStoreObjectStore(file).use { store ->
            testClasses(store) {
                referenceClasses(Envelope::class, Message::class)
            }.use { fixture ->
                val id = fixture.session.put(original)
                fixture.session.commit()
                val layouts = listOf(
                    fixture.classRegistry.layoutFor(Envelope::class),
                    fixture.classRegistry.layoutFor(Message::class),
                )
                val history = StoredClassRegistry(layouts.map { layout ->
                    val version = ClassLayoutVersion(layout.id, StoredClassLayout(layout.kClass.java.name, emptyList()))
                    ClassLayoutHistory(layout.id, listOf(version))
                })
                id to history
            }
        }

        val readingRegistry = ClassRegistry.fromStored(history) {
            referenceClasses(Message::class, Envelope::class)
        }
        val envelopeTypeId = readingRegistry.layoutFor(Envelope::class).id
        val messageTypeId = readingRegistry.layoutFor(Message::class).id
        assertNotEquals(envelopeTypeId, messageTypeId)

        MVStoreObjectStore(file).use { store ->
            testClasses(store, readingRegistry).use { fixture ->
                assertEquals(envelopeTypeId, fixture.session.storeSession.load(id).type.typeId)
                val restored = fixture.session.get(id, Envelope::class)
                assertEquals(original, restored)
                assertSame(restored.first, restored.second)
                val messageId = readingRegistry.identityStrategy.getId(restored.first)
                assertEquals(messageTypeId, fixture.session.storeSession.load(messageId).type.typeId)
            }
        }
    }

    @Test
    fun retriesAnObjectGraphInANewSessionAfterRollback() {
        val file = directory.resolve("retry.mv")
        val message = Message("retry")
        val original = Envelope(message, message)
        val (id, registry) = MVStoreObjectStore(file).use { store ->
            val (firstId, messageId, registry) = testClasses(store) {
                referenceClasses(Envelope::class, Message::class)
            }.use { fixture ->
                val firstId = fixture.session.put(original)
                val messageId = fixture.classRegistry.identityStrategy.getId(message)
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

        MVStoreObjectStore(file).use { store ->
            testClasses(store, registry).use { fixture ->
                val restored = fixture.session.get(id, Envelope::class)
                assertEquals(original, restored)
                assertSame(restored.first, restored.second)
            }
        }
    }

    private fun writeLegacyRecord(file: Path, id: UUID, type: StoredType, payload: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        StreamDataSink(output).use { sink ->
            sink.putByte(1)
            sink.putUuid(type.typeId)
            for (typeRef in listOf(type.elementType, type.mapKeyType)) {
                sink.nullable(typeRef) {
                    putUuid(it.typeId)
                    putBoolean(it.isNullable)
                    putString(it.kind.name)
                }
            }
            sink.putBytes(payload)
        }
        val record = output.toByteArray()
        MVStore.open(file.toString()).use { database ->
            val objects = database.openMap(
                "hardgraph.objects",
                MVMap.Builder<String, ByteArray>()
                    .keyType(StringDataType.INSTANCE)
                    .valueType(ByteArrayDataType.INSTANCE),
            )
            objects[id.toString()] = record
        }
        return record
    }

    data class Envelope(val first: Message, val second: Message)
    data class Message(val text: String)
}
