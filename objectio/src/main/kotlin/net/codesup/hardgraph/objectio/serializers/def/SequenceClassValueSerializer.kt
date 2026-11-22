package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.serializers.SerializerContextBuilder
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.full.cast

internal class SequenceClassValueSerializer<C : Any, E: Any>(
    override val supportedClassLayout: ClassLayout<C>,
    override val supportedElementLayout: ElementLayout<C,E>,
    private val elementSerializer: ElementSerializer<C,E>,
    private val elementClass: KClass<E>,
    private val builder: SerializerContextBuilder,
) : Serializer<C> {
    private val elementType: TypeRef<E> = supportedElementLayout.typeRef

    override fun deriveRuntimeTypeSerializer(context: SerializerContext, typeId: UUID): Serializer<out C> {
        if (typeId == supportedClassLayout.id) return this
        val layout = context.classRegistry.runtimeLayoutFor(typeId, supportedClassLayout.kClass)
        return builder.createSequenceSerializer(layout, elementType)
    }

    override fun serialize(context: SerializerContext, value: C, sink: DataSink) {
        val elements = when (value) {
            is Array<*> -> value.asList()
            is Collection<*> -> value
            is Iterable<*> -> value.toList()
            else -> error("Unsupported sequence type ${value::class.qualifiedName}")
        }
        sink.putInt(elements.size)
        elements.forEach { element ->
            elementSerializer.serialize(context, element?.let { elementClass.cast(it) }, sink)
        }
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
        val length = source.getInt()
        require(length >= 0) { "Negative sequence size $length" }
        repeat(length) {
            elementSerializer.deserialize(context, source, objectBuilder)
        }
    }
}
