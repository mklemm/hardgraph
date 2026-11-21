package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.meta.SequencePropertyLayout

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
interface ObjectBuilder<P:Any> {
    /** Supplies a decoded property declared on the class or one of its supertypes. */
    fun <T:Any> propertyValue(propertyLayout: PropertyLayout<in P, T>, value: T?)
    fun sequenceValue(propertyLayout: SequencePropertyLayout<in P>, elements: List<Any?>) {
        error("This builder does not accept synthetic sequence properties")
    }

    fun build():P
}
