package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.Decoder
import net.codesup.hardgraph.objectio.meta.Encoder
import net.codesup.hardgraph.objectio.meta.ElementLayout
import java.util.UUID

class OverrideCodec<T : Any>(val delegateCodec: Serializer<T>, val encoder: Encoder<T>?, val decoder: Decoder<T>?) :
    Serializer<T> {
    override val supportedClassLayout: ClassLayout<T>
        get() = delegateCodec.supportedClassLayout

    override val supportedElementLayout: ElementLayout<T, *>?
        get() = delegateCodec.supportedElementLayout

    override fun deriveRuntimeTypeSerializer(context: SerializerContext, typeId: UUID): Serializer<out T> =
        if (typeId == supportedClassLayout.id) this else delegateCodec.deriveRuntimeTypeSerializer(context, typeId)

    override fun serialize(
        context: SerializerContext,
        value: T,
        sink: DataSink
    ) {
        if (encoder != null) {
            sink.encoder(context, value)
        } else {
            delegateCodec.serialize(context, value, sink)
        }
    }

    override fun deserialize(
        context: SerializerContext,
        id: UUID,
        source: DataSource
    ): T {
        return if (decoder != null) {
            source.decoder(context, id)
        } else {
            delegateCodec.deserialize(context, id, source)
        }
    }

    override fun <Child : T> deserializeProperties(
        context: SerializerContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>
    ) {
        delegateCodec.deserializeProperties(context, source, objectBuilder)
    }

}
