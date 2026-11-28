/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.core.meta.persistent.readPayload
import net.codesup.hardgraph.core.codecs.*
import net.codesup.hardgraph.core.codecs.impl.DefaultClassValueCodecFactory
import net.codesup.hardgraph.core.codecs.impl.ReferenceTableIdentityManager
import net.codesup.hardgraph.core.codecs.impl.ValueConstructorObjectBuilderStrategy
import net.codesup.hardgraph.core.meta.*
import net.codesup.hardgraph.core.store.*
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.reflect.KClass
import kotlin.test.*

/**
 * Verifies provider selection for current and historical layouts, including reads after the
 * store is reopened.
 */
class LayoutProviderTest {
    @TempDir lateinit var directory: Path
    enum class Stage { Paid }
    data class Invoice(val number: Int)
    data class Envelope(val invoice: Invoice)
    data class Unrelated(val message: String)
    data class LegacyInvoice(val number: Int)
    data class LegacyEnvelope(val invoice: LegacyInvoice)

    open class Box<T>(val item: T)
    class PrivateBox<T>(item: T) : Box<T>(item)
    class TaggedBox<T>(item: T, val tag: String) : Box<T>(item)
    data class Boxes(val inline: Box<String>, val reference: Box<String>, val tagged: Box<String>)

