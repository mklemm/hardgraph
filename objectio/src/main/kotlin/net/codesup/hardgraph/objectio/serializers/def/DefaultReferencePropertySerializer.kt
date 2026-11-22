package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.serializers.Serializer
import java.util.UUID
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class DefaultReferencePropertySerializer<P : Any, T : Any>(
    val propertyLayout: PropertyLayout<P, T>,
    private val declaredClassSerializer: Serializer<T>,
) : PropertySerializer<P> {
    override fun serialize(context: SerializerContext, parentValue: P, sink: DataSink) {
        val value = propertyLayout.prop.get(parentValue)
        if (propertyLayout.typeRef.isNullable) {
            sink.putNullableUuid(value?.let { referenceFor(context, it) })
        } else {
            val nonNullValue = requireNotNull(value) {
                "Attempting to write null value on non-null property ${propertyLayout.prop.name}"
            }
            sink.putUuid(referenceFor(context, nonNullValue))
        }
    }

    private fun referenceFor(context: SerializerContext, value: T): UUID {
        require(declaredClassSerializer.supportedClassLayout.kClass.isInstance(value)) {
            "Incompatible value for property ${propertyLayout.prop.name}. " +
                "Expected ${declaredClassSerializer.supportedClassLayout.kClass.qualifiedName}, got ${value::class.qualifiedName}"
        }
        val serializer = declaredClassSerializer.deriveRuntimeTypeSerializer(context, value::class)
        return context.storeOrReferenceChecked(value, serializer)
    }

    override fun <Child : P> deserialize(context: SerializerContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val id = if (propertyLayout.typeRef.isNullable) source.getNullableUuid() else source.getUuid()
        objectBuilder.propertyValue(propertyLayout, id?.let { context.loadReference(it, declaredClassSerializer) })
    }
}
