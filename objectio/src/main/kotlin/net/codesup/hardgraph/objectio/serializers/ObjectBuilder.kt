package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.PropertyLayout

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
interface ObjectBuilder<P:Any> {
    fun <T:Any> propertyValue(propertyLayout: PropertyLayout<P,T>, value: T)
    fun build():P
}
