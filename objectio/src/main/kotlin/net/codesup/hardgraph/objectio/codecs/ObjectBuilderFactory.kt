/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.LayoutComponent
import net.codesup.hardgraph.objectio.meta.ClassLayout
import kotlin.reflect.KProperty1

/** Selects the properties used for construction and creates a builder for each decoded instance. */
interface ObjectBuilderFactory<T: Any> : LayoutComponent {
    fun objectBuilder(classLayout: ClassLayout<T>): ObjectBuilder<T>
    /** Check the actual JVM properties that will receive decoded values, in stored field order. */
    fun validateReadBinding(classLayout: ClassLayout<T>, properties: List<KProperty1<T, *>>) {}

    /** Selects persistent properties, including inherited members needed for construction. */
    fun resolveProperties(): Set<KProperty1<T, *>>
}
