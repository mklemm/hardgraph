package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.Decoder
import net.codesup.hardgraph.objectio.meta.Encoder
import java.util.UUID

class OverrideCodec<T : Any>(
    val delegateCodec: ClassValueCodec<T>,
    val encoder: Encoder<T>?,
    val decoder: Decoder<T>?,
) : ClassValueCodec<T> by delegateCodec {
    override fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>>) {
        if (encoder == null) delegateCodec.encode(context, value, sink, arguments) else sink.encoder(context, value)
    }

    override fun decode(context: CodecContext, id: UUID, source: DataSource, arguments: List<CodecArgument<*>>): T =
        if (decoder == null) delegateCodec.decode(context, id, source, arguments) else source.decoder(context, id)
}
