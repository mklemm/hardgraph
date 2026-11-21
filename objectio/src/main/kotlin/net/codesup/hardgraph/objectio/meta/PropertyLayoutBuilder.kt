package net.codesup.hardgraph.objectio.meta

import kotlin.reflect.KProperty1

internal class PropertyLayoutBuilder<P : Any, T : Any>(
    private val classRegistryBuilder: ClassRegistryBuilder,
    private val property: KProperty1<P, T?>,
) {
    fun build(): PropertyLayout<P, T> =
        PropertyLayout(
            property,
            TypeRef.fromProperty(property, classRegistryBuilder),
            SequencePropertyLayout.fromType(property.returnType, classRegistryBuilder),
        )
}
