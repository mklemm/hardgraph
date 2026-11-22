package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecContextBuilder
import net.codesup.hardgraph.objectio.codecs.CodecFactory
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout

class DefaultClassValueCodecFactory<T : Any>() : CodecFactory<T> {
    override fun createCodec(
        codecContextBuilder: CodecContextBuilder,
        classLayout: ClassLayout<T>
    ): Codec<T> {
        return DefaultClassValueCodec(
            classLayout,
            classLayout.propertyLayouts.map { it.createCodec(codecContextBuilder) })
    }


    override fun <K : Any, V : Any> createMapCodec(
        codecContextBuilder: CodecContextBuilder,
        classLayout: ClassLayout<T>,
        keyLayout: ElementLayout<T, K>,
        valueLayout: ElementLayout<T, V>,
    ): Codec<T> = MapClassValueCodec(
        classLayout,
        keyLayout.createCodec(codecContextBuilder),
        valueLayout.createCodec(codecContextBuilder),
    )

    override fun <E : Any> createSequenceCodec(
        codecContextBuilder: CodecContextBuilder,
        classLayout: ClassLayout<T>,
        elementLayout: ElementLayout<T, E>
    ): Codec<T> {
        val elementCodec = elementLayout.createCodec(codecContextBuilder)
        return SequenceClassValueCodec(classLayout, elementLayout, elementCodec)
    }

}
