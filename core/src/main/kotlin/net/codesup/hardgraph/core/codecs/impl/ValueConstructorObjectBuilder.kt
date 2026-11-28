/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.meta.ClassLayout
import net.codesup.hardgraph.core.codecs.BuilderValue
import net.codesup.hardgraph.core.codecs.ObjectBuilder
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
) : ObjectBuilder<P> {
    private val propertyValues = mutableMapOf<KParameter, Any?>()

    override fun accept(value: BuilderValue<P>) {
        require(value is BuilderValue.Property<P, *>) { "Constructor builders require properties" }
        val name = value.layout.prop.name
        val parameter = requireNotNull(constructor.parameters.find { it.name == name }) {
            "No constructor parameter for property $name on ${classLayout.kClass.qualifiedName}"
        }
        propertyValues[parameter] = value.decoded.value
    }

    override fun build(): P = constructor.callBy(propertyValues)

}
