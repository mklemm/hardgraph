package net.codesup.hardgraph.objectio.serializers.def

import net.codesup.hardgraph.objectio.serializers.SerializerFactory
import net.codesup.hardgraph.objectio.serializers.SerializerStrategy
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class DefaultClassValueSerializerStrategy: SerializerStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): SerializerFactory<T> {
        return DefaultClassValueSerializerFactory()
    }
}
