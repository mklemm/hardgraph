package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.Decoder
import net.codesup.hardgraph.objectio.meta.Encoder
import net.codesup.hardgraph.objectio.meta.ElementLayout
import java.util.UUID

class SimpleCodecAdapter<T : Any>(val simpleCodec: SimpleCodecRegistry.SimpleCodec<T>, override val supportedClassLayout: ClassLayout<T>, override val supportedElementLayout: ElementLayout<T,*>?) :
    Codec<T> {

    override fun deriveRuntimeTypeCodec(context: CodecContext, typeId: UUID): Codec<out T> =
        if (typeId == supportedClassLayout.id) this else context.getRuntimeCodec(typeId, supportedClassLayout.kClass)

    override fun encode(
        context: CodecContext,
        value: T,
        sink: DataSink
    ) {
        simpleCodec.put(sink, value)
    }

    override fun decode(
        context: CodecContext,
        id: UUID,
        source: DataSource
    ): T {
        return simpleCodec.get(source)
    }

    override fun <Child : T> decodeProperties(
        context: CodecContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>
    ) {
        error("Simple codecs do not support property serialization")
    }

}
