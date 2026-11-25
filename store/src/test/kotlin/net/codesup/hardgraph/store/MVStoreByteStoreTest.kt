package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.codecs.testClasses
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.codecs.ClassValueCodec
import net.codesup.hardgraph.objectio.codecs.impl.DefaultClassValueCodecFactory
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.codecs.impl.ValueConstructorObjectBuilderStrategy
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.StoredTypeRef
import org.h2.mvstore.MVStore
import org.h2.mvstore.tx.TransactionStore
import org.h2.mvstore.type.ByteArrayDataType
import org.h2.mvstore.type.ObjectDataType
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertSame

class MVStoreByteStoreTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun decodesObjectsWrittenWithBothLayoutVersionsAfterReopen() {
        val file = directory.resolve("layout-versions.mv")
        val original = VersionedReceipt(42)
        val updated = VersionedReceipt(43, "second version")
        val (originalId, originalLayoutId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { registerOriginalReceiptLayout() }
            val id = server.session().use { session -> session.put(original).also { session.commit() } }
            id to server.classRegistry.layoutFor(VersionedReceipt::class).id
        }

        val (updatedId, updatedLayoutId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClass(VersionedReceipt::class) }
            val layoutId = server.classRegistry.layoutFor(VersionedReceipt::class).id
            assertNotEquals(originalLayoutId, layoutId)
            val id = server.session().use { session -> session.put(updated).also { session.commit() } }
            id to layoutId
        }

        MVStoreByteStore(file).use { store ->
            val constructed = mutableListOf<UUID>()
            val factory = DefaultClassValueCodecFactory<VersionedReceipt>()
            val server = store.objectStore {
                referenceClass(VersionedReceipt::class) {
                    setCodecFactory(object : CodecFactory<VersionedReceipt> {
                        override fun createCodec(
                            codecRegistryBuilder: CodecRegistryBuilder,
                            classLayout: ClassLayout<VersionedReceipt>,
                        ): ClassValueCodec<VersionedReceipt> {
                            constructed.add(classLayout.id)
                            return factory.createCodec(codecRegistryBuilder, classLayout)
                        }
                    })
                }
            }
            val expected = mapOf(originalLayoutId to 1, updatedLayoutId to 1)
            assertEquals(expected, constructed.groupingBy { it }.eachCount())
            assertEquals(updatedLayoutId, server.classRegistry.layoutFor(VersionedReceipt::class).id)
            server.session().use { session ->
                assertEquals(originalLayoutId, session.storeSession.load(originalId).type.typeId)
                assertEquals(updatedLayoutId, session.storeSession.load(updatedId).type.typeId)
                assertEquals(original, session.get(originalId, VersionedReceipt::class))
                assertEquals(updated, session.get(updatedId, VersionedReceipt::class))
            }
            assertEquals(expected, constructed.groupingBy { it }.eachCount())
        }
    }

    @Test
    fun decodesBothGraphVersionsWhenAReferencedLayoutChanges() {
        val file = directory.resolve("referenced-layout-versions.mv")
        val original = VersionedEnvelope(VersionedReceipt(42))
        val updated = VersionedEnvelope(VersionedReceipt(43, "second version"))

        val (originalId, originalParentId, originalChildId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore {
                referenceClass(VersionedEnvelope::class)
                registerOriginalReceiptLayout()
            }
            val id = server.session().use { session -> session.put(original).also { session.commit() } }
            val registry = server.classRegistry
            Triple(id, registry.layoutFor(VersionedEnvelope::class).id, registry.layoutFor(VersionedReceipt::class).id)
        }

        val (updatedId, updatedParentId, updatedChildId) = MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            val registry = server.classRegistry
            val parentId = registry.layoutFor(VersionedEnvelope::class).id
            val childId = registry.layoutFor(VersionedReceipt::class).id
            assertNotEquals(originalParentId, parentId)
            assertNotEquals(originalChildId, childId)
            val id = server.session().use { session -> session.put(updated).also { session.commit() } }
            Triple(id, parentId, childId)
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore()
            val registry = server.classRegistry
            assertEquals(updatedParentId, registry.layoutFor(VersionedEnvelope::class).id)
            assertEquals(updatedChildId, registry.layoutFor(VersionedReceipt::class).id)
            val receiptIdentity = registry.layoutFor(VersionedReceipt::class).identityManager
            server.session().use { session ->
                fun checkGraph(id: UUID, parentId: UUID, childId: UUID, expected: VersionedEnvelope) {
                    val parent = registry.layoutFor(TypeRef<VersionedEnvelope>(parentId, false, TypeKind.ReferenceType))
                    assertEquals(childId, assertIs<TypeRef<*>>(parent.propertyLayouts.single().type).typeId)
                    assertEquals(parentId, session.storeSession.load(id).type.typeId)
                    val restored = session.get(id, VersionedEnvelope::class)
                    assertEquals(expected, restored)
                    val receiptId = receiptIdentity.obtainId(restored.receipt)
                    assertEquals(childId, session.storeSession.load(receiptId).type.typeId)
                }
                checkGraph(originalId, originalParentId, originalChildId, original)
                checkGraph(updatedId, updatedParentId, updatedChildId, updated)
            }
        }
    }

    private fun ClassRegistryBuilder.registerOriginalReceiptLayout() {
        val constructorFactory = ValueConstructorObjectBuilderStrategy().factory(VersionedReceipt::class)
        referenceClass(VersionedReceipt::class) {
            setObjectBuilderFactory(object : ObjectBuilderFactory<VersionedReceipt> by constructorFactory {
                override fun resolveProperties() = setOf(VersionedReceipt::number)
            })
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

    @Test
    fun sessionsIsolatePendingWritesAndEndIndependently() {
        val file = directory.resolve("sessions.mv")
        val committedId = UUID.randomUUID()
        val discardedId = UUID.randomUUID()
        val type = StoredType(UUID.randomUUID())
        val payload = byteArrayOf(42)

        MVStoreByteStore(file).use { store ->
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

        MVStoreByteStore(file).use { store ->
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

        val unfinished = MVStoreByteStore(file).use { store ->
            store.session().use { it.store(sessionId, type, payload) }
            store.session().also {
                assertFailsWith<NoSuchElementException> { it.load(sessionId) }
                it.store(storeId, type, payload)
            }
        }
        assertFailsWith<IllegalStateException> { unfinished.commit() }

        MVStoreByteStore(file).use { store ->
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
        MVStoreByteStore(file).use { store ->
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

        MVStoreByteStore(file).use { store ->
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
        MVStoreByteStore(file).use { store ->
            assertFailsWith<NoSuchElementException> { store.load(id) }
            store.store(id, originalType, original)
            original[0] = 99
            store.load(id).bytes[1] = 99
            store.commit()
        }

        MVStoreByteStore(file).use { store ->
            val record = store.load(id)
            assertEquals(originalType, record.type)
            assertContentEquals(byteArrayOf(0, -1, 42), record.bytes)
            store.store(id, replacementType, byteArrayOf())
            store.commit()
        }

        MVStoreByteStore(file).use { store ->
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

        MVStoreByteStore(file).use { backend ->
            val store: ByteStore = backend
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

        MVStoreByteStore(file).use { store ->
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

        MVStoreByteStore(file).use { store ->
            store.store(committedId, type, committed)
            store.commit()
            store.store(committedId, type, pending)
            for (id in pendingIds) {
                store.store(id, type, pending)
            }
        }

        MVStoreByteStore(file).use { store ->
            assertContentEquals(committed, store.load(committedId).bytes)
            for (id in pendingIds) {
                assertFailsWith<NoSuchElementException> { store.load(id) }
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
                .filter { it.kClass == Envelope::class || it.kClass == Message::class }
                .associate { it.kClass to it.id }
        }

        MVStoreByteStore(file).use { store ->
            val server = store.objectStore { referenceClasses(Message::class, Envelope::class) }
            val registry = server.classRegistry
            assertEquals(layoutIds, registry.classes.filter { it.kClass in layoutIds }.associate { it.kClass to it.id })
            assertEquals(layoutIds.values.toSet(), server.metadataTracker.storedTypes)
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
            assertEquals(setOf(committedLayoutId), server.metadataTracker.storedTypes)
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

    data class Envelope(val first: Message, val second: Message)
    data class Message(val text: String)
    data class Receipt(val number: Int)
    data class VersionedReceipt(val number: Int, val note: String = "")
    data class VersionedEnvelope(val receipt: VersionedReceipt)
    data class NestedReceipts(val values: ArrayList<ArrayList<Receipt?>>)
    data class TripleBox<A, B, C>(val first: A, val second: ArrayList<B?>, val third: C)
    open class GenericBase<A, B>
    data class Swapped<X, Y>(val x: X, val y: Y) : GenericBase<Y, X>()
    data class NestedFixed<T>(val items: ArrayList<T>) : GenericBase<String, ArrayList<T>>()
    data class PolymorphicGenerics(
        val inline: GenericBase<String, Receipt>,
        val reference: GenericBase<String, ArrayList<Receipt>>,
    )
    data class UnboundSubtype<X, Y>(val x: X, val y: Y) : GenericBase<X, String>()
    data class UnboundHolder(val value: GenericBase<String, String>)
}
