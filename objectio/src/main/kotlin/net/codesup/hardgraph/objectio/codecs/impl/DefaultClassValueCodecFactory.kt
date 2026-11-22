package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecContextBuilder
import net.codesup.hardgraph.objectio.codecs.CodecFactory

class DefaultClassValueCodecFactory<T:Any>(): CodecFactory<T> {
    override fun createCodec(
        codecContextBuilder: CodecContextBuilder,
        classLayout: ClassLayout<T>
    ): Codec<T> {
        val supertypeCodecs = classLayout.supertypes.map { codecContextBuilder.getOrCreateCodec(it) }
        val propertyCodecs = classLayout.propertyLayouts.map { it.createCodec(codecContextBuilder) }
        return DefaultClassValueCodec(classLayout, supertypeCodecs, propertyCodecs)
    }

    override fun <E: Any> createSequenceCodec(
           codecContextBuilder: CodecContextBuilder,
           classLayout: ClassLayout<T>,
           elementLayout: ElementLayout<T, E>
       ): Codec<T> {
        val elementCodec = elementLayout.createCodec(codecContextBuilder)
        val elementType = elementLayout.typeRef
        val elementClass = if (elementType.typeKind == TypeKind.Primitive) {
            PrimitiveCodecs.codecFor(elementType).type
        } else {
            codecContextBuilder.classRegistry.layoutFor(elementType).kClass
        }
        return SequenceClassValueCodec(classLayout, elementLayout, elementCodec, elementClass, codecContextBuilder)
    }
}
