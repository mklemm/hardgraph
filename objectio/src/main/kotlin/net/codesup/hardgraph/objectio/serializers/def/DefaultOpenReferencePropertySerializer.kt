package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.buffer.OpenReference
import net.codesup.hardgraph.objectio.meta.PropertyLayout

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class DefaultOpenReferencePropertySerializer<P : Any, T : Any>(
    val propertyLayout: PropertyLayout<P, T>,
    val declaredClassTypeSerializer: Serializer<*>
): PropertySerializer<P, T> {
    override fun serialize(context: SerializerContext, parentValue: P, sink: DataSink) {
        val value = propertyLayout.prop.get(parentValue)
        if (propertyLayout.typeRef.isNullable) {
            sink.putNullableOpenReference(value?.let { referenceFor(context, it) })
        } else {
            val nonNullValue = requireNotNull(value) {
                "Attempting to write null value on non-null property ${propertyLayout.prop.name}"
            }
            sink.putOpenReference(referenceFor(context, nonNullValue))
        }
    }

    private fun referenceFor(context: SerializerContext, value: T): OpenReference {
        val declaredClass = declaredClassTypeSerializer.supportedClassLayout.kClass
        require(declaredClass.isInstance(value)) {
            "Incompatible value for property ${propertyLayout.prop.name}. " +
                "Expected ${declaredClass.qualifiedName}, got ${value::class.qualifiedName}"
        }
        val serializer = context.getSerializerByClass(value::class)
        return OpenReference(serializer.supportedClassLayout.id, context.storeOrReferenceChecked(value, serializer))
    }
}
