package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.Decoder
import net.codesup.hardgraph.objectio.meta.Encoder
import net.codesup.hardgraph.objectio.meta.ElementLayout
import java.util.UUID

class OverrideCodec<T : Any>(val delegateCodec: Codec<T>, val encoder: Encoder<T>?, val decoder: Decoder<T>?) :
    Codec<T> {
    override val supportedClassLayout: ClassLayout<T>
        get() = delegateCodec.supportedClassLayout

    override val supportedElementLayout: ElementLayout<T, *>?
        get() = delegateCodec.supportedElementLayout

    override fun deriveRuntimeTypeCodec(context: CodecContext, typeId: UUID): Codec<out T> =
        if (typeId == supportedClassLayout.id) this else delegateCodec.deriveRuntimeTypeCodec(context, typeId)

    override fun encode(
        context: CodecContext,
        value: T,
        sink: DataSink
    ) {
        if (encoder != null) {
            sink.encoder(context, value)
        } else {
            delegateCodec.encode(context, value, sink)
        }
    }

    override fun decode(
        context: CodecContext,
        id: UUID,
        source: DataSource
    ): T {
        return if (decoder != null) {
            source.decoder(context, id)
        } else {
            delegateCodec.decode(context, id, source)
        }
    }

    override fun <Child : T> decodeProperties(
        context: CodecContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>
    ) {
        delegateCodec.decodeProperties(context, source, objectBuilder)
    }

}
