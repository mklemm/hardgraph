/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.nio.file.Path
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.codecs.*
import net.codesup.hardgraph.objectio.codecs.impl.ContentClassValueCodec
import net.codesup.hardgraph.objectio.meta.*
import net.codesup.hardgraph.objectio.meta.persistent.*
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.objectio.store.readSchema
import org.junit.jupiter.api.io.TempDir

/** Exercises independent wire policies for two occurrences of the same generic argument. */
class RowsReferenceTest {
    @TempDir lateinit var directory: Path

    data class Item(val label: String)
    data class Rows<T>(val rows: List<Pair<T, T>>)
    data class Table(val rows: Rows<Item>)

    private object RowsCodec : CodecFactory<Rows<*>> {
        override val providerId = ProviderId("reference-rows.codec")
        override fun payloadEncoding(type: KClass<Rows<*>>): PayloadEncoding.Content {
            val slot = Content.Slot(StoredTypeRef(TypeRefTarget.Parameter(0), false, null))
            return PayloadEncoding.Content(Content.Repeat(Content.Group(listOf(slot, slot))))
        }

        override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<Rows<*>>) =
            object : ContentClassValueCodec<Rows<*>>(classLayout) {
                override fun encodeContent(context: CodecContext, value: Rows<*>, sink: DataSink, content: Content<CodecArgument<*>>) {
                    val group = (content as Content.Repeat).item as Content.Group
                    val (left, right) = group.members.map { (it as Content.Slot).type }
                    sink.putInt(value.rows.size)
                    for ((first, second) in value.rows) {
                        context.typeRefCodec(left).encodeChecked(context, left, first, sink)
                        context.typeRefCodec(right).encodeChecked(context, right, second, sink)
                    }
                }
            }
    }

    private object RowsBuilder : ObjectBuilderFactory<Rows<*>> {
        override val providerId = ProviderId("reference-rows.builder")
        override fun resolveProperties(): Set<KProperty1<Rows<*>, *>> = emptySet()
        override fun objectBuilder(classLayout: ClassLayout<Rows<*>>) = object : ObjectBuilder<Rows<*>> {
            private val rows = mutableListOf<Pair<Any?, Any?>>()
            override fun accept(value: BuilderValue<Rows<*>>) {
                require(value is BuilderValue.Embedded && value.content is DecodedContent.Group)
                val members = (value.content as DecodedContent.Group).members
                rows.add((members[0] as DecodedValue<*>).value to (members[1] as DecodedValue<*>).value)
            }
            override fun build() = Rows(rows)
        }
    }

    data class TextProperty(val value: Any?)

    @Test
    fun narrowedPropertyKeepsItsDeclaredTypeAndWireTypeWhenReopened() {
        val path = directory.resolve("narrowed.mv")
        val (id, layoutId) = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                referenceClass<TextProperty> {
                    property(TextProperty::value) {
                        type {
                            target<String>()
                            nullable(false)
                        }
                    }
                }
            }
            val id = store.session().use { session -> session.put(TextProperty("first")).also { session.commit() } }
            id to store.classRegistry.layoutFor(TextProperty::class).id
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val field = schema.latest(TextProperty::class.java.name)!!.layout.propertyLayouts.single()
            assertEquals(TypeKind.Primitive, field.type.kind)
            assertEquals(false, field.type.isNullable)
            assertEquals(true, field.declaredType.isNullable)
            assertEquals(mapOf("value" to "first"), schema.readPayload(bytes.session().use { it.load(id) }))
            val store = bytes.objectStore()
            assertEquals(layoutId, store.classRegistry.layoutFor(TextProperty::class).id)
            store.session().use { session ->
                assertEquals(TextProperty("first"), session.get(id, TextProperty::class))
            }
        }
    }

    @Test
    fun rejectsAnUnrelatedWireTargetOnAReflectedProperty() {
        MVStoreByteStore(directory.resolve("invalid.mv")).use { bytes ->
            assertFailsWith<IllegalArgumentException> {
                bytes.objectStore {
                    referenceClass<Item> { property(Item::label) { type { target<Int>() } } }
                }
            }
        }
    }

    @Test
    fun reopensHardAndSoftSlotsForTheSameObjectHistory() {
        val path = directory.resolve("references.mv")
        val (tableId, originalId) = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore {
                referenceClass<Rows<*>> {
                    providers(RowsCodec, RowsBuilder)
                    contentSlot(0) { hardReference() }
                    contentSlot(1) { softReference() }
                }
                referenceClass<Table> {
                    property(Table::rows) {
                        type {
                            inlineValue()
                            argument(0) { hardReference() }
                        }
                    }
                }
            }.session().use { session ->
                val item = Item("first")
                val first = session.put(item)
                val table = session.put(Table(Rows(listOf(item to item))))
                session.put(first.next(), Item("second"))
                session.commit()
                table to first
            }
        }

        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val encoding = schema.latest(Rows::class.java.name)!!.layout.payloadEncoding as PayloadEncoding.Content
            val group = (encoding.root as Content.Repeat).item as Content.Group
            val slots = group.members.map { (it as Content.Slot).type }
            assertEquals(listOf(TypeKind.ReferenceType, TypeKind.SoftReferenceType), slots.map { it.kind })
            assertEquals(listOf(0, 0), slots.map { (it.target as TypeRefTarget.Parameter).index })
            assertEquals(mapOf("rows" to listOf(listOf(originalId, originalId.objectId))),
                schema.readPayload(bytes.session().use { it.load(tableId) }))
            bytes.objectStore(schema) { providers(Rows::class, RowsCodec, RowsBuilder) }.session().use { session ->
                val (hard, soft) = session.get(tableId, Table::class).rows.rows.single()
                assertEquals("first", hard.label)
                assertEquals("second", soft.label)
                assertSame(session.get(originalId, Item::class), hard)
                assertSame(session.getLatest(originalId.objectId, Item::class), soft)
            }
        }
    }
}
