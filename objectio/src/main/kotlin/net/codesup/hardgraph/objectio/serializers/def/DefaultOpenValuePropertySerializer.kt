package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.serializers.serializeChecked
import net.codesup.hardgraph.objectio.meta.PropertyLayout

class DefaultOpenValuePropertySerializer<P : Any, T : Any>(
    val propertyLayout: PropertyLayout<P, T>,
    val declaredClassTypeSerializer: Serializer<*>
): PropertySerializer<P, T> {
    override fun serialize(context: SerializerContext, parentValue: P, sink: DataSink) {
        if (propertyLayout.typeRef.isNullable) {
            sink.nullable(propertyLayout.prop.getter.call(parentValue)) { pv ->
                val classTypeSerializer = context.getSerializerByClass(pv::class)
                classTypeSerializer.serializeChecked(context, pv, this)
            }
        } else {
            val pv = requireNotNull(propertyLayout.prop.getter.call(parentValue)) {
                "Attempting to set null value on non-null property ${propertyLayout.prop.name}"
            }
            val classTypeSerializer = context.getSerializerByClass(pv::class)
            classTypeSerializer.serializeChecked(context, pv, sink)
        }
    }
}
