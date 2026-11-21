package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.serializers.SerializerContext

interface PropertySerializer<P : Any, T : Any> {
    fun serialize(context: SerializerContext, parentValue: P, sink: DataSink)
}

