/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.meta.LayoutComponent
import net.codesup.hardgraph.core.meta.ClassLayout
import kotlin.reflect.KProperty1

/** Selects the properties used for construction and creates a builder for each decoded instance. */
interface ObjectBuilderFactory<T: Any> : LayoutComponent {
    /**
     * Creates a builder for decoding an instance of [classLayout]. Each decode must have independent
     * construction state.
     */
    fun objectBuilder(classLayout: ClassLayout<T>): ObjectBuilder<T>
    /** Check the actual JVM properties that will receive decoded values, in stored field order. */
    fun validateReadBinding(classLayout: ClassLayout<T>, properties: List<KProperty1<T, *>>) {}

    /** Reads the value corresponding to the storage member selected by this factory. */
    fun readProperty(instance: T, property: KProperty1<T, *>): Any? = property.get(instance)

    /** Selects persistent properties, including inherited members needed for construction. */
    fun resolveProperties(): Set<KProperty1<T, *>>
}
