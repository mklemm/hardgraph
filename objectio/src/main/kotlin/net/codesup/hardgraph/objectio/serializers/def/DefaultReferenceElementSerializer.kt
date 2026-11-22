package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import java.util.UUID
import net.codesup.hardgraph.objectio.serializers.Serializer

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class DefaultReferenceElementSerializer<P : Any, T : Any>(
    val layout: ElementLayout<P, T>,
    private val declaredSerializer: Serializer<T>,
) : ElementSerializer<P,T> {
    override fun serialize(context: SerializerContext, value: T?, sink: DataSink) {
        if (layout.typeRef.isNullable) {
            sink.putNullableUuid(value?.let { referenceFor(context, it) })
        } else {
            val nonNullValue = requireNotNull(value) {
                "Attempting to write null value on non-null collection element"
            }
            sink.putUuid(referenceFor(context, nonNullValue))
        }
    }

    private fun referenceFor(context: SerializerContext, value: T): UUID {
        val declaredClass = declaredSerializer.supportedClassLayout.kClass
        require(declaredClass.isInstance(value)) {
            "Incompatible value for collection element. " +
                "Expected ${declaredClass.qualifiedName}, got ${value::class.qualifiedName}"
        }
        val serializer = declaredSerializer.deriveRuntimeTypeSerializer(context, value::class)
        return context.storeOrReferenceChecked(value, serializer)
    }

    override fun <Child : P> deserialize(context: SerializerContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val id = if (layout.typeRef.isNullable) source.getNullableUuid() else source.getUuid()
        objectBuilder.elementValue(layout, id?.let { context.loadReference(it, declaredSerializer) })
    }
}
