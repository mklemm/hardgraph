package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.serializers.ObjectBuilder
import net.codesup.hardgraph.objectio.serializers.SerializerContext

interface PropertySerializer<P : Any, T : Any> {
    fun serialize(context: SerializerContext, parentValue: P, sink: DataSink)
    fun deserialize(context: SerializerContext, source: DataSource, objectBuilder: ObjectBuilder<T>): T
}

