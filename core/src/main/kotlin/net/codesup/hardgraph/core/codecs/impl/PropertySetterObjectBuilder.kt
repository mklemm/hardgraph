/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.codecs.BuilderValue
import net.codesup.hardgraph.core.codecs.ObjectBuilder
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KProperty1
import kotlin.reflect.KVisibility

/**
 * Populates a single early instance through public Kotlin setters, allowing references back to it during decoding.
 *
 * @property instanceUnderConstruction Instance populated through Kotlin setters and returned by build.
 */
class PropertySetterObjectBuilder<T : Any>(override val instanceUnderConstruction: T) : ObjectBuilder<T> {
    override fun accept(value: BuilderValue<T>) {
        require(value is BuilderValue.Property<T, *>) { "PropertySetter builders require property values" }
        val property = value.layout.prop
        val setter = requireNotNull(property.publicSetter()) { "No writable setter for $property" }
        setter.call(instanceUnderConstruction, value.decoded.value)
    }

    override fun build(): T = instanceUnderConstruction
}

internal fun KProperty1<*, *>.publicSetter(): KMutableProperty1.Setter<*, *>? =
    (this as? KMutableProperty1<*, *>)?.setter?.takeIf {
        visibility == KVisibility.PUBLIC && it.visibility == KVisibility.PUBLIC && !isConst
    }
