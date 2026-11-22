package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs.idFor
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.KVariance
import kotlin.reflect.jvm.jvmErasure


class PropertyLayoutBuilder<P : Any, T : Any> internal constructor(
    private val classRegistryBuilder: ClassRegistryBuilder,
    private val property: KProperty1<P, T?>,
) {
    /** Overrides the element's declared kind for this property. Null uses the declared kind. */
    var elementTypeKind: TypeKind? = null

    /** Overrides the property kind. Null uses the declared kind. */
    var typeKind: TypeKind? = null

    fun build(): PropertyLayout<P, T> {
        val returnType = property.returnType
        require(returnType.classifier is KClass<*>) { "Unsupported type $returnType for property ${property.name}" }
        val kClass = returnType.jvmErasure
        val declaredType = classRegistryBuilder.createTypeRef(kClass, returnType.isMarkedNullable)
        val propertyKind = typeKind ?: declaredType.typeKind
        require((propertyKind == TypeKind.Primitive) == (declaredType.typeKind == TypeKind.Primitive)) {
            "Property kind $propertyKind is incompatible with $returnType for ${property.name}"
        }
        val elementTypeRef = if (propertyKind != TypeKind.Primitive &&
            classRegistryBuilder.classLayoutBuilder(kClass).isSequence) {
            val component = kClass.java.componentType
            val declared = if (component != null && component.isPrimitive) {
                classRegistryBuilder.createTypeRef(component.kotlin, false)
            } else {
                val projection = returnType.arguments.singleOrNull()
                val elementType = requireNotNull(projection?.type) { "Sequence property ${property.name} requires an element type" }
                require(projection.variance != KVariance.IN) { "Sequence property ${property.name} requires a readable element type" }
                val elementClass = requireNotNull(elementType.classifier as? KClass<*>) {
                    "Unsupported sequence element type $elementType for property ${property.name}"
                }
                classRegistryBuilder.createTypeRef(elementClass, elementType.isMarkedNullable)
            }
            val kind = elementTypeKind ?: declared.typeKind
            require((kind == TypeKind.Primitive) == (declared.typeKind == TypeKind.Primitive)) {
                "Element kind $kind is incompatible with sequence element for property ${property.name}"
            }
            declared.copy(typeKind = kind)
        } else null
        require(elementTypeRef != null || elementTypeKind == null) {
            "Element kind can only be set for sequence property ${property.name}"
        }
        return PropertyLayout(property, TypeRef(declaredType.typeId, declaredType.isNullable, propertyKind), elementTypeRef)
    }
}

fun <T : Any> ClassRegistryBuilder.createTypeRef(kClass: KClass<T>, isNullable: Boolean): TypeRef<T> {
    return idFor(kClass)?.let { TypeRef(it, isNullable, TypeKind.Primitive) } ?: classLayoutBuilder(kClass).let {
        TypeRef(it.id, isNullable, it.typeKind)
    }
}
