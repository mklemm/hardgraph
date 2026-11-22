package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
interface CodecFactory<T:Any> {
    fun createCodec(
        codecContextBuilder: CodecContextBuilder,
        classLayout: ClassLayout<T>
    ): Codec<T>
    /** Creates a codec bound to one property's synthetic contents layout. */
    fun <E: Any> createSequenceCodec(
        codecContextBuilder: CodecContextBuilder,
        classLayout: ClassLayout<T>,
        elementLayout: ElementLayout<T, E>
    ): Codec<T>
}
