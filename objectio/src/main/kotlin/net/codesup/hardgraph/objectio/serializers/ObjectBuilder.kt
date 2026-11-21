package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.PropertyLayout

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
interface ObjectBuilder<P:Any> {
    /** Supplies a decoded property declared on the class or one of its supertypes. */
    fun <T:Any> propertyValue(propertyLayout: PropertyLayout<in P, T>, value: T?)
    fun build():P
}
