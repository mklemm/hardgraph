package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.codecs.CodecStrategy
import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class DefaultClassValueCodecStrategy: CodecStrategy {
    override fun <T : Any> factory(kClass: KClass<T>): CodecFactory<T> {
        return DefaultClassValueCodecFactory()
    }
}
