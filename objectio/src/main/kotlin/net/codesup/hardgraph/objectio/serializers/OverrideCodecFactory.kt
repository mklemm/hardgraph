package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.Decoder
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.meta.Encoder

class OverrideCodecFactory<T : Any>(val delegateCodecFactory: SerializerFactory<T>, val encoder: Encoder<T>?, val decoder: Decoder<T>?): SerializerFactory<T> {
    override fun createSerializer(
        serializerContextBuilder: SerializerContextBuilder,
        classLayout: ClassLayout<T>
    ): Serializer<T> = withOverrides(delegateCodecFactory.createSerializer(serializerContextBuilder, classLayout))

    override fun <E: Any> createSequenceSerializer(
        serializerContextBuilder: SerializerContextBuilder,
        classLayout: ClassLayout<T>,
        elementLayout: ElementLayout<T, E>,
    ): Serializer<T> =
        withOverrides(delegateCodecFactory.createSequenceSerializer(serializerContextBuilder, classLayout, elementLayout))

    private fun withOverrides(serializer: Serializer<T>): Serializer<T> =
        if (encoder != null || decoder != null) OverrideCodec(serializer, encoder, decoder) else serializer
}
