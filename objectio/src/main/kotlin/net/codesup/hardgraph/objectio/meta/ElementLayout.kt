package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.codecs.impl.DefaultFinalValueElementCodec
import net.codesup.hardgraph.objectio.codecs.impl.DefaultOpenValueElementCodec
import net.codesup.hardgraph.objectio.codecs.impl.DefaultReferenceElementCodec
import net.codesup.hardgraph.objectio.codecs.impl.ElementCodec
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveElementCodec

class ElementLayout<P : Any, T : Any>(
    val typeRef: TypeRef<T>
)  {
    fun createCodec(codecRegistryBuilder: CodecRegistryBuilder): ElementCodec<P, T> {
        if (typeRef.typeKind == TypeKind.Primitive) {
            return PrimitiveElementCodec(this, PrimitiveCodecs.codecFor(typeRef))
        }

        val codec = codecRegistryBuilder.getOrCreateCodec(typeRef)
        if (typeRef.typeKind == TypeKind.ReferenceType) {
            return DefaultReferenceElementCodec(this, codec)
        }

        return if (codec.supportedClassLayout.isNotFinal) {
            DefaultOpenValueElementCodec(this, codec)
        } else {
            DefaultFinalValueElementCodec(this, codec)
        }
    }
}
