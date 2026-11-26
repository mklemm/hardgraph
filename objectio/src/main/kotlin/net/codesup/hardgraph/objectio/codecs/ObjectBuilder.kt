/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.TypeRefLayout
import net.codesup.hardgraph.objectio.meta.PropertyLayout

/**
 * Receives decoded fields or container contents and constructs the object once those values are
 * available.
 *
 * @author Mirko Klemm 2026-11-21
 *
 */
interface ObjectBuilder<P:Any> {
    /** Supplies a decoded property declared on the class or one of its supertypes. */
    fun <T:Any> propertyValue(propertyLayout: PropertyLayout<in P, T>, value: T?)
    fun <T: Any> elementValue(propertyLayout: TypeRefLayout<in P, T>, element: T?)

    fun mapEntry(key: Any?, value: Any?) {
        error("This builder does not accept map entries")
    }

    fun build():P
}
