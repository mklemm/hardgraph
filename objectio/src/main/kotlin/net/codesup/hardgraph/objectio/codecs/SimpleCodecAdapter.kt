package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import java.util.UUID

class SimpleCodecAdapter<T : Any>(
    val simpleCodec: SimpleCodecRegistry.SimpleCodec<T>,
    override val supportedClassLayout: ClassLayout<T>,
) : ClassValueCodec<T> {
    override fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>>) {
        simpleCodec.put(sink, value)
    }

    override fun decode(context: CodecContext, id: UUID, source: DataSource, arguments: List<CodecArgument<*>>): T =
        simpleCodec.get(source)
}
