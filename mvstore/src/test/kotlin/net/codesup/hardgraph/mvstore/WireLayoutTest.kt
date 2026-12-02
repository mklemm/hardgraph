/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import java.nio.ByteBuffer
import java.math.BigInteger
import java.math.BigDecimal
import java.nio.file.Path
import kotlin.reflect.KClass
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KProperty1
import kotlin.test.*
import net.codesup.hardgraph.core.codecs.*
import net.codesup.hardgraph.core.codecs.impl.ValueConstructorObjectBuilderFactory
import net.codesup.hardgraph.core.meta.*
import net.codesup.hardgraph.core.meta.persistent.InlineTypeTag
import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.core.meta.persistent.Content
import net.codesup.hardgraph.core.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.core.meta.persistent.readStructuralPayload
import net.codesup.hardgraph.core.meta.persistent.readPayload
import net.codesup.hardgraph.core.store.*
import org.junit.jupiter.api.io.TempDir

/**
 * Exercises schema evolution where declaration changes can reuse a wire layout and runtime
 * bindings are checked separately.
 */
class WireLayoutTest {
    @TempDir lateinit var directory: Path

    // Simulate two builds of one binary class name while keeping both declarations in the test JVM.
    private fun ByteStore.copyFirstGenerationTo(path: Path, vararg names: Pair<KClass<*>, KClass<*>>) {
        val binaryNames = names.associate { (old, current) -> old.java.name to current.java.name }
        val schema = readSchema()
        MVStoreByteStore(path).use { target ->
            target.objectStore().session(StorePartition.Meta).use { meta ->
                for (revision in schema.classLayouts) {
                    check(revision.previousVersion == null)
                    val name = binaryNames[revision.layout.className]
                    meta.put(if (name == null) revision else revision.copy(layout = revision.layout.copy(className = name)))
                }
                meta.commit()
            }
            session().use { source ->
                val objects = source.queryBytes { _, _, _ -> true }.toMap()
                target.session().use { records ->
                    records.insertGraph(objects.mapValues { it.value.copy(incomingReferences = 0, pinned = false) })
                    objects.filterValues { it.pinned }.keys.forEach { records.setPinned(it, true) }
                    records.commit()
                }
            }
        }
    }

    data class Price(val amount: BigDecimal)
    class SpecialAmount : BigDecimal("12.30") {
        override fun toShort() = toInt().toShort()
        override fun toByte() = toInt().toByte()
    }

    @Test
    fun finalInlineOverrideDropsTagAndKeepsBothRevisionsReadable() {
        val path = directory.resolve("prices.mv")
        val price = Price(BigDecimal("12.30"))
        fun write(store: ObjectStore) = store.session().use { session -> session.put(price).also { session.commit() } }
        val tagged = MVStoreByteStore(path).use { bytes ->
            write(bytes.objectStore {
                valueClass<BigDecimal> { finalInline(false) }
                referenceClass<Price>()
            })
        }
        val untagged = MVStoreByteStore(path).use { bytes ->
            write(bytes.objectStore {
                valueClass<BigDecimal> { finalInline() }
                referenceClass<Price>()
            })
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val store = bytes.objectStore { referenceClass<Price>() }
            val decimal = store.classRegistry.layoutFor(BigDecimal::class)
            assertEquals(ClassModality.Open, decimal.modality)
            assertEquals(InlineTypeTag.None, decimal.inlineTypeTag)
            bytes.session().use { rows ->
                val old = rows.load(tagged)
                val current = rows.load(untagged)
                assertNotEquals(old.type.typeId, current.type.typeId)
                assertEquals(32, old.bytes.size - current.bytes.size)
                assertContentEquals(old.bytes.copyOfRange(32, old.bytes.size), current.bytes)
                for (row in listOf(old, current)) assertEquals(mapOf("amount" to price.amount), schema.readPayload(row))
            }
            store.session().use { session ->
                for (id in listOf(tagged, untagged)) assertEquals(price, session.get(id, Price::class))
                assertFailsWith<IllegalArgumentException> { session.put(Price(SpecialAmount())) }
                assertFailsWith<IllegalStateException> { session.commit() }
            }
            val restored = bytes.objectStore {
                valueClass<BigDecimal> { finalInline(false) }
                referenceClass<Price>()
            }
            assertEquals(InlineTypeTag.RuntimeLayoutVersionId, restored.classRegistry.layoutFor(BigDecimal::class).inlineTypeTag)
        }
    }

