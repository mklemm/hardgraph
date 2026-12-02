/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

import net.codesup.hardgraph.core.InvalidRecordLengthException
import kotlin.reflect.KClass
import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.buffer.ByteBufferDataSource
import net.codesup.hardgraph.core.codecs.SimpleCodecRegistry
import net.codesup.hardgraph.core.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.core.meta.TypeKind
import net.codesup.hardgraph.core.store.*

/** Reads a record without loading domain classes or following references. Map entries retain wire order. */
fun StoredSchema.readPayload(
    record: StoredObject,
    codecs: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any> = emptyMap(),
): Any? = inspectPayload(record, codecs, expandScalars = false)

/** Reads described scalars as their nested groups, repetitions and slots instead of invoking their providers. */
fun StoredSchema.readStructuralPayload(
    record: StoredObject,
    codecs: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any> = emptyMap(),
): Any? = inspectPayload(record, codecs, expandScalars = true)

/** Reads fields without following edges, mapping hard and soft reference slots independently of scalar UUID values. */
fun StoredSchema.readLinkedPayload(
    record: StoredObject,
    hardReference: (VersionId) -> Any,
    softReference: (java.util.UUID) -> Any,
    runtimeValue: (String, Any?) -> Any? = { _, value -> value },
    codecs: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any> = emptyMap(),
): Any? = inspectPayload(record, codecs, false, hardReference, softReference, runtimeValue)

private fun StoredSchema.inspectPayload(
    record: StoredObject, codecs: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any>, expandScalars: Boolean,
    hardReference: (VersionId) -> Any = { it }, softReference: (java.util.UUID) -> Any = { it },
    runtimeValue: (String, Any?) -> Any? = { _, value -> value },
): Any? {
    val source = ByteBufferDataSource(record.bytes)
    val reader = StoredPayloadReader(this, source, codecs, expandScalars, hardReference, softReference, runtimeValue)
    return reader.body(record.type.typeId, record.type.arguments).also {
        if (source.remaining != 0) throw InvalidRecordLengthException("Trailing bytes in record of layout ${record.type.typeId}")
    }
}

private val standardReaders by lazy {
    SimpleCodecRegistry.build { registerStandardScalars() }.codecs.values.associate { codec ->
        // A structural read of a class literal yields its stored name.
        val read: DataSource.(List<StoredTypeRef>) -> Any =
            if (codec.type == KClass::class) { _ -> getString() } else { _ -> codec.get(this) }
        requireNotNull(codec.encoding.scalarFormat) to read
    }
}

/** Consumes one registered scalar payload using the same readers as schema-only inspection. */
fun PayloadEncoding.Codec.readScalar(
    source: DataSource, arguments: List<StoredTypeRef>,
    codecs: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any> = emptyMap(),
): Any = requireNotNull(codecs[this] ?: standardReaders[this]) { "Missing scalar reader for $this" }(source, arguments)

private class StoredPayloadReader(
    val schema: StoredSchema,
    val source: DataSource,
    val codecs: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any>,
    val expandScalars: Boolean,
    val hardReference: (VersionId) -> Any,
    val softReference: (java.util.UUID) -> Any,
    val runtimeValue: (String, Any?) -> Any?,
) {
    private fun descriptor(id: VersionId) = requireNotNull(schema.layout(id)) { "Missing layout $id" }.layout

    fun body(id: VersionId, arguments: List<StoredTypeRef>): Any? {
        val layout = descriptor(id)
        fun content(root: Content<StoredTypeRef>) =
            root.read<StoredTypeRef, Any?>(source, { value(it, arguments) }, { it }, { it })
        return when (val body = layout.payloadEncoding) {
            PayloadEncoding.OrderedProperties -> {
                val fields = layout.wireFields(id, ::descriptor).map { it.field }
                fields.map { field -> field.name to value(field.type, arguments) }.toMap()
            }
            is PayloadEncoding.Content -> content(body.root)
            is PayloadEncoding.EnumByName -> source.getString().also {
                require(it in body.symbols) { "Unknown enum symbol '$it' for layout $id" }
            }
            is PayloadEncoding.Codec -> body.readScalar(source, arguments, codecs)
            is PayloadEncoding.DescribedCodec -> if (expandScalars) content(body.root) else body.format.readScalar(source, arguments, codecs)
        }
    }

    private fun value(ref: StoredTypeRef, arguments: List<StoredTypeRef>): Any? {
        val type = ref.substitute(arguments)
        if (type.isNullable && !source.getBoolean()) return null
        return when (requireNotNull(type.kind)) {
            TypeKind.Primitive -> PrimitiveCodecs.codecFor(type.toTypeRef<Any>()).reader(source)
            TypeKind.ReferenceType -> hardReference(source.getVersionId())
            TypeKind.SoftReferenceType -> softReference(source.getUuid())
            TypeKind.ValueType -> {
                val runtime = when (schema.wireLayout(type.typeId).inlineTypeTag) {
                    InlineTypeTag.None -> type.typeId
                    InlineTypeTag.RuntimeLayoutVersionId -> source.getVersionId()
                }
                if (runtime == type.typeId) body(runtime, type.arguments)
                else runtimeValue(descriptor(runtime).className, body(runtime, source.getStoredTypeRefs()))
            }
        }
    }

}
