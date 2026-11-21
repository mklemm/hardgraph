package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.meta.PropertyLayout

class PrimitivePropertySerializer<P : Any, T : Any>(val propertyLayout: PropertyLayout<P, T>): PropertySerializer<P, T> {

    val primitiveWriteFunction =
        requireNotNull(primitiveWriters[propertyLayout.typeRef.typeId]) {
            "There is no primitive writer for type ${propertyLayout.prop.returnType} of property ${propertyLayout.prop.name}, typeId=${propertyLayout.typeRef.typeId}"
        }

    val primitiveReadFunction = requireNotNull(primitiveReaders[propertyLayout.typeRef.typeId]) {
        "There is no primitive reader for type ${propertyLayout.prop.returnType} of property ${propertyLayout.prop.name}, typeId=${propertyLayout.typeRef.typeId}"
    }

    override fun serialize(context: SerializerContext, parentValue: P, sink: DataSink) {
        val propertyValue = propertyLayout.prop.getter.call(parentValue)
        primitiveWriteFunction.write(sink, propertyValue, propertyLayout.typeRef.isNullable)
    }
}
