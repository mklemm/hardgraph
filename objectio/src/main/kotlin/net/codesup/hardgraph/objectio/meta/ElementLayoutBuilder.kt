package net.codesup.hardgraph.objectio.meta

import kotlin.reflect.KClass

internal class ElementLayoutBuilder<P : Any, T : Any>(
    private val classRegistryBuilder: ClassRegistryBuilder,
    private val elementClass: KClass<T>,
    private var isNullable: Boolean
) {

    fun build(): ElementLayout<P,T> =
        ElementLayout(
            classRegistryBuilder.createTypeRef(elementClass, isNullable)
        )
}
