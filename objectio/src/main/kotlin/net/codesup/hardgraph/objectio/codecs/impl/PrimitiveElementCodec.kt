package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.CodecContext

class PrimitiveElementCodec<P : Any, T : Any>(
    val layout: ElementLayout<P, T>,
    private val codec: PrimitiveCodec<T>,
) : ElementCodec<P,T> {
    override fun <Child : P> decode(context: CodecContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val value = if (layout.typeRef.isNullable) codec.nullableReader(source) else codec.reader(source)
        objectBuilder.elementValue(layout, value)
    }

    override fun encode(context: CodecContext, value: T?, sink: DataSink) {
        if (layout.typeRef.isNullable) {
            codec.nullableWriter(sink, value)
        } else {
            codec.writer(sink, requireNotNull(value))
        }
    }
}
