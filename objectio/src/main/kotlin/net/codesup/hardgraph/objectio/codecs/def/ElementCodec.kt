package net.codesup.hardgraph.objectio.codecs.def

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.CodecContext

interface ElementCodec<P: Any, T : Any> {
    fun encode(context: CodecContext, value: T?, sink: DataSink)
    fun <Child : P> decode(context: CodecContext, source: DataSource, objectBuilder: ObjectBuilder<Child>)
}
