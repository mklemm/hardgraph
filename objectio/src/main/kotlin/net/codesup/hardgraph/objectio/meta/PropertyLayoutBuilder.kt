package net.codesup.hardgraph.objectio.meta

import net.codesup.hardgraph.objectio.serializers.def.PrimitiveCodecs.idFor
import java.lang.annotation.ElementType
import kotlin.reflect.KClass
import kotlin.reflect.KProperty1


internal class PropertyLayoutBuilder<P : Any, T : Any>(
    private val classRegistryBuilder: ClassRegistryBuilder,
    private val property: KProperty1<P, T?>,
    var elementType: KClass<*>? = null,
    var elementIsNullable: Boolean = false,
){
    fun build(): PropertyLayout<P, T> {
        val returnType = property.returnType
        val kClass = requireNotNull(returnType.classifier as? KClass<T>) {
            "Unsupported type $returnType for property ${property.name}"
        }
        return PropertyLayout(property, classRegistryBuilder.createTypeRef(kClass, returnType.isMarkedNullable), elementType?.let {
            classRegistryBuilder.createTypeRef(it,  elementIsNullable)
        })
    }

}

fun <T: Any> ClassRegistryBuilder.createTypeRef(kClass: KClass<T>, isNullable: Boolean): TypeRef<T> {
    return idFor(kClass)?.let { pid -> TypeRef(pid, isNullable, TypeKind.Primitive)  } ?: getClassBuilder(kClass).let { cb ->
        TypeRef(cb.id, isNullable, cb.typeKind)
    }
}
