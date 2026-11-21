package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
interface SerializerFactory<T:Any> {
    fun createSerializer(serializerContextBuilder: SerializerContextBuilder, classLayout: ClassLayout<T>): Serializer<T>
}
