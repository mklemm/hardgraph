package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.serializers.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.serializers.Serializer
import net.codesup.hardgraph.objectio.serializers.SerializerContextBuilder
import net.codesup.hardgraph.objectio.serializers.SerializerFactory
import java.util.*
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
class ClassLayout<T : Any>(val id: UUID, val kClass: KClass<T>, val kind: TypeKind, val isSequence: Boolean, val supertypes: List<ClassLayout<in T>>, val propertyLayouts: List<PropertyLayout<T, *>>, val serializerFactory: SerializerFactory<T>, val objectBuilderFactory: ObjectBuilderFactory<T>) {
    val isNotFinal: Boolean = !kClass.isFinal

    fun createSerializer(serializerContextBuilder: SerializerContextBuilder) : Serializer<T> {
        return serializerFactory.createSerializer(serializerContextBuilder, this)
    }

    fun <E: Any> createSequenceSerializer(serializerContextBuilder: SerializerContextBuilder, elementLayout: ElementLayout<T,E>) :Serializer<T> {
        return serializerFactory.createSequenceSerializer(serializerContextBuilder, this, elementLayout)
    }
}
