package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.Decoder
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.meta.Encoder

class OverrideCodecFactory<T : Any>(val delegateCodecFactory: CodecFactory<T>, val encoder: Encoder<T>?, val decoder: Decoder<T>?): CodecFactory<T> {
    override fun createCodec(
        codecContextBuilder: CodecContextBuilder,
        classLayout: ClassLayout<T>
    ): Codec<T> = withOverrides(delegateCodecFactory.createCodec(codecContextBuilder, classLayout))

    override fun <K : Any, V : Any> createMapCodec(
        codecContextBuilder: CodecContextBuilder,
        classLayout: ClassLayout<T>,
        keyLayout: ElementLayout<T, K>,
        valueLayout: ElementLayout<T, V>,
    ): Codec<T> =
        withOverrides(delegateCodecFactory.createMapCodec(codecContextBuilder, classLayout, keyLayout, valueLayout))

    override fun <E: Any> createSequenceCodec(
        codecContextBuilder: CodecContextBuilder,
        classLayout: ClassLayout<T>,
        elementLayout: ElementLayout<T, E>,
    ): Codec<T> =
        withOverrides(delegateCodecFactory.createSequenceCodec(codecContextBuilder, classLayout, elementLayout))

    private fun withOverrides(codec: Codec<T>): Codec<T> =
        if (encoder != null || decoder != null) OverrideCodec(codec, encoder, decoder) else codec
}
