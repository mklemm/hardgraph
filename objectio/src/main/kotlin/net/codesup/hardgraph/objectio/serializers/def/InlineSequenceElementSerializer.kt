package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.serializers.inlineObjectId

internal class InlineSequenceElementSerializer<P : Any, T : Any>(
    private val layout: ElementLayout<P, T>,
    private val sequenceSerializer: Serializer<T>,
) : ElementSerializer<P,T> {
    override fun serialize(context: SerializerContext, value: T?, sink: DataSink) {
        if (layout.typeRef.isNullable) {
            sink.nullable(value) { sequenceSerializer.serialize(context, it, this) }
        } else {
            val sequence = requireNotNull(value) { "Null value for non-null sequence element" }
            sequenceSerializer.serialize(context, sequence, sink)
        }
    }

    override fun <Child : P> deserialize(
        context: SerializerContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>,
    ) {
        val value = if (!layout.typeRef.isNullable || source.getBoolean()) {
            sequenceSerializer.deserialize(context, inlineObjectId, source)
        } else {
            null
        }
        objectBuilder.elementValue(layout, value)
    }
}
