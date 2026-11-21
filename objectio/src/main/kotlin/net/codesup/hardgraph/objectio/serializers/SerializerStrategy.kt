package net.codesup.hardgraph.objectio.serializers

import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
interface SerializerStrategy {
    fun <T : Any> factory(kClass: KClass<T>):SerializerFactory<T>
}
