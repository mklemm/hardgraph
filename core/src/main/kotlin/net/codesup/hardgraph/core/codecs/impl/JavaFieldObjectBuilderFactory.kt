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
 * Selects writable instance fields and constructs each record using a no-argument or all-optional constructor.
 *
 * @param kClass Class to instantiate and inspect for writable backing fields.
 */
class JavaFieldObjectBuilderFactory<T : Any>(private val kClass: KClass<T>) : ObjectBuilderFactory<T> {
    override val providerId get() = JavaFieldObjectBuilderStrategy.providerId

    override fun resolveProperties(): Set<KProperty1<T, *>> =
        kClass.memberProperties.filterTo(linkedSetOf()) { it.writableField() != null }

    override fun validateReadBinding(classLayout: ClassLayout<T>, properties: List<KProperty1<T, *>>) {
        for (property in properties) require(property.writableField() != null) {
            "Missing writable field for ${kClass.java.name}.${property.name} on layout ${classLayout.id}"
        }
    }

    override fun readProperty(instance: T, property: KProperty1<T, *>): Any? =
        requireNotNull(property.writableField()) { "No writable field for $property" }.get(instance)

    override fun objectBuilder(classLayout: ClassLayout<T>) = JavaFieldObjectBuilder(kClass.createInstance())
}
