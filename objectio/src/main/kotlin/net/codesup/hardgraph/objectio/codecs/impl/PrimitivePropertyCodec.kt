package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.meta.PropertyLayout

class PrimitivePropertyCodec<P : Any, T : Any>(
    val propertyLayout: PropertyLayout<P, T>,
    private val codec: PrimitiveCodec<T>,
) : PropertyCodec<P> {
    override fun <Child : P> decode(context: CodecContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val value = if (propertyLayout.typeRef.isNullable) codec.nullableReader(source) else codec.reader(source)
        objectBuilder.propertyValue(propertyLayout, value)
    }

    override fun encode(context: CodecContext, parentValue: P, sink: DataSink) {
        val value = propertyLayout.prop.get(parentValue)
        if (propertyLayout.typeRef.isNullable) {
            codec.nullableWriter(sink, value)
        } else {
            codec.writer(sink, requireNotNull(value))
        }
    }
}
