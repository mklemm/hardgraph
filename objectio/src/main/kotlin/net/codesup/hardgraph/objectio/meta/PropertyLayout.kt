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
    val isReference: Boolean = true
) {
    fun createSerializer(serializerContextBuilder: SerializerContextBuilder): PropertySerializer<P,T> {
        return when {
            typeRef.isPrimitive -> PrimitivePropertySerializer(this)
            isReference -> serializerContextBuilder.getOrCreateSerializer(typeRef.typeId).let { sl ->
                if (sl.supportedClassLayout.isOpen)
                    DefaultOpenReferencePropertySerializer(this, sl)
                else
                    DefaultFinalReferencePropertySerializer(this, sl)
            }

            else -> serializerContextBuilder.getOrCreateSerializer(typeRef.typeId).let { sl ->
                if (sl.supportedClassLayout.isOpen)
                    DefaultOpenValuePropertySerializer(this, sl)
                else
                    DefaultFinalValuePropertySerializer(this, sl)
            }
        }
    }
}
