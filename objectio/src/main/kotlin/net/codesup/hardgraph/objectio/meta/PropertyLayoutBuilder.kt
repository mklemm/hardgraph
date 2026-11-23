package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs.idFor
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.KVariance
import kotlin.reflect.jvm.jvmErasure


class PropertyLayoutBuilder<P : Any, T : Any> internal constructor(
    private val classRegistryBuilder: ClassRegistryBuilder,
    val property: KProperty1<P, T?>,
) {
    /** Overrides the element's declared kind for this property. Null uses the declared kind. */
    var elementTypeKind: TypeKind? = null

    /** Overrides the map key's declared kind for this property. Null uses the declared kind. */
    var mapKeyTypeKind: TypeKind? = null

    /** Overrides the property kind. Null uses the declared kind. */
    var typeKind: TypeKind? = null

    fun build(): PropertyLayout<P, T> {
        val returnType = property.returnType
        require(returnType.classifier is KClass<*>) { "Unsupported type $returnType for property ${property.name}" }
        val propertyTypeClass = returnType.jvmErasure
        val declaredType = classRegistryBuilder.createTypeRef(propertyTypeClass, returnType.isMarkedNullable)
        val propertyKind = typeKind ?: declaredType.typeKind
        require((propertyKind == TypeKind.Primitive) == (declaredType.typeKind == TypeKind.Primitive)) {
            "Property kind $propertyKind is incompatible with $returnType for ${property.name}"
        }
        val isMap = Map::class.java.isAssignableFrom(propertyTypeClass.java)
        val elementTypeRef = checkedTypeArgumentRef(propertyKind, propertyTypeClass, elementTypeKind, if (isMap) 1 else 0)
        require(elementTypeRef != null || elementTypeKind == null) {
            "Element kind can only be set for sequence property ${property.name}"
        }
        val keyType = if (isMap && elementTypeRef != null) checkedTypeArgumentRef(propertyKind, propertyTypeClass, mapKeyTypeKind, 0) else null
        return PropertyLayout(property, TypeRef(declaredType.typeId, declaredType.isNullable, propertyKind), elementTypeRef, keyType)
    }

    private fun checkedTypeArgumentRef(
        propertyTypeKind: TypeKind,
        propertyTypeClass: KClass<*>,
        overrideTypeKind: TypeKind?,
        typeArgIndex: Int,
    ): TypeRef<out Any>? = if (propertyTypeKind != TypeKind.Primitive &&
        classRegistryBuilder.classLayoutBuilder(propertyTypeClass).isSequence
    ) {
        val componentType = propertyTypeClass.java.componentType
        val declared = if (componentType != null && componentType.isPrimitive) {
            classRegistryBuilder.createTypeRef(componentType.kotlin, false)
        } else {
            typeArgumentRef(typeArgIndex)
        }
        val kind = overrideTypeKind ?: declared.typeKind
        require((kind == TypeKind.Primitive) == (declared.typeKind == TypeKind.Primitive)) {
            "Element kind $kind is incompatible with sequence element for property ${property.name}"
        }
        declared.copy(typeKind = kind)
    } else null

    private fun typeArgumentRef(index: Int): TypeRef<out Any> {
        val projection = property.returnType.arguments.getOrNull(index)
        val type = requireNotNull(projection?.type) { "Missing sequence type argument for ${property.name}" }
        require(projection.variance != KVariance.IN) { "Sequence property ${property.name} requires readable type arguments" }
        val klass = requireNotNull(type.classifier as? KClass<*>) {
            "Unsupported sequence element type $type for property ${property.name}"
        }
        return classRegistryBuilder.createTypeRef(klass, type.isMarkedNullable)
    }

}

fun <T : Any> ClassRegistryBuilder.createTypeRef(kClass: KClass<T>, isNullable: Boolean): TypeRef<T> {
    return idFor(kClass)?.let { TypeRef(it, isNullable, TypeKind.Primitive) } ?: classLayoutBuilder(kClass).let {
        TypeRef(it.id, isNullable, it.typeKind)
    }
}
