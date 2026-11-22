package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.encodeChecked
import net.codesup.hardgraph.objectio.codecs.inlineObjectId

class DefaultFinalValueElementCodec<P : Any, T : Any>(
    val layout: ElementLayout<P, T>,
    val classTypeCodec: Codec<T>
): ElementCodec<P,T> {
    override fun encode(context: CodecContext, value: T?, sink: DataSink) {
        if (layout.typeRef.isNullable) {
            sink.nullable(value) { pv ->
                classTypeCodec.encodeChecked(context, pv, this)
            }
        } else {
            classTypeCodec.encodeChecked(context, requireNotNull(value) {
                "Attempting to set null value on non-null collection element"
            }, sink)
        }
    }

    override fun <Child : P> decode(context: CodecContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val value = if (!layout.typeRef.isNullable || source.getBoolean()) {
            classTypeCodec.decode(context, inlineObjectId, source)
        } else {
            null
        }
        objectBuilder.elementValue(layout, value)
    }
}
