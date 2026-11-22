package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContextBuilder
import net.codesup.hardgraph.objectio.serializers.SerializerFactory

class DefaultClassValueSerializerFactory<T:Any>(): SerializerFactory<T> {
    override fun createSerializer(
        serializerContextBuilder: SerializerContextBuilder,
        classLayout: ClassLayout<T>
    ): Serializer<T> {
        val supertypeSerializers = classLayout.supertypes.map { serializerContextBuilder.getOrCreateSerializer(it) }
        val propertySerializers = classLayout.propertyLayouts.map { it.createSerializer(serializerContextBuilder) }
        return DefaultClassValueSerializer(classLayout, supertypeSerializers, propertySerializers)
    }

    override fun <E: Any> createSequenceSerializer(
           serializerContextBuilder: SerializerContextBuilder,
           classLayout: ClassLayout<T>,
           elementLayout: ElementLayout<T, E>
       ): Serializer<T> {
        val elementSerializer = elementLayout.createSerializer(serializerContextBuilder)
        return SequenceClassValueSerializer<T,E>(classLayout, elementSerializer)
    }
}
