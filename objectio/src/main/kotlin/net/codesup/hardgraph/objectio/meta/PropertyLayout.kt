package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.codecs.impl.*
import net.codesup.hardgraph.objectio.store.StoredTypeRef
import kotlin.reflect.KProperty1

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


    fun createCodec(codecRegistryBuilder: CodecRegistryBuilder): PropertyCodec<P> {
        if (typeRef.typeKind == TypeKind.Primitive) {
            return PrimitivePropertyCodec(this, PrimitiveCodecs.codecFor(typeRef))
        }

        val codec = if (mapKeyTypeRef != null) {
            codecRegistryBuilder.createMapCodec(
                codecRegistryBuilder.classRegistry.layoutFor(typeRef), mapKeyTypeRef, checkNotNull(elementTypeRef)
            )
        } else if (elementTypeRef != null) {
            codecRegistryBuilder.createSequenceCodec(typeRef, elementTypeRef)
        } else {
            codecRegistryBuilder.getOrCreateCodec(typeRef)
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

    fun toStoreVersion() = StoredPropertyLayout(prop.name,
        StoredTypeRef(typeRef.typeId, typeRef.isNullable, typeRef.typeKind),
        elementTypeRef?.let { ref -> StoredTypeRef(ref.typeId, ref.isNullable, ref.typeKind) },
        mapKeyTypeRef?.let { ref -> StoredTypeRef(ref.typeId, ref.isNullable, ref.typeKind) }
    )

}


