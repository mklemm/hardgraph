package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.serializers.serializeChecked
import net.codesup.hardgraph.objectio.serializers.inlineObjectId
import net.codesup.hardgraph.objectio.meta.PropertyLayout

class DefaultFinalValuePropertySerializer<P : Any, T : Any>(
    val propertyLayout: PropertyLayout<P, T>,
    val classTypeSerializer: Serializer<T>
): PropertySerializer<P> {
    override fun serialize(context: SerializerContext, parentValue: P, sink: DataSink) {
        if (propertyLayout.typeRef.isNullable) {
            sink.nullable(propertyLayout.prop.getter.call(parentValue)) { pv ->
                classTypeSerializer.serializeChecked(context, pv, this)
            }
        } else {
            classTypeSerializer.serializeChecked(context, requireNotNull(propertyLayout.prop.getter.call(parentValue)) {
                "Attempting to set null value on non-null property ${propertyLayout.prop.name}"
            }, sink)
        }
    }

    override fun <Child : P> deserialize(context: SerializerContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val value = if (!propertyLayout.typeRef.isNullable || source.getBoolean()) {
            classTypeSerializer.deserialize(context, inlineObjectId, source)
        } else {
            null
        }
        objectBuilder.propertyValue(propertyLayout, value)
    }
}
