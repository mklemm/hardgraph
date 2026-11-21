package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.buffer.FinalReference
import net.codesup.hardgraph.objectio.meta.PropertyLayout

class DefaultFinalReferencePropertySerializer<P : Any, T : Any>(
    val propertyLayout: PropertyLayout<P, T>,
    val classTypeSerializer: Serializer<*>
):PropertySerializer<P, T> {
    override fun serialize(context: SerializerContext, parentValue: P, sink: DataSink) {
        if (propertyLayout.typeRef.isNullable) {
            val propertyValue = propertyLayout.prop.getter.call(parentValue)
            val objectId = propertyValue?.let { pv ->
                context.storeOrReferenceChecked(pv, classTypeSerializer)
            }
            sink.putNullableFinalReference(objectId?.let { oid ->
                FinalReference(oid)
            })
        } else {
            val propertyValue = requireNotNull(propertyLayout.prop.getter.call(parentValue)) {
                "Attempting to write null value on non-null property ${propertyLayout.prop.name}"
            }
            val objectId = context.storeOrReferenceChecked(propertyValue, classTypeSerializer)
            sink.putFinalReference(FinalReference(objectId))
        }
    }
}
