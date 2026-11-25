package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassLayout

class SimpleCodecAdapterFactory<T : Any>(val simpleCodec: SimpleCodecRegistry.SimpleCodec<T>) : CodecFactory<T> {
    override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<T>): ClassValueCodec<T> =
        SimpleCodecAdapter(simpleCodec, classLayout)
}