    data class Numbers(val decimal: BigDecimal, val integer: BigInteger)

    @Test
    fun standardNumberDefaultsAndPolymorphicOverridesSurviveReopening() {
        val numbers = Numbers(BigDecimal("12.30"), BigInteger("1234567890"))
        val compactSize = 12 + numbers.decimal.unscaledValue().toByteArray().size + numbers.integer.toByteArray().size
        for (polymorphic in listOf(false, true)) {
            val path = directory.resolve("number-types-$polymorphic.mv")
            val id = MVStoreByteStore(path).use { bytes ->
                val store = bytes.objectStore {
                    if (polymorphic) valueClasses(BigDecimal::class, BigInteger::class) { finalInline(false) }
                    referenceClass<Numbers>()
                }
                store.session().use { session -> session.put(numbers).also { session.commit() } }
            }
            MVStoreByteStore(path).use { bytes ->
                val store = bytes.objectStore { referenceClass<Numbers>() }
                val expectedTag = if (polymorphic) InlineTypeTag.RuntimeLayoutVersionId else InlineTypeTag.None
                for (type in listOf(BigDecimal::class, BigInteger::class)) {
                    assertEquals(expectedTag, store.classRegistry.layoutFor(type).inlineTypeTag)
                }
                assertEquals(compactSize + if (polymorphic) 64 else 0, bytes.session().use { it.load(id).bytes.size })
                store.session().use { assertEquals(numbers, it.get(id, Numbers::class)) }
            }
        }
    }

    @Test
    fun storedNumericDescriptorsMatchTheSpecializedWritersByteForByte() {
        val path = directory.resolve("numeric-descriptors.mv")
        val integers = listOf(BigInteger.ZERO, BigInteger.valueOf(128), BigInteger.valueOf(-129), BigInteger.ONE.shiftLeft(4096))
        val cases = integers.mapIndexed { index, integer -> Numbers(BigDecimal(integer, index - 2), integer) }
        val ids = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { referenceClass<Numbers>() }.session().use { session ->
                cases.map { session.put(it) }.also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            bytes.session().use { rows ->
                for ((id, value) in ids.zip(cases)) {
                    val row = rows.load(id)
                    val signed = value.integer.toByteArray()
                    val expected = ByteBuffer.allocate(12 + 2 * signed.size)
                        .putInt(signed.size).put(signed).putInt(value.decimal.scale())
                        .putInt(signed.size).put(signed).array()
                    assertContentEquals(expected, row.bytes)
                    assertEquals(mapOf("decimal" to listOf(signed.toList(), value.decimal.scale()), "integer" to signed.toList()),
                        schema.readStructuralPayload(row))
                    assertEquals(mapOf("decimal" to value.decimal, "integer" to value.integer), schema.readPayload(row))
                    assertFails { schema.readStructuralPayload(row.copy(bytes = row.bytes + 0)) }
                    assertFails { schema.readStructuralPayload(row.copy(bytes = row.bytes.copyOf(row.bytes.size - 1))) }
                }
            }
        }
    }

    data class Word(val value: Int)

