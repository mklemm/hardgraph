/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.codecs.PropertyObjectBuilder
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import kotlin.reflect.KProperty1
import kotlin.reflect.jvm.javaField

/**
 * Populates a single early instance through Java backing fields, allowing references back to it during decoding.
 *
 * A transient supplier selected by the stored layout populates the backing field on this same instance.
 * Declared defaults run before this builder assigns decoded properties. For example, given
 * `var quantity = 1` and a transient `var doubled = quantity * 2`, the initializer sets
 * `doubled` to 2. Restoring `quantity` to 5 does not rerun that initializer.
 * [ValueConstructorObjectBuilder] passes the restored `quantity` to the constructor,
 * so an omitted constructor parameter `doubled: Int = quantity * 2` evaluates to 10.
 *
 * @property instanceUnderConstruction Instance populated through writable backing fields and returned by build.
 */
class JavaFieldObjectBuilder<T : Any>(override val instanceUnderConstruction: T) : PropertyObjectBuilder<T>() {
    override fun populate(property: KProperty1<in T, *>, value: Any?) {
        val field = requireNotNull(property.writableField()) { "No writable field for $property" }
        field.set(instanceUnderConstruction, value)
    }

    override fun build(): T = instanceUnderConstruction
}

internal fun KProperty1<*, *>.writableField(): Field? = javaField?.takeIf { field ->
    field.name == name && !field.isSynthetic && !Modifier.isStatic(field.modifiers) &&
        !Modifier.isFinal(field.modifiers) && field.trySetAccessible()
}
