package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.meta.ClassLayout
import java.util.UUID

class DefaultClassValueCodec<T:Any>(
    override val supportedClassLayout: ClassLayout<T>,
    val supertypeCodecs: List<Codec<in T>>,
    val propertyCodecs: List<PropertyCodec<T>>):
    Codec<T> {

    override fun encode(context: CodecContext, value: T, sink: DataSink) {
        supertypeCodecs.forEach { it.encode(context, value, sink) }
        propertyCodecs.forEach { it.encode(context, value, sink) }
    }

    override fun decode(
        context: CodecContext,
        id: UUID,
        source: DataSource,
    ): T = context.withLoadSession {
        val builder = supportedClassLayout.objectBuilderFactory.objectBuilder(supportedClassLayout, context, id)
        decodeProperties(context, source, builder)
        builder.build()
    }

    override fun <Child : T> decodeProperties(context: CodecContext, source: DataSource, objectBuilder: ObjectBuilder<Child>) {
        supertypeCodecs.forEach { it.decodeProperties(context, source, objectBuilder) }
        propertyCodecs.forEach { it.decode(context, source, objectBuilder) }
    }

}
