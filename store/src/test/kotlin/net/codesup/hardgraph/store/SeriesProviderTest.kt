/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.meta.persistent.Content
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.Session
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.codecs.*
import net.codesup.hardgraph.objectio.meta.*
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.objectio.meta.persistent.readPayload
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.store.objectStore
import net.codesup.hardgraph.objectio.store.readSchema
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

/** Exercises public codec and builder providers for a sequence whose unit is a phantom type parameter. */
class SeriesProviderTest {
    @TempDir lateinit var directory: Path

    data class Series<T, U>(val samples: List<T?>)
    data class Measurement(val series: Series<Int, Unit>)

    private object SeriesCodecFactory : CodecFactory<Series<*, *>> {
        override val providerId = ProviderId("series.codec")
        override fun payloadEncoding(type: KClass<Series<*, *>>) =
            PayloadEncoding.Content(Content.Repeat(Content.Slot(StoredTypeRef(TypeRefTarget.Parameter(0), true, null))))

        override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<Series<*, *>>) =
            SeriesCodec(classLayout)
    }

    private class SeriesCodec(override val supportedClassLayout: ClassLayout<Series<*, *>>) : ClassValueCodec<Series<*, *>> {
        private val element = (((supportedClassLayout.payloadEncoding as PayloadEncoding.Content).root as Content.Repeat).item as Content.Slot).type

        override fun encode(context: CodecContext, value: Series<*, *>, sink: DataSink, arguments: List<CodecArgument<*>>) {
            val slot = context.bindArgument(element, arguments)
            val codec = context.typeRefCodec(slot)
            sink.putInt(value.samples.size)
            value.samples.forEach { codec.encodeChecked(context, slot, it, sink) }
        }

        override fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>>): Series<*, *> {
            val slot = context.bindArgument(element, arguments)
            val builder = supportedClassLayout.objectBuilderFactory.objectBuilder(supportedClassLayout)
            context.beginObject(id, builder, BuilderInput(arguments, Content.Repeat(Content.Slot(slot))))
            readSamples(context, source, slot, builder)
            return builder.build()
        }

        private fun <T : Any> readSamples(context: CodecContext, source: DataSource, slot: CodecArgument<T>, builder: ObjectBuilder<Series<*, *>>) {
            val codec = context.typeRefCodec(slot)
            repeat(source.getInt()) {
                builder.accept(BuilderValue.Embedded(DecodedValue(slot, codec.decode(context, slot, source))))
            }
        }
    }

    private object SeriesBuilderFactory : ObjectBuilderFactory<Series<*, *>> {
        override val providerId = ProviderId("series.builder")
        override fun resolveProperties(): Set<KProperty1<Series<*, *>, *>> = emptySet()
        override fun objectBuilder(classLayout: ClassLayout<Series<*, *>>) = object : ObjectBuilder<Series<*, *>> {
            val samples = mutableListOf<Any?>()
            override fun beginObject(input: BuilderInput) {
                assertEquals(listOf(Int::class, Unit::class), input.typeArguments.map { it.codec.valueClass })
                assertEquals(Int::class, input.payloadArguments.single().codec.valueClass)
            }
            override fun accept(value: BuilderValue<Series<*, *>>) {
                require(value is BuilderValue.Embedded)
                samples.add((value.content as DecodedValue<*>).value)
            }
            override fun build(): Series<*, *> = Series<Any, Unit>(samples)
        }
    }

    @Test
    fun reopensTypedSeriesRootUsingOnlyProviders() {
        val path = directory.resolve("series-root.mv")
        val original = Series<Int, Unit>(listOf(4, null, 9))
        val id = MVStoreByteStore(path).use { bytes ->
            val store = bytes.objectStore {
                valueClass<Unit>()
                referenceClass(Series::class) {
                    providers(SeriesCodecFactory, SeriesBuilderFactory)
                }
            }
            val series = store.classRegistry.layoutFor(Series::class)
            val unit = store.classRegistry.layoutFor(Unit::class)
            val type = TypeRef<Series<Int, Unit>>(series.id, false, series.kind, listOf(
                TypeRef<Int>(requireNotNull(PrimitiveCodecs.idFor(Int::class)), false, TypeKind.Primitive),
                TypeRef<Unit>(unit.id, false, unit.kind),
            ))
            store.session().use { session: Session ->
                val unpinned = session.put(Series<Int, Unit>(emptyList()), type, topLevel = false)
                assertFalse(session.isPinned(unpinned))
                session.put(original, type).also { session.commit() }
            }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val record = bytes.session().use { it.load(id) }
            assertEquals(requireNotNull(schema.latest(Series::class.java.name)).id, record.type.typeId)
            assertEquals(listOf(PrimitiveCodecs.idFor(Int::class), requireNotNull(schema.latest(Unit::class.java.name)).id),
                record.type.arguments.map { it.typeId })
            assertEquals(original.samples, schema.readPayload(record))
            bytes.objectStore(schema) {
                providers(Series::class, SeriesCodecFactory, SeriesBuilderFactory)
            }.session().use { session ->
                assertTrue(session.isPinned(id))
                assertEquals(original, session.get(id, Series::class))
            }
        }
    }

    @Test
    fun reopensTwoParameterSeriesWithOneNullablePayloadSlotUsingOnlyProviders() {
        val path = directory.resolve("series.mv")
        val measurement = Measurement(Series(listOf(4, null, 9)))
        val id = MVStoreByteStore(path).use { bytes ->
            bytes.objectStore {
                referenceClass<Measurement>()
                valueClass(Series::class) {
                    providers(SeriesCodecFactory, SeriesBuilderFactory)
                }
            }.session().use { session -> session.put(measurement).also { session.commit() } }
        }
        MVStoreByteStore(path).use { bytes ->
            val schema = bytes.readSchema()
            val layout = requireNotNull(schema.latest(Series::class.java.name)).layout
            assertEquals(SeriesCodecFactory.providerId, layout.codecProvider)
            assertEquals(SeriesBuilderFactory.providerId, layout.builderProvider)
            assertEquals(mapOf("series" to measurement.series.samples), schema.readPayload(bytes.session().use { it.load(id) }))
            bytes.objectStore(schema) {
                providers(Series::class, SeriesCodecFactory, SeriesBuilderFactory)
            }.session().use { session -> assertEquals(measurement, session.get(id, Measurement::class)) }
        }
    }
}
