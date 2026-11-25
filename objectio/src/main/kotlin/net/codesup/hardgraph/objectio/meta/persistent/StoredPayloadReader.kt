package net.codesup.hardgraph.objectio.meta.persistent

import java.nio.ByteBuffer
import kotlin.reflect.KClass
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.codecs.SimpleCodecRegistry
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.codecs.impl.readSequence
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.store.*

/** Reads a record without loading domain classes or following references. Map entries retain wire order. */
fun StoredSchema.readPayload(
    record: StoredObject,
    codecs: Map<PayloadEncoding.Codec, DataSource.(List<StoredTypeRef>) -> Any> = emptyMap(),
): Any {
    val buffer = ByteBuffer.wrap(record.bytes)
    val reader = StoredPayloadReader(this, ByteBufferDataSource(buffer), codecs)
    return reader.body(record.type.typeId, record.type.arguments).also {
        require(!buffer.hasRemaining()) { "Trailing bytes in record of layout ${record.type.typeId}" }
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

    fun body(id: VersionId, arguments: List<StoredTypeRef>): Any {
        val layout = descriptor(id)
        return when (val encoding = layout.payloadEncoding) {
            PayloadEncoding.OrderedProperties -> (layout.propertyLayouts + layout.inheritedFields(::descriptor).map { it.field }).associate { it.name to value(it.type, arguments) }
            is PayloadEncoding.Sequence -> buildList { source.readSequence { add(value(encoding.element, arguments)) } }
            is PayloadEncoding.MapEntries -> buildList {
                source.readSequence { add(value(encoding.key, arguments) to value(encoding.value, arguments)) }
            }
            is PayloadEncoding.EnumByName -> source.getString().also {
                require(it in encoding.symbols) { "Unknown enum symbol '$it' for layout $id" }
            }
            is PayloadEncoding.Codec -> {
                val read = requireNotNull(codecs[encoding] ?: standardReaders[encoding]) { "Layout $id requires $encoding" }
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
                val runtime = when (descriptor(type.typeId).inlineTypeTag) {
                    InlineTypeTag.None -> type.typeId
                    InlineTypeTag.RuntimeLayoutVersionId -> source.getVersionId()
                }
                body(runtime, if (runtime == type.typeId) type.arguments else source.getStoredTypeRefs())
            }
        }
    }

}
