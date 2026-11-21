package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.serializers.SerializerContextBuilder
import net.codesup.hardgraph.objectio.serializers.def.DefaultFinalValuePropertySerializer
import net.codesup.hardgraph.objectio.serializers.def.DefaultOpenValuePropertySerializer
import net.codesup.hardgraph.objectio.serializers.def.DefaultReferencePropertySerializer
import net.codesup.hardgraph.objectio.serializers.def.PrimitiveCodecs
import net.codesup.hardgraph.objectio.serializers.def.PrimitivePropertySerializer
import net.codesup.hardgraph.objectio.serializers.def.PropertySerializer
import kotlin.reflect.KProperty1

/**
 * @author Mirko Klemm 2026-11-20
 *
 */
interface ClassProperty<P : Any> {
    fun createSerializer(serializerContextBuilder: SerializerContextBuilder): PropertySerializer<P>
}

class PropertyLayout<P : Any, T : Any>(
    val prop: KProperty1<P, T?>,
    val typeRef: TypeRef<T>,
    val sequenceProperty: SequencePropertyLayout<T>? = null,
) : ClassProperty<P> {
    override fun createSerializer(serializerContextBuilder: SerializerContextBuilder): PropertySerializer<P> {
        sequenceProperty?.let {
            val serializer = serializerContextBuilder.createSequenceSerializer(typeRef, it)
            return DefaultFinalValuePropertySerializer(this, serializer)
        }
        if (typeRef.typeKind == TypeKind.Primitive) {
            return PrimitivePropertySerializer(this, PrimitiveCodecs.codecFor(typeRef))
        }

        val serializer = serializerContextBuilder.getOrCreateSerializer(typeRef)
        if (typeRef.typeKind == TypeKind.ReferenceType) {
            return DefaultReferencePropertySerializer(this, serializer.supportedClassLayout.kClass)
        }

        return if (serializer.supportedClassLayout.isNotFinal) {
            DefaultOpenValuePropertySerializer(this, serializer)
        } else {
            DefaultFinalValuePropertySerializer(this, serializer)
        }
    }
}
