package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.CodecContext

interface ElementCodec<P: Any, T : Any> {
    val supportedElementLayout: ElementLayout<P, T>
    fun encode(context: CodecContext, value: T?, sink: DataSink)
    fun decodeValue(context: CodecContext, source: DataSource): T?
    fun <Child : P> decode(context: CodecContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        objectBuilder.elementValue(supportedElementLayout, decodeValue(context, source))
    }
}
