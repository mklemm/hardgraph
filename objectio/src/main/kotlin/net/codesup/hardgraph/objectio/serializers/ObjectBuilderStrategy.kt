package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
interface ObjectBuilderStrategy {
    fun <T: Any> factory(kClass: KClass<T>): ObjectBuilderFactory<T>
}

