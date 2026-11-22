package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.serializers.SerializerContextBuilder
import net.codesup.hardgraph.objectio.serializers.def.DefaultFinalValueElementSerializer
import net.codesup.hardgraph.objectio.serializers.def.DefaultOpenValueElementSerializer
import net.codesup.hardgraph.objectio.serializers.def.DefaultReferenceElementSerializer
import net.codesup.hardgraph.objectio.serializers.def.ElementSerializer
import net.codesup.hardgraph.objectio.serializers.def.InlineSequenceElementSerializer
import net.codesup.hardgraph.objectio.serializers.def.PrimitiveCodecs
import net.codesup.hardgraph.objectio.serializers.def.PrimitiveElementSerializer

class ElementLayout<P : Any, T : Any>(
    val typeRef: TypeRef<T>
)  {
    fun createSerializer(serializerContextBuilder: SerializerContextBuilder): ElementSerializer<P, T> {
        if (typeRef.typeKind == TypeKind.Primitive) {
            return PrimitiveElementSerializer(this, PrimitiveCodecs.codecFor(typeRef))
        }

        val serializer = serializerContextBuilder.getOrCreateSerializer(typeRef)
        if (typeRef.typeKind == TypeKind.ReferenceType) {
            return DefaultReferenceElementSerializer(this, serializer.supportedClassLayout.kClass)
        }

        return if (serializer.supportedClassLayout.isNotFinal) {
            DefaultOpenValueElementSerializer(this, serializer)
        } else {
            DefaultFinalValueElementSerializer(this, serializer)
        }
    }
}
