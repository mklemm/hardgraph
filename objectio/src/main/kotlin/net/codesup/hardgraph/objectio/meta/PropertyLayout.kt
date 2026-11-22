package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.CodecContextBuilder
import net.codesup.hardgraph.objectio.codecs.impl.*
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.memberProperties

/**
 * @author Mirko Klemm 2026-11-20
 *
 */

class PropertyLayout<P : Any, T : Any>(
    val prop: KProperty1<P, T?>,
    val typeRef: TypeRef<T>,
    val elementTypeRef: TypeRef<*>?,
    val mapKeyTypeRef: TypeRef<*>? = null,
) {
    fun createCodec(codecContextBuilder: CodecContextBuilder): PropertyCodec<P> {
        if (typeRef.typeKind == TypeKind.Primitive) {
            return PrimitivePropertyCodec(this, PrimitiveCodecs.codecFor(typeRef))
        }

        val codec = if (mapKeyTypeRef != null) {
            codecContextBuilder.createMapCodec(
                codecContextBuilder.classRegistry.layoutFor(typeRef), mapKeyTypeRef, checkNotNull(elementTypeRef)
            )
        } else if (elementTypeRef != null) {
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

    fun data() = PropertyLayoutData<P,T>(prop.name, typeRef, elementTypeRef, mapKeyTypeRef)
    companion object {
        fun <P: Any, T: Any> fromData(owningClass: KClass<P>, data: PropertyLayoutData<P,T>):PropertyLayout<P, T> {
            return PropertyLayout<P,T>(owningClass.memberProperties.first { it.name == data.propertyName } as KProperty1<P,T>, data.typeRef, data.elementTypeRef, data.mapKeyTypeRef)
        }
    }
}

data class PropertyLayoutData<P : Any, T : Any>(
    val propertyName: String,
    val typeRef: TypeRef<T>,
    val elementTypeRef: TypeRef<*>?,
    val mapKeyTypeRef: TypeRef<*>?,
)

