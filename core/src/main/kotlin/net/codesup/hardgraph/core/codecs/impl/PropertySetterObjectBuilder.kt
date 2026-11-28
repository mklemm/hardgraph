/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.codecs.PropertyObjectBuilder
import kotlin.reflect.KMutableProperty1
import kotlin.reflect.KProperty1
import kotlin.reflect.KVisibility

/**
 * Populates a single early instance through public Kotlin setters, allowing references back to it during decoding.
 *
 * A transient supplier selected by the stored layout populates the public setter on this same instance.
 * Declared defaults run before this builder assigns decoded properties. For example, given
 * `var quantity = 1` and a transient `var doubled = quantity * 2`, the initializer sets
 * `doubled` to 2. Restoring `quantity` to 5 does not rerun that initializer.
 * [ValueConstructorObjectBuilder] passes the restored `quantity` to the constructor,
 * so an omitted constructor parameter `doubled: Int = quantity * 2` evaluates to 10.
 *
 * @property instanceUnderConstruction Instance populated through Kotlin setters and returned by build.
 */
class PropertySetterObjectBuilder<T : Any>(override val instanceUnderConstruction: T) : PropertyObjectBuilder<T>() {
    override fun populate(property: KProperty1<in T, *>, value: Any?) {
        val setter = requireNotNull(property.publicSetter()) { "No writable setter for $property" }
        setter.call(instanceUnderConstruction, value)
    }

    override fun build(): T = instanceUnderConstruction
}

internal fun KProperty1<*, *>.publicSetter(): KMutableProperty1.Setter<*, *>? =
    (this as? KMutableProperty1<*, *>)?.setter?.takeIf {
        visibility == KVisibility.PUBLIC && it.visibility == KVisibility.PUBLIC && !isConst
    }
