package net.codesup.hardgraph.objectio

import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContext

class NullableSerializer<T:Any>(val serializer: Serializer<T>) {
    fun marshal(context: SerializerContext, value: T?, sink: DataSink) {
        if (value == null) {
            sink.putByte(0)
        } else {
            sink.putByte(1)
            serializer.serialize(context, value, sink)
        }
    }
}
