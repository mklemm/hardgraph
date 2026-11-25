package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.ClassValueCodec
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.CodecArgument
import net.codesup.hardgraph.objectio.meta.ClassLayout
import java.util.UUID

internal class MapClassValueCodec<C : Any>(override val supportedClassLayout: ClassLayout<C>) : ClassValueCodec<C> {
    override fun encode(context: CodecContext, value: C, sink: DataSink, arguments: List<CodecArgument<*>>) {
        require(value is Map<*, *>) { "Expected a map, got ${value::class.qualifiedName}" }
        require(arguments.size == 2) { "A map requires key and value delegates" }
        val (keyArgument, valueArgument) = arguments
        val keyCodec = context.typeRefCodec(keyArgument)
        val valueCodec = context.typeRefCodec(valueArgument)
        sink.writeSequence(value.entries) { entry ->
            keyCodec.encodeChecked(context, keyArgument, entry.key, sink)
            valueCodec.encodeChecked(context, valueArgument, entry.value, sink)
        }
    }

    override fun decode(context: CodecContext, id: UUID, source: DataSource, arguments: List<CodecArgument<*>>): C =
        context.withLoadTracker {
            val builder = supportedClassLayout.objectBuilderFactory.objectBuilder(supportedClassLayout, context, id)
            decodeProperties(context, source, builder, arguments)
            builder.build()
        }

    override fun <Child : C> decodeProperties(
        context: CodecContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>,
        arguments: List<CodecArgument<*>>,
    ) {
        require(arguments.size == 2) { "A map requires key and value delegates" }
        val (keyArgument, valueArgument) = arguments
        if (objectBuilder is InlineSequenceObjectBuilder<*>) {
            objectBuilder.setMapKeyClass(keyArgument.codec.valueClass)
        }
        val keyCodec = context.typeRefCodec(keyArgument)
        val valueCodec = context.typeRefCodec(valueArgument)
        source.readSequence { objectBuilder.mapEntry(keyCodec.decode(context, keyArgument, source), valueCodec.decode(context, valueArgument, source)) }
    }
}
