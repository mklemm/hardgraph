package net.codesup.hardgraph.objectio.codecs

import kotlin.reflect.KClass

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
interface CodecStrategy {
    fun <T : Any> factory(kClass: KClass<T>):CodecFactory<T>
}
