package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecContextBuilder
import net.codesup.hardgraph.objectio.codecs.CodecFactory

class DefaultClassValueCodecFactory<T:Any>(): CodecFactory<T> {
    override fun createCodec(
        codecContextBuilder: CodecContextBuilder,
        classLayout: ClassLayout<T>
    ): Codec<T> {
        val relevantNames = classLayout.objectBuilderFactory.resolveProperties().mapTo(mutableSetOf()) { it.name }
        val relevantLayouts = linkedMapOf<String, PropertyLayout<in T, *>>()
        classLayout.collectProperties(relevantNames, relevantLayouts)
        return DefaultClassValueCodec(classLayout, relevantLayouts.values.map { it.createCodec(codecContextBuilder) })
    }

    private fun ClassLayout<in T>.collectProperties(
        names: Set<String>,
        result: MutableMap<String, PropertyLayout<in T, *>>,
    ) {
        supertypes.forEach { it.collectProperties(names, result) }
        propertyLayouts.forEach { layout ->
            if (layout.prop.name in names) result[layout.prop.name] = layout
        }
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
