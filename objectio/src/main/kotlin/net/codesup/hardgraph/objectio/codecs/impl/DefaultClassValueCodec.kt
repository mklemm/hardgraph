package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.ClassValueCodec
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.CodecArgument
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.PropertyLayout
import java.util.UUID
import kotlin.reflect.jvm.jvmErasure

class DefaultClassValueCodec<T : Any>(override val supportedClassLayout: ClassLayout<T>) : ClassValueCodec<T> {
    override fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>>) {
        for (property in supportedClassLayout.propertyLayouts) {
            encodeProperty(context, property, value, sink, arguments)
        }
    }

    override fun decode(context: CodecContext, id: UUID, source: DataSource, arguments: List<CodecArgument<*>>): T =
        context.withLoadTracker {
            val builder = supportedClassLayout.objectBuilderFactory.objectBuilder(supportedClassLayout, context, id)
            decodeProperties(context, source, builder, arguments)
            builder.build()
        }

    override fun <Child : T> decodeProperties(
        context: CodecContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>,
        arguments: List<CodecArgument<*>>,
    ) {
        for (property in supportedClassLayout.propertyLayouts) {
            decodeProperty(context, property, source, objectBuilder, arguments)
        }
    }

    private fun <V : Any> encodeProperty(
        context: CodecContext, property: PropertyLayout<T, V>, value: T, sink: DataSink, arguments: List<CodecArgument<*>>,
    ) {
        val argument = property.typeLayout.bind(context, arguments, property.prop.returnType.jvmErasure)
        context.typeRefCodec(argument).encode(context, argument, property.prop.get(value), sink)
    }

    private fun <Child : T, V : Any> decodeProperty(
        context: CodecContext, property: PropertyLayout<T, V>, source: DataSource, builder: ObjectBuilder<Child>,
        arguments: List<CodecArgument<*>>,
    ) {
        val argument = property.typeLayout.bind(context, arguments, property.prop.returnType.jvmErasure)
        builder.propertyValue(property, context.typeRefCodec(argument).decode(context, argument, source))
    }
}
