package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.buffer.FinalReference
import net.codesup.hardgraph.objectio.meta.PropertyLayout

class DefaultFinalReferencePropertySerializer<P : Any, T : Any>(
    val propertyLayout: PropertyLayout<P, T>,
    val classTypeSerializer: Serializer<T>
):PropertySerializer<P> {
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

    override fun <Child : P> deserialize(context: SerializerContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val reference = if (propertyLayout.typeRef.isNullable) source.getNullableFinalReference() else source.getFinalReference()
        objectBuilder.propertyValue(propertyLayout, reference?.let { context.load(it.uuid, classTypeSerializer) })
    }
}
