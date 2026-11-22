package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.serializers.serializeChecked
import net.codesup.hardgraph.objectio.serializers.inlineObjectId

class DefaultFinalValueElementSerializer<P : Any, T : Any>(
    val layout: ElementLayout<P, T>,
    val classTypeSerializer: Serializer<T>
): ElementSerializer<P,T> {
    override fun serialize(context: SerializerContext, value: T?, sink: DataSink) {
        if (layout.typeRef.isNullable) {
            sink.nullable(value) { pv ->
                classTypeSerializer.serializeChecked(context, pv, this)
            }
        } else {
            classTypeSerializer.serializeChecked(context, requireNotNull(value) {
                "Attempting to set null value on non-null collection element"
            }, sink)
        }
    }

    override fun <Child : P> deserialize(context: SerializerContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val value = if (!layout.typeRef.isNullable || source.getBoolean()) {
            classTypeSerializer.deserialize(context, inlineObjectId, source)
        } else {
            null
        }
        objectBuilder.elementValue(layout, value)
    }
}
