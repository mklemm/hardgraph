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
import kotlin.test.assertIs
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.codecs.*
import net.codesup.hardgraph.objectio.codecs.impl.ContentClassValueCodec
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.meta.*
import net.codesup.hardgraph.objectio.meta.persistent.*
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.objectio.store.readSchema
import org.junit.jupiter.api.io.TempDir

/** Exercises stored content boundaries through the builder and without runtime bindings. */
class RecursiveContentTest {
    @TempDir lateinit var directory: Path

    data class Row(val label: String, val samples: List<Int>)
    data class Rows(val rows: List<Row>)

    private fun slot(type: KClass<*>) = Content.Slot(
        StoredTypeRef(requireNotNull(PrimitiveCodecs.idFor(type)), false, TypeKind.Primitive)
    )

    private val row = Content.Group(listOf(slot(String::class), Content.Repeat(slot(Int::class))))

    private fun codec(encoding: PayloadEncoding.Content) = object : CodecFactory<Rows> {
        override val providerId = ProviderId("rows.codec")
        override fun payloadEncoding(type: KClass<Rows>) = encoding
        override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<Rows>) =
            object : ContentClassValueCodec<Rows>(classLayout) {
                override fun encodeContent(context: CodecContext, value: Rows, sink: DataSink, content: Content<CodecArgument<*>>) {
                    if (content is Content.Repeat) sink.putInt(value.rows.size) else require(value.rows.size == 1)
                    for (row in value.rows) {
                        sink.putString(row.label)
                        sink.putInt(row.samples.size)
                        row.samples.forEach(sink::putInt)
                    }
                }
            }
    }

    private val builder = object : ObjectBuilderFactory<Rows> {
        override val providerId = ProviderId("rows.builder")
        override fun resolveProperties(): Set<KProperty1<Rows, *>> = emptySet()
        override fun objectBuilder(classLayout: ClassLayout<Rows>) = object : ObjectBuilder<Rows> {
            private val rows = mutableListOf<Row>()
            override fun accept(value: BuilderValue<Rows>) {
                val members = assertIs<DecodedContent.Group>(assertIs<BuilderValue.Embedded<Rows>>(value).content).members
                assertEquals(2, members.size)
                val label = assertIs<String>(assertIs<DecodedValue<*>>(members[0]).value)
                val samples = assertIs<DecodedContent.Repeated>(members[1]).items.map {
                    assertIs<Int>(assertIs<DecodedValue<*>>(it).value)
                }
                rows.add(Row(label, samples))
            }
            override fun build() = Rows(rows)
        }
    }

    @Test
    fun reopensLabeledRowsWithIndependentOuterAndInnerCounts() {
        val examples = listOf(Rows(emptyList()), Rows(listOf(
            Row("first", listOf(4, 5)), Row("empty", emptyList()), Row("last", listOf(9)),
        )))
        checkReopen(Content.Repeat(row), examples) { rows -> rows.rows.map { listOf(it.label, it.samples) } }
    }

    @Test
    fun reopensOneGroupWithoutAnOuterCount() {
        val single = Rows(listOf(Row("once", emptyList())))
        checkReopen(row, listOf(single)) { listOf("once", emptyList<Int>()) }
    }

    private fun checkReopen(root: Content<StoredTypeRef>, examples: List<Rows>, structuralValue: (Rows) -> Any) {
        val path = directory.resolve("rows.mv")
        val encoding = PayloadEncoding.Content(root)
        val codec = codec(encoding)
        val ids = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore { referenceClass<Rows> { providers(codec, builder) } }.session().use { session ->
                examples.map { session.put(it) }.also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            assertEquals(encoding, requireNotNull(schema.latest(Rows::class.java.name)).layout.payloadEncoding)
            for ((id, example) in ids.zip(examples)) {
                assertEquals(structuralValue(example), schema.readPayload(bytes.session().use { it.load(id) }))
            }
            bytes.objectStore(schema) { providers(Rows::class, codec, builder) }.session().use { session ->
                assertEquals(examples, ids.map { session.get(it, Rows::class) })
            }
        }
    }
}
