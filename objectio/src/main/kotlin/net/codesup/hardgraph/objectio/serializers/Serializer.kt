package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.serializers.def.ElementSerializer
import java.util.UUID
import kotlin.reflect.full.cast

/** Inline objects have no stored object ID. */
internal val inlineObjectId = UUID(0, 0)

/**
 * @author Mirko Klemm 2026-11-20
 *
 */

interface Serializer<T:Any> {
    val supportedClassLayout: ClassLayout<T>
    fun serialize(context: SerializerContext, value: T, sink: DataSink)
    fun deserialize(context: SerializerContext, id: UUID, source: DataSource): T

    /** Reads this class's serialized fields into the builder for the concrete object. */
    fun <Child : T> deserializeProperties(context: SerializerContext, source: DataSource, objectBuilder: ObjectBuilder<Child>)
}

internal fun <T : Any> Serializer<T>.checkedValue(value: Any): T =
    supportedClassLayout.kClass.cast(value)

internal fun <T : Any> Serializer<T>.serializeChecked(context: SerializerContext, value: Any, sink: DataSink) {
    serialize(context, checkedValue(value), sink)
}
