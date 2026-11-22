package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.SerializerContext

class PrimitiveElementSerializer<P : Any, T : Any>(
    val layout: ElementLayout<P, T>,
    private val codec: PrimitiveCodec<T>,
) : ElementSerializer<P,T> {
    override fun <Child : P> deserialize(context: SerializerContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val value = if (layout.typeRef.isNullable) codec.nullableReader(source) else codec.reader(source)
        objectBuilder.elementValue(layout, value)
    }

    override fun serialize(context: SerializerContext, value: T?, sink: DataSink) {
        if (layout.typeRef.isNullable) {
            codec.nullableWriter(sink, value)
        } else {
            codec.writer(sink, requireNotNull(value))
        }
    }
}
