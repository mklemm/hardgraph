/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.TypeRefLayout
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.inlineObjectId
import kotlin.reflect.KFunction
import kotlin.reflect.KParameter

/**
 * Collects decoded properties by constructor parameter and invokes the primary constructor,
 * allowing omitted optional parameters to use their defaults.
 */
class ValueConstructorObjectBuilder<P : Any>(
    val classLayout: ClassLayout<P>,
    val id: VersionId,
    val constructor: KFunction<P>
) : ObjectBuilder<P> {
    private val propertyValues = mutableMapOf<KParameter, Any?>()

    override fun <T:Any> propertyValue(propertyLayout: PropertyLayout<in P, T>, value: T?) {
        val parameter = requireNotNull(constructor.parameters.find { it.name == propertyLayout.prop.name }) {
            "No constructor parameter for property ${propertyLayout.prop.name} on ${classLayout.kClass.qualifiedName}"
        }
        propertyValues[parameter] = value
    }

    override fun <T : Any> elementValue(
        propertyLayout: TypeRefLayout<in P, T>,
        element: T?
    ) {
        error("Non-collection objects cannot be built with elements")
    }

    override fun build(): P {
        val result = constructor.callBy(propertyValues)
        if (id != inlineObjectId) classLayout.identityManager.assignId(result, id)
        return result
    }

}
