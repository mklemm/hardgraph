/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta.persistent

import net.codesup.hardgraph.objectio.InvalidRecordLengthException
import kotlin.reflect.KClass
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.codecs.SimpleCodecRegistry
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.store.*

/** Reads a record without loading domain classes or following references. Map entries retain wire order. */
fun StoredSchema.readPayload(
    record: StoredObject,
    codecs: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any> = emptyMap(),
): Any? {
    val source = ByteBufferDataSource(record.bytes)
    val reader = StoredPayloadReader(this, source, codecs)
    return reader.body(record.type.typeId, record.type.arguments).also {
        if (source.remaining != 0) throw InvalidRecordLengthException("Trailing bytes in record of layout ${record.type.typeId}")
    }
}

private val standardReaders by lazy {
    SimpleCodecRegistry.build { registerStandardScalars() }.codecs.values.associate { codec ->
        // A structural read of a class literal yields its stored name.
        val read: DataSource.(List<StoredTypeRef>) -> Any =
            if (codec.type == KClass::class) { _ -> getString() } else { _ -> codec.get(this) }
        codec.encoding to read
    }
}

private class StoredPayloadReader(
    val schema: StoredSchema,
    val source: DataSource,
    val codecs: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any>,
) {
    private fun descriptor(id: VersionId) = requireNotNull(schema.layout(id)) { "Missing layout $id" }.layout

    fun body(id: VersionId, arguments: List<StoredTypeRef>): Any? {
        val layout = descriptor(id)
        return when (val body = schema.wireLayout(id).body) {
            is WireBody.Fields -> {
                val fields = layout.orderedFields(id, ::descriptor).map { it.field }
                fields.map { field -> field.name to value(field.type, arguments) }.toMap()
            }
            is WireBody.Content -> {
                val root = (layout.payloadEncoding as PayloadEncoding.Content).root
                root.read<StoredTypeRef, Any?>(source, { value(it, arguments) }, { it }, { it })
            }
            is WireBody.EnumByName -> source.getString().also {
                require(it in body.symbols) { "Unknown enum symbol '$it' for layout $id" }
            }
            is WireBody.Codec -> {
                val read = requireNotNull(codecs[body.format] ?: standardReaders[body.format]) { "Layout $id requires ${body.format}" }
                source.read(arguments)
            }
        }
    }

    private fun value(ref: StoredTypeRef, arguments: List<StoredTypeRef>): Any? {
        val type = ref.substitute(arguments)
        if (type.isNullable && !source.getBoolean()) return null
        return when (requireNotNull(type.kind)) {
            TypeKind.Primitive -> PrimitiveCodecs.codecFor(type.toTypeRef<Any>()).reader(source)
            TypeKind.ReferenceType -> source.getVersionId()
            TypeKind.SoftReferenceType -> source.getUuid()
            TypeKind.ValueType -> {
                val runtime = when (schema.wireLayout(type.typeId).inlineTypeTag) {
                    InlineTypeTag.None -> type.typeId
                    InlineTypeTag.RuntimeLayoutVersionId -> source.getVersionId()
                }
                body(runtime, if (runtime == type.typeId) type.arguments else source.getStoredTypeRefs())
            }
        }
    }

}
