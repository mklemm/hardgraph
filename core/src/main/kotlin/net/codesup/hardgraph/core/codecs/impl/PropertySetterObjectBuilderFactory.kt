/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import kotlin.reflect.KClass
import kotlin.reflect.KProperty1
import kotlin.reflect.full.createInstance
import kotlin.reflect.full.memberProperties
import net.codesup.hardgraph.core.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.core.meta.ClassLayout

/**
 * Selects properties with public getters and setters and constructs each record using a no-argument or all-optional constructor.
 *
 * @param kClass Class to instantiate and inspect for publicly writable properties.
 */
class PropertySetterObjectBuilderFactory<T : Any>(private val kClass: KClass<T>) : ObjectBuilderFactory<T> {
    override val providerId get() = PropertySetterObjectBuilderStrategy.providerId

    override fun resolveProperties(): Set<KProperty1<T, *>> =
        kClass.memberProperties.filterTo(linkedSetOf()) { it.publicSetter() != null }

    override fun validateReadBinding(classLayout: ClassLayout<T>, properties: List<KProperty1<T, *>>) {
        for (property in properties) require(property.publicSetter() != null) {
            "Missing writable setter for ${kClass.java.name}.${property.name} on layout ${classLayout.id}"
        }
    }

    override fun objectBuilder(classLayout: ClassLayout<T>) = PropertySetterObjectBuilder(kClass.createInstance())
}