    @Test
    fun addingAScalarDescriptionReusesTheWireRevisionAndHistoricalProvider() {
        val path = directory.resolve("described-word.mv")
        fun ByteStore.words(described: Boolean) = objectStore {
            simpleValueClasses {
                codec<Word> {
                    if (described) content = Content.Slot(StoredTypeRef(requireNotNull(PrimitiveCodecs.idFor(Int::class)), false, TypeKind.Primitive))
                    encoder { putInt(it.value) }
                    decoder { Word(getInt()) }
                }
            }
        }
        fun write(described: Boolean) = MVStoreByteStore(path).use { bytes ->
            bytes.words(described).session().use { session -> session.put(Word(17)).also { session.commit() } }
        }
        val old = write(false)
        val current = write(true)
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            bytes.session().use { rows ->
                val first = rows.load(old)
                val second = rows.load(current)
                assertNotEquals(first.type.typeId, second.type.typeId)
                assertEquals(first.type.typeId, schema.layout(second.type.typeId)?.wireLayoutId)
                assertContentEquals(first.bytes, second.bytes)
                assertEquals(17, schema.readStructuralPayload(second))
            }
            bytes.words(true).session().use { session ->
                for (id in listOf(old, current)) assertEquals(Word(17), session.get(id, Word::class))
            }
        }
    }

    data class OldRows(val items: List<MutableList<String>>)
    data class Rows(val items: List<List<String>>)

    @Test
    fun nestedCollectionChangeSharesWireLayoutAndReadsBothExactRevisions() {
        val path = directory.resolve("rows.mv")
        val oldId = MVStoreByteStore(directory.resolve("rows-source.mv")).use { bytes ->
            val writer = bytes.objectStore { referenceClass<OldRows>() }
            val id = writer.session().use { session ->
                session.put(OldRows(arrayListOf(arrayListOf("old")))).also { session.commit() }
            }
            bytes.copyFirstGenerationTo(path, OldRows::class to Rows::class)
            id
        }
        val newId = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { referenceClass<Rows>() }.session().use { session ->
                session.put(Rows(arrayListOf(arrayListOf("new")))).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val old = requireNotNull(schema.layout(bytes.session().use { it.load(oldId) }.type.typeId))
            val current = requireNotNull(schema.layout(bytes.session().use { it.load(newId) }.type.typeId))
            assertEquals(old.id, current.previousVersion?.id)
            assertEquals(old.wireLayoutId, current.wireLayoutId)
            assertSame(schema.wireLayout(old.id), schema.wireLayout(current.id))
            assertEquals("kotlin.collections.MutableList", old.layout.propertyLayouts.single().declaredType.arguments.single().kotlinCollectionClassifier)
            assertEquals("kotlin.collections.List", current.layout.propertyLayouts.single().declaredType.arguments.single().kotlinCollectionClassifier)
            assertEquals(mapOf("items" to listOf(listOf("old"))), schema.readPayload(bytes.session().use { it.load(oldId) }))
            bytes.objectStore(schema) { referenceClass<Rows>() }.session().use { session ->
                assertEquals(Rows(listOf(listOf("old"))), session.get(oldId, Rows::class))
                assertEquals(Rows(listOf(listOf("new"))), session.get(newId, Rows::class))
            }
        }
    }

    open class OldAccount(val alpha: String, val middle: String)
    class OldCustomer(alpha: String, middle: String) : OldAccount(alpha, middle)
    open class Account(val zulu: String, val middle: String)
    class Customer(zulu: String, middle: String) : Account(zulu, middle)

    @Test
    fun inheritedRenameKeepsFieldIdentityAndWireOrderAfterReopenWithoutHint() {
        val path = directory.resolve("inherited-rename.mv")
        val oldId = MVStoreByteStore(directory.resolve("inherited-rename-source.mv")).use { bytes ->
            val store = bytes.objectStore { referenceClass<OldCustomer>() }
            val id = store.session().use { session ->
                session.put(OldCustomer("old first", "old second")).also { session.commit() }
            }
            bytes.copyFirstGenerationTo(path, OldAccount::class to Account::class, OldCustomer::class to Customer::class)
            id
        }
        fun ClassRegistryBuilder.registerRename() {
            referenceClass<Account> { property(Account::zulu) { renamedFrom("alpha") } }
            referenceClass<Customer>()
        }
        val newId = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore { registerRename() }
            store.session().use { session ->
                assertEquals("old first", session.get(oldId, Customer::class).zulu)
                session.put(Customer("new first", "new second")).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { registerRename() }.publishSchema()
            val schema = bytes.readSchema()
            val parent = requireNotNull(schema.latest(Account::class.java.name))
            val child = requireNotNull(schema.latest(Customer::class.java.name))
            val oldParent = requireNotNull(parent.previousVersion)
            val oldChild = requireNotNull(child.previousVersion)
            assertNull(oldParent.previousVersion)
            assertNull(oldChild.previousVersion)
            assertEquals(listOf("alpha", "middle"), oldParent.layout.propertyLayouts.map { it.name })
            assertEquals(listOf("zulu", "middle"), parent.layout.propertyLayouts.map { it.name })
            assertEquals(oldParent.layout.propertyLayouts.map { it.localId }, parent.layout.propertyLayouts.map { it.localId })
            assertEquals(parent.layout.propertyLayouts.map { PropertyId(parent.id.objectId, it.localId) }, child.layout.propertyOrder)
            assertEquals(oldChild.layout.propertyOrder, child.layout.propertyOrder)
            assertEquals(oldParent.wireLayoutId, parent.wireLayoutId)
            assertEquals(oldChild.wireLayoutId, child.wireLayoutId)
            bytes.session().use { records ->
                assertEquals(mapOf("alpha" to "old first", "middle" to "old second"), schema.readPayload(records.load(oldId)))
                assertEquals(mapOf("zulu" to "new first", "middle" to "new second"), schema.readPayload(records.load(newId)))
            }
            for (store in listOf(bytes.objectStore(schema), bytes.objectStore())) {
                store.session().use { session ->
                    val old = session.get(oldId, Customer::class)
                    val current = session.get(newId, Customer::class)
                    assertEquals(listOf("old first", "old second"), listOf(old.zulu, old.middle))
                    assertEquals(listOf("new first", "new second"), listOf(current.zulu, current.middle))
                }
            }
        }
    }

    data class BeforeMergeRename(val street: String, val town: String)
    data class AfterMergeRename(val streetAddress: String, val town: String)

    @Test
    fun mergeAlignsHistoricalPropertiesByIdentityAfterRename() {
        val history = java.util.UUID.randomUUID()
        val path = directory.resolve("merge-renamed.mv")
        val base = MVStoreByteStore(directory.resolve("merge-renamed-source.mv")).use { bytes ->
            val store = bytes.objectStore { referenceClass<BeforeMergeRename>() }
            val initial = store.session { put(history, BeforeMergeRename("First Street", "London")) }
            bytes.copyFirstGenerationTo(path, BeforeMergeRename::class to AfterMergeRename::class)
            initial
        }
        MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                referenceClass<AfterMergeRename> {
                    property(AfterMergeRename::streetAddress) { renamedFrom("street") }
                }
            }
            store.session { put(history, AfterMergeRename("Second Street", "London")) }
            val merged = store.session { putMerged(base, AfterMergeRename("First Street", "Oxford")) }
            store.session {
                assertEquals(AfterMergeRename("Second Street", "Oxford"), get(merged, AfterMergeRename::class))
            }
        }
    }

    @Test
    fun validatesRenameHintsAndCanBootstrapWithTheHint() {
        val path = directory.resolve("rename-hints.mv")
        fun publish(hint: String) = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore {
                referenceClass<Account> { property(Account::zulu) { renamedFrom(hint) } }
            }.publishSchema()
        }
        publish("alpha")
        publish("alpha")
        assertFailsWith<IllegalArgumentException> { publish("typo") }
        assertFailsWith<IllegalArgumentException> { publish("middle") }
        MVStoreByteStore(path).use { bytes ->
            assertNull(bytes.readSchema().latest(Account::class.java.name)!!.previousVersion)
        }
    }

    class ExtendedCustomer(alpha: String, middle: String, val added: String) : OldAccount(alpha, middle)

    @Test
    fun newlyDeclaredFieldFollowsExistingInheritedWireSlots() {
        val path = directory.resolve("added-slot.mv")
        MVStoreByteStore(directory.resolve("added-slot-source.mv")).use { bytes ->
            val store = bytes.objectStore { referenceClass<OldCustomer>() }
            store.publishSchema()
            bytes.copyFirstGenerationTo(path, OldCustomer::class to ExtendedCustomer::class)
        }
        MVStoreByteStore(path).use { bytes ->
            val id = bytes.objectStore { referenceClass<ExtendedCustomer>() }.session().use { session ->
                session.put(ExtendedCustomer("a", "b", "c")).also { session.commit() }
            }
            val schema = bytes.readSchema()
            val layout = requireNotNull(schema.latest(ExtendedCustomer::class.java.name))
            val previous = requireNotNull(layout.previousVersion)
            assertEquals(previous.layout.propertyOrder + PropertyId(layout.id.objectId, layout.layout.propertyLayouts.single().localId),
                layout.layout.propertyOrder)
            val fields = schema.readPayload(bytes.session().use { it.load(id) }) as Map<*, *>
            assertEquals(listOf("alpha", "middle", "added"), fields.keys.toList())
            assertEquals(listOf("a", "b", "c"), fields.values.toList())
        }
    }

    interface Named { val name: String }
    open class NamedBase(override val name: String) : Named
    class NamedRecord(name: String, val count: Int) : NamedBase(name)
    class HistoricalRecord(name: String, val count: Int) : NamedBase(name)
    class IncompatibleRecord(name: String, val count: Int, val required: Boolean) : NamedBase(name)

    private fun <T : Any> delegatingFactory(type: KClass<T>) =
        object : ObjectBuilderFactory<T> by ValueConstructorObjectBuilderFactory(type) {}

    @Test
    fun delegatingFactorySelectsAbstractPropertiesAndValidatesHistoricalConstructors() {
        val path = directory.resolve("delegating-constructor.mv")
        val id = MVStoreByteStore(path).use { bytes ->
            val writer = bytes.objectStore {
                referenceClass<Named> { setObjectBuilderFactory(delegatingFactory(Named::class)) }
                referenceClass<NamedRecord>()
            }
            writer.session().use { session ->
                session.put(NamedRecord("old", 7)).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val contract = requireNotNull(schema.latest(Named::class.java.name))
            assertEquals(listOf("name"), contract.layout.propertyLayouts.map { it.name })
            val record = requireNotNull(schema.latest(NamedRecord::class.java.name))
            val base = requireNotNull(schema.latest(NamedBase::class.java.name))
            assertEquals(PropertyId(base.id.objectId, base.layout.propertyLayouts.single().localId), record.layout.propertyOrder.last())
            bytes.objectStore(schema) {
                referenceClass<HistoricalRecord> {
                    historicName(NamedRecord::class.java.name)
                    setObjectBuilderFactory(delegatingFactory(HistoricalRecord::class))
                }
            }.session().use { session ->
                val restored = session.get(id, HistoricalRecord::class)
                assertEquals("old", restored.name)
                assertEquals(7, restored.count)
            }
            val failure = assertFailsWith<IllegalArgumentException> {
                bytes.objectStore(schema) {
                    referenceClass<IncompatibleRecord> {
                        historicName(NamedRecord::class.java.name)
                        setObjectBuilderFactory(delegatingFactory(IncompatibleRecord::class))
                    }
                }
            }
            assertContains(failure.message.orEmpty(), "cannot bind fields")
            assertContains(failure.message.orEmpty(), record.id.toString())
        }
    }

    data class Leaf(val number: Int)
    data class InlineLeaf(val leaf: Leaf)
    data class ReferencedLeaf(val leaf: Leaf, val latest: Leaf)

    @Test
    fun aChangedScalarFormatPropagatesThroughInlineFieldsOnly() {
        val path = directory.resolve("dependencies.mv")
        fun publish(version: UInt) = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore {
                simpleValueClasses {
                    codec<Leaf>({ putInt(it.number) }, { Leaf(getInt()) }, "test.leaf", version)
                }
                referenceClass<InlineLeaf>()
                referenceClass<ReferencedLeaf> {
                    property(ReferencedLeaf::latest) { softReference() }
                    property(ReferencedLeaf::leaf) { typeKind = TypeKind.ReferenceType }
                }
            }.publishSchema()
        }
        publish(1u)
        val first = MVStoreByteStore(path).use { requireNotNull(it.readSchema().latest(ReferencedLeaf::class.java.name)) }
        publish(2u)
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val leaf = requireNotNull(schema.latest(Leaf::class.java.name))
            val referring = requireNotNull(schema.latest(ReferencedLeaf::class.java.name))
            assertEquals(listOf(first), schema.history(referring.id.objectId))
            for (field in referring.layout.propertyLayouts) {
                assertEquals(TypeRefTarget.History(leaf.id.objectId), field.declaredType.target)
                assertEquals(field.declaredType.target, field.type.target)
                assertEquals(if (field.name == "latest") TypeKind.SoftReferenceType else TypeKind.ReferenceType, field.type.kind)
            }
            for (type in listOf(Leaf::class, InlineLeaf::class)) {
                val head = requireNotNull(schema.latest(type.java.name))
                val previous = requireNotNull(head.previousVersion)
                assertEquals(previous.id, head.previousVersion?.id)
                assertNotEquals(previous.wireLayoutId, head.wireLayoutId)
            }
        }
    }

    class MutableSetting(var count: Int = 0)
    class Setting(val count: Int = 0)

    private class SetterFactory<T : Any>(val type: KClass<T>, val field: KProperty1<T, *>, val create: () -> T) : ObjectBuilderFactory<T> {
        override val providerId = ProviderId("test.setter")
        override fun resolveProperties() = setOf(field)

        override fun validateReadBinding(classLayout: ClassLayout<T>, properties: List<KProperty1<T, *>>) {
            for (property in properties) require(property is KMutableProperty1<*, *>) {
                "Missing setter for ${type.java.name}.${property.name} on schema ${classLayout.id}"
            }
        }

        override fun objectBuilder(classLayout: ClassLayout<T>) =
            object : ObjectBuilder<T> {
                private val instance = create()
                override fun accept(value: BuilderValue<T>) {
                    require(value is BuilderValue.Property<T, *>)
                    (value.layout.prop as KMutableProperty1<*, *>).setter.call(instance, value.decoded.value)
                }
                override fun build() = instance
            }
    }

    @Test
    fun setterBindingRejectsValAlthoughTheStoredBytesRemainReadable() {
        val path = directory.resolve("setter.mv")
        val oldId = MVStoreByteStore(directory.resolve("setter-source.mv")).use { bytes ->
            val writer = bytes.objectStore {
                referenceClass<MutableSetting> { setObjectBuilderFactory(SetterFactory(MutableSetting::class, MutableSetting::count) { MutableSetting() }) }
            }
            val id = writer.session().use { session -> session.put(MutableSetting(7)).also { session.commit() } }
            writer.session().use { assertEquals(7, it.get(id, MutableSetting::class).count) }
            bytes.copyFirstGenerationTo(path, MutableSetting::class to Setting::class)
            id
        }
        val setter = SetterFactory(Setting::class, Setting::count) { Setting() }
        MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { referenceClass<Setting> { setObjectBuilderFactory(setter) } }.publishSchema()
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val current = requireNotNull(schema.latest(Setting::class.java.name))
            val old = requireNotNull(current.previousVersion)
            assertTrue(old.layout.propertyLayouts.single().isVar)
            assertFalse(current.layout.propertyLayouts.single().isVar)
            assertEquals(old.wireLayoutId, current.wireLayoutId)
            assertEquals(old.id, bytes.session().use { it.load(oldId) }.type.typeId)
            assertEquals(mapOf("count" to 7), schema.readPayload(bytes.session().use { it.load(oldId) }))
            bytes.objectStore(schema) { builderProvider(setter.providerId, Setting::class) { setter } }.session().use { session ->
                val failure = assertFailsWith<IllegalArgumentException> { session.get(oldId, Setting::class) }
                assertContains(failure.message.orEmpty(), "Missing setter for ${Setting::class.java.name}.count on schema ${old.id}")
            }
        }
    }
}
