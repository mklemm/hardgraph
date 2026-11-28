/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.meta.ClassLayout
import net.codesup.hardgraph.core.codecs.PropertyObjectBuilder
import kotlin.reflect.KProperty1
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter

/**
 * Collects decoded properties by constructor parameter and invokes the primary constructor,
 * allowing omitted optional parameters to use their defaults.
 *
 * @property classLayout Runtime layout whose properties bind to constructor parameters.
 * @property constructor Constructor invoked with decoded values matched by property name.
 */
class ValueConstructorObjectBuilder<P : Any>(
    val classLayout: ClassLayout<P>,
    val constructor: KFunction<P>
) : PropertyObjectBuilder<P>() {
    private val propertyValues = mutableMapOf<KParameter, Any?>()

    override fun populate(property: KProperty1<in P, *>, value: Any?) {
        val name = property.name
        val parameter = requireNotNull(constructor.parameters.find { it.name == name }) {
            "No constructor parameter for property $name on ${classLayout.kClass.qualifiedName}"
        }
        propertyValues[parameter] = value
    }

    override fun build(): P = constructor.callBy(propertyValues)

}
