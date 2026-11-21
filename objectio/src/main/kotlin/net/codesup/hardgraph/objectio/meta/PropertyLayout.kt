package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.serializers.SerializerContextBuilder
import net.codesup.hardgraph.objectio.serializers.def.DefaultFinalReferencePropertySerializer
import net.codesup.hardgraph.objectio.serializers.def.DefaultFinalValuePropertySerializer
import net.codesup.hardgraph.objectio.serializers.def.DefaultOpenReferencePropertySerializer
import net.codesup.hardgraph.objectio.serializers.def.DefaultOpenValuePropertySerializer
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
) : ClassProperty<P> {
    override fun createSerializer(serializerContextBuilder: SerializerContextBuilder): PropertySerializer<P> {
        if (typeRef.typeKind == TypeKind.Primitive) {
            return PrimitivePropertySerializer(this, PrimitiveCodecs.codecFor(typeRef))
        }

        val serializer = serializerContextBuilder.getOrCreateSerializer(typeRef)
        val isPolymorphic = serializer.supportedClassLayout.isNotFinal
        return if (typeRef.typeKind == TypeKind.ReferenceType) {
            if (isPolymorphic) DefaultOpenReferencePropertySerializer(this, serializer)
            else DefaultFinalReferencePropertySerializer(this, serializer)
        } else {
            if (isPolymorphic) DefaultOpenValuePropertySerializer(this, serializer)
            else DefaultFinalValuePropertySerializer(this, serializer)
        }
    }
}
