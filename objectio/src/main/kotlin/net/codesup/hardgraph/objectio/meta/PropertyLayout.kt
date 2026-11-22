package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.serializers.SerializerContextBuilder
import net.codesup.hardgraph.objectio.serializers.def.*
import kotlin.reflect.KProperty1

/**
 * @author Mirko Klemm 2026-11-20
 *
 */

class PropertyLayout<P : Any, T : Any>(
    val prop: KProperty1<P, T?>,
    val typeRef: TypeRef<T>,
    val elementTypeRef: TypeRef<*>?
) {
    fun createSerializer(serializerContextBuilder: SerializerContextBuilder): PropertySerializer<P> {
        if (typeRef.typeKind == TypeKind.Primitive) {
            return PrimitivePropertySerializer(this, PrimitiveCodecs.codecFor(typeRef))
        }

        val serializer =
            if (elementTypeRef == null) serializerContextBuilder.getOrCreateSerializer(typeRef) else serializerContextBuilder.createSequenceSerializer(
                typeRef,
                elementTypeRef
            )
        if (typeRef.typeKind == TypeKind.ReferenceType) {
            return DefaultReferencePropertySerializer(this, serializer)
        }

        return if (serializer.supportedClassLayout.isNotFinal) {
            DefaultOpenValuePropertySerializer(this, serializer)
        } else {
            DefaultFinalValuePropertySerializer(this, serializer)
        }
    }
}

