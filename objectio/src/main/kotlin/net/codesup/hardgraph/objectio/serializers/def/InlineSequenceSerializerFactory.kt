package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.SequenceElementLayout
import net.codesup.hardgraph.objectio.meta.SequencePropertyLayout
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerFactory
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.serializers.SerializerContextBuilder
import net.codesup.hardgraph.objectio.serializers.checkedValue
import net.codesup.hardgraph.objectio.serializers.inlineObjectId
import net.codesup.hardgraph.objectio.serializers.serializeChecked
import java.util.UUID
import kotlin.reflect.full.cast

class InlineSequenceSerializerFactory<T : Any> : SerializerFactory<T> {
    override fun createSerializer(serializerContextBuilder: SerializerContextBuilder, classLayout: ClassLayout<T>): Serializer<T> =
        error("Inline sequence ${classLayout.kClass.qualifiedName} requires a property with a declared element type")

    override fun createSequenceSerializer(
        serializerContextBuilder: SerializerContextBuilder,
        classLayout: ClassLayout<T>,
        sequence: SequencePropertyLayout<T>,
    ): Serializer<T> = InlineSequenceSerializer(classLayout, sequence, serializerContextBuilder)
}

private class InlineSequenceSerializer<C : Any>(
    override val supportedClassLayout: ClassLayout<C>,
    private val sequence: SequencePropertyLayout<C>,
    builder: SerializerContextBuilder,
) : Serializer<C> {
    private val element = bindElement(sequence.element, builder)

    override fun serialize(context: SerializerContext, value: C, sink: DataSink) {
        require(sequence.declaredClass.isInstance(value)) { "Expected inline sequence of type ${sequence.declaredClass}" }
        if (supportedClassLayout.isNotFinal) {
            require(value::class == supportedClassLayout.kClass) { "No inline sequence adapter for ${value::class.qualifiedName}" }
            sink.putUuid(supportedClassLayout.id)
        }

        val elements = sequence.elementsOf(value)
        sink.putInt(elements.size)
        elements.forEach { element.write(context, it, sink) }
    }

    override fun deserialize(context: SerializerContext, id: UUID, source: DataSource): C = context.withLoadSession {
        val objectBuilder = supportedClassLayout.objectBuilderFactory.objectBuilder(supportedClassLayout, context, id)
        deserializeProperties(context, source, objectBuilder)
        objectBuilder.build()
    }

    override fun <Child : C> deserializeProperties(
        context: SerializerContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>,
    ) {
        if (supportedClassLayout.isNotFinal) {
            val typeId = source.getUuid()
            require(typeId == supportedClassLayout.id) { "Unsupported inline sequence type ID $typeId" }
        }
        val count = source.getInt()
        require(count >= 0) { "Negative inline sequence size $count" }
        val elements = ArrayList<Any?>()
        repeat(count) { elements.add(element.read(context, source)) }
        objectBuilder.sequenceValue(sequence, elements)
    }
}

private class ElementCodec(
    val nullable: Boolean,
    val writeValue: (SerializerContext, Any, DataSink) -> Unit,
    val readValue: (SerializerContext, DataSource) -> Any,
) {
    fun write(context: SerializerContext, value: Any?, sink: DataSink) {
        if (nullable) {
            sink.nullable(value) { writeValue(context, it, this) }
        } else {
            writeValue(context, requireNotNull(value) { "Null element in a non-nullable sequence" }, sink)
        }
    }

    fun read(context: SerializerContext, source: DataSource): Any? =
        if (!nullable || source.getBoolean()) readValue(context, source) else null
}

private fun <E : Any> bindElement(element: SequenceElementLayout<E>, builder: SerializerContextBuilder): ElementCodec {
    val type = element.type
    element.sequence?.let {
        val serializer = builder.createSequenceSerializer(type, it)
        return ElementCodec(type.isNullable, serializer::serializeChecked) { context, source ->
            serializer.deserialize(context, inlineObjectId, source)
        }
    }

    if (type.typeKind == TypeKind.Primitive) {
        val codec = PrimitiveCodecs.codecFor(type)
        return ElementCodec(type.isNullable,
            { _, value, sink -> codec.writer(sink, codec.type.cast(value)) },
            { _, source -> codec.reader(source) })
    }

    val declared = builder.getOrCreateSerializer(type)
    val declaredClass = declared.supportedClassLayout.kClass
    if (type.typeKind == TypeKind.ReferenceType) {
        return ElementCodec(type.isNullable,
            { context, value, sink ->
                val checked = declared.checkedValue(value)
                val actual = context.getSerializerByClass(checked::class)
                sink.putUuid(context.storeOrReferenceChecked(checked, actual))
            },
            { context, source -> context.load(source.getUuid(), declaredClass) })
    }

    if (declared.supportedClassLayout.isNotFinal) {
        return ElementCodec(type.isNullable,
            { context, value, sink ->
                val actual = context.getSerializerByClass(declared.checkedValue(value)::class)
                sink.putUuid(actual.supportedClassLayout.id)
                actual.serializeChecked(context, value, sink)
            },
            { context, source ->
                context.getRuntimeSerializer(source.getUuid(), declaredClass).deserialize(context, inlineObjectId, source)
            })
    }

    return ElementCodec(type.isNullable,
        { context, value, sink -> declared.serializeChecked(context, value, sink) },
        { context, source -> declared.deserialize(context, inlineObjectId, source) })
}
