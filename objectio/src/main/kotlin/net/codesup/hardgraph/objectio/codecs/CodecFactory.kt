package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
interface CodecFactory<T:Any> {
    fun createCodec(
        codecRegistryBuilder: CodecRegistryBuilder,
        classLayout: ClassLayout<T>
    ): Codec<T>
    fun <K : Any, V : Any> createMapCodec(
        codecRegistryBuilder: CodecRegistryBuilder,
        classLayout: ClassLayout<T>,
        keyLayout: ElementLayout<T, K>,
        valueLayout: ElementLayout<T, V>,
    ): Codec<T> = error("Codec factory for ${classLayout.kClass.qualifiedName} does not support maps")

    /** Creates a codec bound to one property's synthetic contents layout. */
    fun <E: Any> createSequenceCodec(
        codecRegistryBuilder: CodecRegistryBuilder,
        classLayout: ClassLayout<T>,
        elementLayout: ElementLayout<T, E>
    ): Codec<T>
}
