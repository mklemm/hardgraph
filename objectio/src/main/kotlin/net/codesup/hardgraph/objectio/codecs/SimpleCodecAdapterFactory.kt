package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout

class SimpleCodecAdapterFactory<T : Any>(val simpleCodec: SimpleCodecRegistry.SimpleCodec<T>): CodecFactory<T> {
    override fun createCodec(
        codecRegistryBuilder: CodecRegistryBuilder,
        classLayout: ClassLayout<T>
    ): Codec<T> {
        return SimpleCodecAdapter(simpleCodec, classLayout, null)
    }

    override fun <E: Any> createSequenceCodec(
        codecRegistryBuilder: CodecRegistryBuilder,
        classLayout: ClassLayout<T>,
        elementLayout: ElementLayout<T, E>,
    ): Codec<T> {
        error("Simple codecs do not support sequence serialization")
    }

}
