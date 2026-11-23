package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecRegistryBuilder
import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout

class DefaultClassValueCodecFactory<T : Any>() : CodecFactory<T> {
    override fun createCodec(
        codecRegistryBuilder: CodecRegistryBuilder,
        classLayout: ClassLayout<T>
    ): Codec<T> {
        return DefaultClassValueCodec(
            classLayout,
            classLayout.propertyLayouts.map { it.createCodec(codecRegistryBuilder) })
    }


    override fun <K : Any, V : Any> createMapCodec(
        codecRegistryBuilder: CodecRegistryBuilder,
        classLayout: ClassLayout<T>,
        keyLayout: ElementLayout<T, K>,
        valueLayout: ElementLayout<T, V>,
    ): Codec<T> = MapClassValueCodec(
        classLayout,
        keyLayout.createCodec(codecRegistryBuilder),
        valueLayout.createCodec(codecRegistryBuilder),
    )

    override fun <E : Any> createSequenceCodec(
        codecRegistryBuilder: CodecRegistryBuilder,
        classLayout: ClassLayout<T>,
        elementLayout: ElementLayout<T, E>
    ): Codec<T> {
        val elementCodec = elementLayout.createCodec(codecRegistryBuilder)
        return SequenceClassValueCodec(classLayout, elementLayout, elementCodec)
    }

}
