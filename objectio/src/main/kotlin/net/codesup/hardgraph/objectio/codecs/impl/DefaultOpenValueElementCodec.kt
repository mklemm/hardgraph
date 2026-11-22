package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.encodeChecked
import net.codesup.hardgraph.objectio.codecs.inlineObjectId

class DefaultOpenValueElementCodec<P : Any, T : Any>(
    val layout: ElementLayout<P, T>,
    val declaredClassTypeCodec: Codec<T>
): ElementCodec<P,T> {
    override fun encode(context: CodecContext, value: T?, sink: DataSink) {
        if (layout.typeRef.isNullable) {
            sink.nullable(value) { pv ->
                encodeValue(context, pv, this)
            }
        } else {
            val pv = requireNotNull(value) {
                "Attempting to set null value on non-null collection element"
            }
            encodeValue(context, pv, sink)
        }
    }

    private fun encodeValue(context: CodecContext, value: T, sink: DataSink) {
        val codec = declaredClassTypeCodec.deriveRuntimeTypeCodec(context, value::class)
        sink.putUuid(codec.supportedClassLayout.id)
        codec.encodeChecked(context, value, sink)
    }

    override fun <Child : P> decode(context: CodecContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val value = if (!layout.typeRef.isNullable || source.getBoolean()) {
            val codec = declaredClassTypeCodec.deriveRuntimeTypeCodec(context, source.getUuid())
            codec.decode(context, inlineObjectId, source)
        } else {
            null
        }
        objectBuilder.elementValue(layout, value)
    }
}
