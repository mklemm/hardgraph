package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContext
import net.codesup.hardgraph.objectio.serializers.serializeChecked
import net.codesup.hardgraph.objectio.serializers.inlineObjectId

class DefaultOpenValueElementSerializer<P : Any, T : Any>(
    val layout: ElementLayout<P, T>,
    val declaredClassTypeSerializer: Serializer<T>
): ElementSerializer<P,T> {
    override fun serialize(context: SerializerContext, value: T?, sink: DataSink) {
        if (layout.typeRef.isNullable) {
            sink.nullable(value) { pv ->
                serializeValue(context, pv, this)
            }
        } else {
            val pv = requireNotNull(value) {
                "Attempting to set null value on non-null collection element"
            }
            serializeValue(context, pv, sink)
        }
    }

    private fun serializeValue(context: SerializerContext, value: T, sink: DataSink) {
        val serializer = declaredClassTypeSerializer.deriveRuntimeTypeSerializer(context, value::class)
        sink.putUuid(serializer.supportedClassLayout.id)
        serializer.serializeChecked(context, value, sink)
    }

    override fun <Child : P> deserialize(context: SerializerContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        val value = if (!layout.typeRef.isNullable || source.getBoolean()) {
            val serializer = declaredClassTypeSerializer.deriveRuntimeTypeSerializer(context, source.getUuid())
            serializer.deserialize(context, inlineObjectId, source)
        } else {
            null
        }
        objectBuilder.elementValue(layout, value)
    }
}
