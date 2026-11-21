package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.meta.PropertyLayout

class PrimitivePropertySerializer<P : Any, T : Any>(
    val propertyLayout: PropertyLayout<P, T>,
    private val codec: PrimitiveCodec<T>,
) : PropertySerializer<P> {
    override fun <Child : P> deserialize(context: SerializerContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val value = if (propertyLayout.typeRef.isNullable) codec.nullableReader(source) else codec.reader(source)
        objectBuilder.propertyValue(propertyLayout, value)
    }

    override fun serialize(context: SerializerContext, parentValue: P, sink: DataSink) {
        val value = propertyLayout.prop.get(parentValue)
        if (propertyLayout.typeRef.isNullable) {
            codec.nullableWriter(sink, value)
        } else {
            codec.writer(sink, requireNotNull(value))
        }
    }
}
