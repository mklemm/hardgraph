package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.codecs.ObjectBuilderFactory
import net.codesup.hardgraph.objectio.codecs.ObjectBuilderStrategy
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class ValueConstructorObjectBuilderStrategy : ObjectBuilderStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T> =
        SingletonObjectBuilderFactory.forClass(kClass) ?: ValueConstructorObjectBuilderFactory(kClass)

}
