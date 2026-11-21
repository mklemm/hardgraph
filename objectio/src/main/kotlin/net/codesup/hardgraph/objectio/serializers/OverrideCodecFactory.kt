package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.Decoder
import net.codesup.hardgraph.objectio.meta.Encoder

class OverrideCodecFactory<T : Any>(val delegateCodecFactory: SerializerFactory<T>, val encoder: Encoder<T>?, val decoder: Decoder<T>?): SerializerFactory<T> {
    override fun createSerializer(
        serializerContextBuilder: SerializerContextBuilder,
        classLayout: ClassLayout<T>
    ): Serializer<T> {
        return if(encoder != null || decoder != null) {
            OverrideCodec(
                delegateCodecFactory.createSerializer(serializerContextBuilder, classLayout),
                encoder,
                decoder
            )
        } else {
            delegateCodecFactory.createSerializer(serializerContextBuilder, classLayout)
        }
    }

}
