package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.encodeChecked
import net.codesup.hardgraph.objectio.codecs.inlineObjectId
import net.codesup.hardgraph.objectio.meta.PropertyLayout

class DefaultOpenValuePropertyCodec<P : Any, T : Any>(
    val propertyLayout: PropertyLayout<P, T>,
    val declaredClassTypeCodec: Codec<T>
): PropertyCodec<P> {
    override fun encode(context: CodecContext, parentValue: P, sink: DataSink) {
        if (propertyLayout.typeRef.isNullable) {
            sink.nullable(propertyLayout.prop.getter.call(parentValue)) { pv ->
                encodeValue(context, pv, this)
            }
        } else {
            val pv = requireNotNull(propertyLayout.prop.getter.call(parentValue)) {
                "Attempting to set null value on non-null property ${propertyLayout.prop.name}"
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
        val value = if (!propertyLayout.typeRef.isNullable || source.getBoolean()) {
            val codec = declaredClassTypeCodec.deriveRuntimeTypeCodec(context, source.getUuid())
            codec.decode(context, inlineObjectId, source)
        } else {
            null
        }
        objectBuilder.propertyValue(propertyLayout, value)
    }
}
