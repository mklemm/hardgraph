package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.codecs.CodecContext

class PrimitiveElementCodec<P : Any, T : Any>(
    override val supportedElementLayout: ElementLayout<P, T>,
    private val codec: PrimitiveCodec<T>,
) : ElementCodec<P,T> {
    override fun decodeValue(context: CodecContext, source: DataSource): T? {
        return if (supportedElementLayout.typeRef.isNullable) codec.nullableReader(source) else codec.reader(source)
    }

    override fun encode(context: CodecContext, value: T?, sink: DataSink) {
        if (supportedElementLayout.typeRef.isNullable) {
            codec.nullableWriter(sink, value)
        } else {
            codec.writer(sink, requireNotNull(value))
        }
    }
}
