package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.encodeChecked
import net.codesup.hardgraph.objectio.codecs.inlineObjectId
import net.codesup.hardgraph.objectio.meta.PropertyLayout

class DefaultFinalValuePropertyCodec<P : Any, T : Any>(
    val propertyLayout: PropertyLayout<P, T>,
    val classTypeCodec: Codec<T>
): PropertyCodec<P> {
    override fun encode(context: CodecContext, parentValue: P, sink: DataSink) {
        if (propertyLayout.typeRef.isNullable) {
            sink.nullable(propertyLayout.prop.getter.call(parentValue)) { pv ->
                classTypeCodec.encodeChecked(context, pv, this)
            }
        } else {
            classTypeCodec.encodeChecked(context, requireNotNull(propertyLayout.prop.getter.call(parentValue)) {
                "Attempting to set null value on non-null property ${propertyLayout.prop.name}"
            }, sink)
        }
    }

    override fun <Child : P> decode(context: CodecContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val value = if (!propertyLayout.typeRef.isNullable || source.getBoolean()) {
            classTypeCodec.decode(context, inlineObjectId, source)
        } else {
            null
        }
        objectBuilder.propertyValue(propertyLayout, value)
    }
}
