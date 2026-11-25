package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.codecs.ClassValueCodec
import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.meta.ClassLayout

class DefaultClassValueCodecFactory<T : Any> : CodecFactory<T> {
    override fun createCodec(codecRegistryBuilder: CodecRegistryBuilder, classLayout: ClassLayout<T>): ClassValueCodec<T> =
        when {
            !classLayout.isSequence -> DefaultClassValueCodec(classLayout)
            Map::class.java.isAssignableFrom(classLayout.kClass.java) -> MapClassValueCodec(classLayout)
            else -> SequenceClassValueCodec(classLayout)
        }
}
