package net.codesup.hardgraph.objectio.meta

import kotlin.reflect.KClass
import kotlin.reflect.KProperty1

class PropertyLayoutBuilder<P : Any, T : Any>(val classRegistryBuilder: ClassRegistryBuilder, val prop: KProperty1<P, T?>) {
    fun build(): PropertyLayout<P, T> {
        val returnType = prop.returnType
        val kClass = requireNotNull(returnType.classifier as? KClass<*>) {
            "Unsupported type $returnType for property ${prop.name}"
        }
        return PropertyLayout(prop, classRegistryBuilder.createTypeRef(kClass, returnType.isMarkedNullable))
    }
}