    @Test
    fun readAliasDecodesHistoricalInlineScalarsAndKeepsCurrentLayoutsWritable() {
        val path = directory.resolve("scalar-read-alias.mv")
        val oldFormat = LegacyInvoice::class.java.name
        val oldId = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                simpleValueClasses { codec<LegacyInvoice>({ putInt(it.number) }, { LegacyInvoice(getInt()) }) }
                referenceClass<LegacyEnvelope>()
            }
            store.session().use { session ->
                session.put(LegacyEnvelope(LegacyInvoice(17))).also { session.commit() }
            }
        }

        fun open(bytes: MVStoreByteStore) = bytes.objectStore {
            simpleValueClasses { codec<Invoice>({ putString(it.number.toString()) }, { Invoice(getString().toInt()) }) }
            simpleCodecProviders { codec<Invoice>({ putInt(it.number) }, { Invoice(getInt()) }, formatId = oldFormat) }
            type<Invoice> { readAlias(oldFormat) }
            referenceClass<Envelope> { readAlias(LegacyEnvelope::class.java.name) }
        }
        val newId = MVStoreByteStore(path).use { bytes ->
            open(bytes).session().use { session ->
                assertEquals(Envelope(Invoice(17)), session.get(oldId, Envelope::class))
                session.put(Envelope(Invoice(42))).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            open(bytes).session().use { session ->
                assertEquals(Envelope(Invoice(17)), session.get(oldId, Envelope::class))
                assertEquals(Envelope(Invoice(42)), session.get(newId, Envelope::class))
            }
        }
    }

    @Test
    fun movedScalarReadsTheFormerClassNameAsAFormatAtTheRequestedVersion() {
        val path = directory.resolve("moved-scalar.mv")
        val formerName = LegacyInvoice::class.java.name
        val oldId = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                simpleValueClasses { codec<LegacyInvoice>({ putInt(it.number) }, { LegacyInvoice(getInt()) }, formatVersion = 4u) }
            }
            store.session().use { session -> session.put(LegacyInvoice(17)).also { session.commit() } }
        }
        fun open(bytes: MVStoreByteStore) = bytes.objectStore {
            simpleValueClasses { codec<Invoice>({ putInt(it.number) }, { Invoice(getInt()) }) }
            type<Invoice> { readAlias(formerName, simpleCodecFormatVersion = 4u) }
        }
        val newId = MVStoreByteStore(path).use { bytes ->
            open(bytes).session().use { session ->
                assertEquals(Invoice(17), session.get(oldId, Invoice::class))
                session.put(Invoice(42)).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val head = assertNotNull(bytes.readSchema().latest(Invoice::class.java.name))
            assertEquals(PayloadEncoding.Codec(Invoice::class.java.name, 1u), head.layout.payloadEncoding)
            open(bytes).session().use { session ->
                assertEquals(Invoice(17), session.get(oldId, Invoice::class))
                assertEquals(Invoice(42), session.get(newId, Invoice::class))
            }
        }
    }

    @Test
    fun historicalFormatAliasUsesCurrentCodecAndPreservesTheWriteFormat() {
        val path = directory.resolve("scalar-format-alias.mv")
        val legacy = PayloadEncoding.Codec("invoice.old-int", 3u)
        val current = PayloadEncoding.Codec("invoice.int", 1u)
        fun open(bytes: MVStoreByteStore, format: PayloadEncoding.Codec) = bytes.objectStore {
            simpleValueClasses {
                codec<Invoice>({ putInt(it.number) }, { Invoice(getInt()) }, format.formatId, format.formatVersion)
            }
            if (format == current) simpleCodecFormatAlias<Invoice>(legacy.formatId, legacy.formatVersion)
            referenceClass<Envelope>()
        }
        val oldId = MVStoreByteStore(path).use { bytes ->
            open(bytes, legacy).session().use { session ->
                session.put(Envelope(Invoice(17))).also { session.commit() }
            }
        }
        val newId = MVStoreByteStore(path).use { bytes ->
            open(bytes, current).session().use { session ->
                assertEquals(Envelope(Invoice(17)), session.get(oldId, Envelope::class))
                session.put(Envelope(Invoice(42))).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val head = assertNotNull(bytes.readSchema().latest(Invoice::class.java.name))
            assertEquals(current, head.layout.payloadEncoding)
            assertEquals(legacy, head.previousVersion?.layout?.payloadEncoding)
            open(bytes, current).session().use { session ->
                assertEquals(Envelope(Invoice(17)), session.get(oldId, Envelope::class))
                assertEquals(Envelope(Invoice(42)), session.get(newId, Envelope::class))
            }
        }
    }

    @Test
    fun providerContextExposesNoTransactionCompletionHandle() {
        val handles = listOf(ByteStoreSession::class.java, net.codesup.hardgraph.core.Session::class.java)
        val exposed = CodecContext::class.java.methods.filter { method ->
            method.name in setOf("commit", "rollback", "close") ||
                handles.any { it.isAssignableFrom(method.returnType) }
        }
        assertTrue(exposed.isEmpty(), "CodecContext exposes transaction ownership through $exposed")
    }

    @Test
    fun nestedProviderWritesFollowTheOwningSessionsCommitAndRollback() {
        val path = directory.resolve("nested-provider.mv")
        val format = ProviderId("test.envelope-with-reference")
        val encode: Encoder<Envelope> = { context, value ->
            context.writeHardReference(this, context.store(value.invoice))
        }
        val decode: Decoder<Envelope> = { context, _ ->
            Envelope(context.load(getVersionId(), Invoice::class))
        }
        val (discarded, saved) = MVStoreByteStore(path).use { bytes ->
            val objects = bytes.objectStore {
                referenceClass<Invoice>()
                referenceClass<Envelope> {
                    codecFormat(format.name, format.version)
                    encoder(encode)
                    decoder(decode)
                }
            }
            fun write(number: Int, commit: Boolean): Pair<VersionId, VersionId> = objects.session().use { owner ->
                val envelope = Envelope(Invoice(number))
                val parent = owner.put(envelope)
                val child = owner.storeSession.load(parent).hardReferences.single()
                assertEquals(envelope, owner.get(parent, Envelope::class))
                bytes.session().use { observer ->
                    assertFailsWith<NoSuchElementException> { observer.load(parent) }
                    assertFailsWith<NoSuchElementException> { observer.load(child) }
                }
                if (commit) owner.commit() else owner.rollback()
                parent to child
            }
            write(1, false) to write(2, true)
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore(bytes.readSchema()) {
                rawCodecProvider(format, Envelope::class, encoder = encode, decoder = decode)
            }.session().use { session ->
                assertNull(session.find(discarded.first, Envelope::class))
                assertNull(session.find(discarded.second, Invoice::class))
                val envelope = session.get(saved.first, Envelope::class)
                assertEquals(Invoice(2), envelope.invoice)
                assertSame(envelope.invoice, session.get(saved.second, Invoice::class))
            }
        }
    }

    @Test
    fun genericFactoryChoosesDeclaredLayoutForUnknownSubtypesAndRuntimeLayoutForRegisteredOnes() {
        val path = directory.resolve("generic-policy.mv")
        val factory = object : CodecFactory<Box<*>> by DefaultClassValueCodecFactory<Box<*>>() {
            override val providerId = ProviderId("test.box")
            override fun useDeclaredType(declared: CodecArgument<Box<*>>, runtimeClass: KClass<*>, runtimeRegistered: Boolean): Boolean {
                assertEquals(String::class, declared.arguments.single().codec.valueClass)
                assertEquals(runtimeClass == TaggedBox::class, runtimeRegistered)
                return !runtimeRegistered
            }
        }
        val id = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore {
                valueClass(Box::class) { setCodecFactory(factory) }
                valueClass(TaggedBox::class)
                referenceClass<Boxes> {
                    property(Boxes::reference) { typeKind = TypeKind.ReferenceType }
                }
            }.session().use { session ->
                session.put(Boxes(PrivateBox("inline"), PrivateBox("reference"), TaggedBox("registered", "tag")))
                    .also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            assertNull(schema.latest(PrivateBox::class.java.name))
            bytes.objectStore(schema) { codecProvider(factory.providerId, Box::class) { factory } }.session().use { session ->
                val boxes = session.get(id, Boxes::class)
                assertEquals<KClass<*>>(Box::class, boxes.inline::class)
                assertEquals("inline", boxes.inline.item)
                assertEquals<KClass<*>>(Box::class, boxes.reference::class)
                assertEquals("reference", boxes.reference.item)
                assertEquals("registered", boxes.tagged.item)
                assertEquals("tag", assertIs<TaggedBox<*>>(boxes.tagged).tag)
            }
        }
    }

    data class StarEnvelope(val box: Box<*>)

    @Test
    fun decoratedCodecReadsStarProjectionUsingTheRecordedRevisionsPolicy() {
        val path = directory.resolve("decorated-star.mv")
        val key = ProviderId("test.decorated-star")
        val simple = SimpleCodecRegistry.SimpleCodec(Box::class, PayloadEncoding.Codec(key.name, key.version),
            { box -> putString(box.item as String) }, { Box(getString()) })
        val base = SimpleCodecAdapterFactory(simple)
        val decorated = object : CodecFactory<Box<*>> by base {
            override val providerId = key
            override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<Box<*>>) =
                object : ClassValueCodec<Box<*>> by base.createCodec(codecRegistryBuilder, classLayout) {}
        }
        val id = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore {
                referenceClass(Box::class) { setCodecFactory(decorated) }
                referenceClass<StarEnvelope>()
            }.session().use { session ->
                session.put(StarEnvelope(Box("historical"))).also { session.commit() }
            }
        }
        fun checkReopen() = MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            bytes.objectStore(schema) { codecProvider(key, Box::class) { decorated } }.session().use { session ->
                assertEquals("historical", session.get(id, StarEnvelope::class).box.item)
            }
            // Even an opaque format must reject stars if its selected factory requires bound arguments.
            val strict = object : CodecFactory<Box<*>> by decorated {
                override val acceptsUnboundStarProjections = false
            }
            bytes.objectStore(schema) { codecProvider(key, Box::class) { strict } }.session().use { session ->
                val failure = assertFailsWith<IllegalArgumentException> { session.get(id, StarEnvelope::class) }
                assertContains(failure.message.orEmpty(), "star projection")
            }
        }
        checkReopen()
        MVStoreByteStore(path).use { bytes ->
            val head = object : CodecFactory<Box<*>> by DefaultClassValueCodecFactory<Box<*>>() {
                override val providerId = ProviderId("test.star-head")
            }
            bytes.objectStore { referenceClass(Box::class) { setCodecFactory(head) } }.publishSchema()
        }
        checkReopen() // Only the original provider is available.
    }

    @Test
    fun duplicateWritesRequireBothTheOriginalHeaderAndPayload() {
        val path = directory.resolve("duplicate-version.mv")
        val first = Invoice(7)
        val id = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { referenceClasses(Invoice::class, LegacyInvoice::class) }.session().use { session ->
                session.put(first).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { referenceClasses(Invoice::class, LegacyInvoice::class) }.session().use { session ->
                assertEquals(id, session.put(id, Invoice(7)))
                assertFailsWith<IllegalStateException> { session.put(id, Invoice(8)) }
                // The same integer produces the same bytes under a different class layout.
                assertFailsWith<IllegalStateException> { session.put(id, LegacyInvoice(7)) }
                assertFailsWith<IllegalStateException> { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore(bytes.readSchema()).session().use { assertEquals(first, it.get(id, Invoice::class)) }
        }
    }

    @Test
    fun readingAHardReferenceRequiresOnlyTheRecordedTargetCodec() {
        val path = directory.resolve("target-codec.mv")
        val original = Envelope(Invoice(7))
        fun SimpleCodecRegistry.invoice(version: UInt) =
            codec<Invoice>({ putInt(it.number) }, { Invoice(getInt()) }, "invoice.history", version)
        val id = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore {
                simpleReferenceClasses { invoice(1u) }
                referenceClass<Envelope>()
            }.session().use { session -> session.put(original).also { session.commit() } }
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { simpleReferenceClasses { invoice(2u) } }.publishSchema()
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val envelope = requireNotNull(schema.latest(Envelope::class.java.name))
            assertEquals(listOf(envelope), schema.history(envelope.id.objectId))
            bytes.objectStore(schema) { simpleCodecProviders { invoice(1u) } }.session().use {
                assertEquals(original, it.get(id, Envelope::class))
            }
        }
    }

    @Test
    fun namedCodecInstancesCanKeepTheStandardEnumWireFormat() {
        val key = ProviderId("billing.stage")
        var constructions = 0
        fun factory(): CodecFactory<Stage> {
            val base = SimpleCodecAdapterFactory(SimpleCodecRegistry.enumCodec(Stage::class))
            return object : CodecFactory<Stage> by base {
                override val providerId = key
                override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<Stage>): ClassValueCodec<Stage> {
                    constructions++
                    return base.createCodec(codecRegistryBuilder, classLayout)
                }
            }
        }
        val path = directory.resolve("named-enum.mv")
        val id = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { valueClass<Stage> { setCodecFactory(factory()) } }.session().use { session ->
                session.put(Stage.Paid).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val stored = requireNotNull(schema.latest(Stage::class.java.name))
            assertEquals(key, stored.layout.codecProvider)
            assertEquals("Paid", schema.readPayload(bytes.session().use { it.load(id) }))
            val beforeRead = constructions
            bytes.objectStore(schema) { codecProvider(key, Stage::class) { factory() } }.session().use { session ->
                assertEquals(Stage.Paid, session.get(id, Stage::class))
            }
            assertEquals(beforeRead + 1, constructions)
        }
    }

    @Test
    fun restoresProvidersByRoleAndRevisionForAHistoricalReplacement() {
        val path = directory.resolve("providers.mv")
        val first = ProviderId("invoice", 1u)
        val second = first.copy(version = 2u)
        val original = Invoice(7)

        fun write(contract: ProviderId) = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore(bytes.readSchema()) {
                codecProvider(contract, Invoice::class) { DefaultClassValueCodecFactory() }
                builderProvider(contract, Invoice::class) { ValueConstructorObjectBuilderStrategy().factory(it) }
                identityProvider(contract, Invoice::class) { ReferenceTableIdentityManager() }
                referenceClass<Invoice> {
                    codecProvider(contract)
                    builderProvider(contract)
                    identityProvider(contract)
                }
            }.session().use { session -> session.put(original).also { session.commit() } }
        }
        val old = write(first)
        val current = write(second)
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val layout = requireNotNull(schema.latest(Invoice::class.java.name))
            val previous = requireNotNull(layout.previousVersion)
            assertEquals(previous.id, layout.previousVersion?.id)
            for ((version, contract) in listOf(previous to first, layout to second)) {
                assertEquals(listOf(contract, contract, contract),
                    listOf(version.layout.codecProvider, version.layout.builderProvider, version.layout.identityProvider))
            }
            assertEquals(mapOf("number" to 7), schema.readPayload(bytes.session().use { it.load(old) }))
            val calls = mutableListOf<String>()
            val objects = bytes.objectStore(schema) {
                referenceClass<LegacyInvoice> { historicName(Invoice::class.java.name, 0u..0u) }
                codecProvider(first, LegacyInvoice::class) { calls.add("old codec"); DefaultClassValueCodecFactory() }
                builderProvider(first, LegacyInvoice::class) { calls.add("old builder"); ValueConstructorObjectBuilderStrategy().factory(it) }
                identityProvider(first, LegacyInvoice::class) { calls.add("old identity"); ReferenceTableIdentityManager() }
                codecProvider(second, Invoice::class) { calls.add("current codec"); DefaultClassValueCodecFactory() }
                builderProvider(second, Invoice::class) { calls.add("current builder"); ValueConstructorObjectBuilderStrategy().factory(it) }
                identityProvider(second, Invoice::class) { calls.add("current identity"); ReferenceTableIdentityManager() }
            }
            assertTrue(calls.isEmpty())
            objects.session().use { session ->
                assertEquals(LegacyInvoice(7), session.get(old, LegacyInvoice::class))
                assertEquals(listOf("old codec", "old builder", "old identity"), calls)
                assertEquals(original, session.get(current, Invoice::class))
                assertEquals(listOf("current codec", "current builder", "current identity"), calls.drop(3))
            }
            for (supplied in 0..2) {
                val partial = bytes.objectStore(schema) {
                    if (supplied >= 1) codecProvider(first, Invoice::class) { DefaultClassValueCodecFactory() }
                    if (supplied >= 2) builderProvider(first, Invoice::class) { ValueConstructorObjectBuilderStrategy().factory(it) }
                }
                partial.session().use { session ->
                    val error = assertFailsWith<IllegalArgumentException> { session.get(old, Invoice::class) }
                    for (detail in listOf(listOf("codec", "object builder", "identity manager")[supplied], first.toString(), previous.id.toString())) {
                        assertContains(error.message.orEmpty(), detail)
                    }
                }
            }
            assertFailsWith<IllegalArgumentException> {
                bytes.objectStore(schema) {
                    repeat(2) { identityProvider(first, Invoice::class) { ReferenceTableIdentityManager() } }
                }
            }
        }
    }

    @Test
    fun restoresARawOverrideWithANamedDelegateAndIsolatesMissingDependencies() {
        val path = directory.resolve("raw-provider.mv")
        val factory = ProviderId("invoice.factory")
        val wire = ProviderId("invoice.wire")
        val (envelopeId, unrelatedId) = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore {
                codecProvider(factory, Invoice::class) { DefaultClassValueCodecFactory() }
                referenceClass<Invoice> {
                    codecProvider(factory)
                    codecFormat(wire.name, wire.version)
                    encoder { _, invoice -> putInt(invoice.number + 11) }
                    decoder { _, _ -> Invoice(getInt() - 11) }
                }
                referenceClass<Envelope>()
                referenceClass<Unrelated>()
            }.session().use { session ->
                (session.put(Envelope(Invoice(27))) to session.put(Unrelated("ok"))).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val invoice = requireNotNull(schema.latest(Invoice::class.java.name))
            assertEquals(factory, invoice.layout.codecProvider)
            assertEquals(PayloadEncoding.Codec(wire.name, wire.version), invoice.layout.payloadEncoding)
            bytes.objectStore {
                codecProvider(factory, Invoice::class) { DefaultClassValueCodecFactory() }
            }.session().use { session ->
                assertEquals(Unrelated("ok"), session.get(unrelatedId, Unrelated::class))
                val failure = assertFailsWith<IllegalArgumentException> { session.get(envelopeId, Envelope::class) }
                assertContains(failure.message.orEmpty(), wire.toString())
            }
            val bound = bytes.objectStore {
                codecProvider(factory, Invoice::class) { DefaultClassValueCodecFactory() }
                rawCodecProvider(wire, Invoice::class,
                    encoder = { _, value -> putInt(value.number + 11) },
                    decoder = { _, _ -> Invoice(getInt() - 11) })
            }
            assertEquals(invoice.id, bound.classRegistry.layoutFor(Invoice::class).id)
            bound.session().use { assertEquals(Envelope(Invoice(27)), it.get(envelopeId, Envelope::class)) }
        }
    }

    @Test
    fun typedReadsSelectTheHistoricalWireVersionForTheSameJvmType() {
        val path = directory.resolve("wire-providers.mv")
        fun write(v: UInt) = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore {
                simpleValueClasses {
                    codec<Invoice>({ putInt(it.number + v.toInt()) }, { Invoice(getInt() - v.toInt()) }, "invoice-number", v)
                }
            }.session().use { session -> session.put(Invoice(19)).also { session.commit() } }
        }
        val old = write(1u)
        val current = write(2u)
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore(bytes.readSchema()) {
                simpleCodecProviders {
                    for (v in 1u..2u) {
                        codec<Invoice>({ putInt(it.number + v.toInt()) }, { Invoice(getInt() - v.toInt()) }, "invoice-number", v)
                    }
                }
            }.session().use { session ->
                val oldType = bytes.session().use { it.load(old) }.type
                val (scannedId, scanned) = session.findAll<Invoice>(oldType).single()
                assertEquals(old, scannedId)
                assertEquals(Invoice(19), scanned)
                assertSame(scanned, session.get(old, Invoice::class))
                val queried = session.query<Invoice> { _, _, _ -> true }.toMap()
                assertSame(scanned, queried[old])
                assertEquals(Invoice(19), queried[current])
                assertSame(queried[current], session.get(current, Invoice::class))
            }
        }
    }
}
