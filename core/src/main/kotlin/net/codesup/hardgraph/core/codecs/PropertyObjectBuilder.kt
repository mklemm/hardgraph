/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.meta.PropertyLayout
import net.codesup.hardgraph.core.meta.persistent.TransientDefault
import kotlin.reflect.KProperty1
import kotlin.reflect.jvm.jvmErasure

/** Populates named properties from either decoded slots or per-instance transient defaults. */
abstract class PropertyObjectBuilder<P : Any> : ObjectBuilder<P> {
    final override fun accept(value: BuilderValue<P>) {
        require(value is BuilderValue.Property<P, *>) { "Expected a property value" }
        populate(value.layout.prop, value.decoded.value)
    }

    final override fun acceptTransient(property: PropertyLayout<in P, *>) {
        val value = when (requireNotNull(property.transientDefault)) {
            TransientDefault.Declared -> return
            TransientDefault.Null -> null
            TransientDefault.Supplied -> requireNotNull(property.defaultSupplier).invoke()
        }
        val type = property.prop.returnType
        require(if (value == null) type.isMarkedNullable || property.declaredType.isNullable else type.jvmErasure.isInstance(value)) {
            "Incompatible transient default for ${property.prop}"
        }
        populate(property.prop, value)
    }

    /** Supplies a value to a constructor parameter, setter or field of the object being reconstructed. */
    protected abstract fun populate(property: KProperty1<in P, *>, value: Any?)
}
