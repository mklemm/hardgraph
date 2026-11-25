package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.Decoder
import net.codesup.hardgraph.objectio.meta.Encoder

class OverrideCodecFactory<T : Any>(
    val delegateCodecFactory: CodecFactory<T>,
    val encoder: Encoder<T>?,
    val decoder: Decoder<T>?,
) : CodecFactory<T> {
    override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<T>): ClassValueCodec<T> {
        val codec = delegateCodecFactory.createCodec(codecRegistryBuilder, classLayout)
        return if (encoder != null || decoder != null) OverrideCodec(codec, encoder, decoder) else codec
    }
}
