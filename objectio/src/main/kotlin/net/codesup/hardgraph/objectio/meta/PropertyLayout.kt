package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.CodecContextBuilder
import net.codesup.hardgraph.objectio.codecs.impl.*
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
    fun createCodec(codecContextBuilder: CodecContextBuilder): PropertyCodec<P> {
        if (typeRef.typeKind == TypeKind.Primitive) {
            return PrimitivePropertyCodec(this, PrimitiveCodecs.codecFor(typeRef))
        }

        val codec = if (elementTypeRef != null) {
            codecContextBuilder.createSequenceCodec(typeRef, elementTypeRef)
        } else {
            codecContextBuilder.getOrCreateCodec(typeRef)
        }
        if (typeRef.typeKind == TypeKind.ReferenceType) {
            return DefaultReferencePropertyCodec(this, codec)
        }

        return if (codec.supportedClassLayout.isNotFinal) {
            DefaultOpenValuePropertyCodec(this, codec)
        } else {
            DefaultFinalValuePropertyCodec(this, codec)
        }
    }
}

