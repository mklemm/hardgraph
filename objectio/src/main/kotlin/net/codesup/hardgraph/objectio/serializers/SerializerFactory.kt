package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
interface SerializerFactory<T:Any> {
    fun createSerializer(
        serializerContextBuilder: SerializerContextBuilder,
        classLayout: ClassLayout<T>
    ): Serializer<T>
    /** Creates a serializer bound to one property's synthetic contents layout. */
    fun <E: Any> createSequenceSerializer(
        serializerContextBuilder: SerializerContextBuilder,
        classLayout: ClassLayout<T>,
        elementLayout: ElementLayout<T, E>
    ): Serializer<T>
}
