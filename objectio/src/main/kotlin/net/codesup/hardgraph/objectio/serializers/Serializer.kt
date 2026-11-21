package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.full.cast

/**
 * @author Mirko Klemm 2026-11-20
 *
 */

interface Serializer<T:Any> {
    val supportedClassLayout: ClassLayout<T>
    fun serialize(context: SerializerContext, value: T, sink: DataSink)
    fun deserialize(context: SerializerContext, id: UUID, source: DataSource): T
}

internal fun <T : Any> Serializer<T>.checkedValue(value: Any): T =
    supportedClassLayout.kClass.cast(value)

internal fun <T : Any> Serializer<T>.serializeChecked(context: SerializerContext, value: Any, sink: DataSink) {
    serialize(context, checkedValue(value), sink)
}

internal fun <T : Any> Serializer<*>.forClass(kClass: KClass<T>): Serializer<T> {
    require(supportedClassLayout.kClass == kClass) {
        "Expected a serializer for ${kClass.qualifiedName}, got ${supportedClassLayout.kClass.qualifiedName}"
    }
    // The layout's KClass<T> is the type token for this serializer's T.
    @Suppress("UNCHECKED_CAST")
    return this as Serializer<T>
}
