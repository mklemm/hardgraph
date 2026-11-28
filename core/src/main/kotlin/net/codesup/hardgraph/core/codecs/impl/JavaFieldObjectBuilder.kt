/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.codecs.BuilderValue
import net.codesup.hardgraph.core.codecs.ObjectBuilder
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import kotlin.reflect.KProperty1
import kotlin.reflect.jvm.javaField

/**
 * Populates a single early instance through Java backing fields, allowing references back to it during decoding.
 *
 * @property instanceUnderConstruction Instance populated through writable backing fields and returned by build.
 */
class JavaFieldObjectBuilder<T : Any>(override val instanceUnderConstruction: T) : ObjectBuilder<T> {
    override fun accept(value: BuilderValue<T>) {
        require(value is BuilderValue.Property<T, *>) { "JavaField builders require property values" }
        val property = value.layout.prop
        val field = requireNotNull(property.writableField()) { "No writable field for $property" }
        field.set(instanceUnderConstruction, value.decoded.value)
    }

    override fun build(): T = instanceUnderConstruction
}

internal fun KProperty1<*, *>.writableField(): Field? = javaField?.takeIf { field ->
    field.name == name && !field.isSynthetic && !Modifier.isStatic(field.modifiers) &&
        !Modifier.isFinal(field.modifiers) && field.trySetAccessible()
}
