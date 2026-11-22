package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ElementLayout
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.Codec
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.CodecContextBuilder
import java.util.*
import kotlin.reflect.KClass
import kotlin.reflect.full.cast
import java.lang.reflect.Array as JvmArray

internal class SequenceClassValueCodec<C : Any, E: Any>(
    override val supportedClassLayout: ClassLayout<C>,
    override val supportedElementLayout: ElementLayout<in C,E>,
    private val elementCodec: ElementCodec<in C,E>
) : Codec<C> {
    override fun deriveRuntimeTypeCodec(context: CodecContext, typeId: UUID): Codec<out C> {
        if (typeId == supportedClassLayout.id) return this
        val layout = context.classRegistry.runtimeLayoutFor(typeId, supportedClassLayout.kClass)
        /* Derived sequence and map codecs are transient and won't be cached, so no need to call the builder here */
        return SequenceClassValueCodec(layout, supportedElementLayout, elementCodec)
    }

    @Suppress("UNCHECKED_CAST")
    override fun encode(context: CodecContext, value: C, sink: DataSink) {
        val elements = when (value) {
            is Array<*> -> value.asList()
            is Collection<*> -> value
            is Iterable<*> -> value.toList()
            else -> {
                require(value.javaClass.isArray) { "Unsupported sequence type ${value::class.qualifiedName}" }
                List(JvmArray.getLength(value)) { JvmArray.get(value, it) }
            }
        }
        sink.writeSequence(elements) { element ->
            /* No need to call KClass.cast() here, since it will only throw a ClassCastException which will happen anyway later on */
            elementCodec.encode(context, element as E?, sink)
        }
    }

    override fun decode(context: CodecContext, id: UUID, source: DataSource): C = context.withLoadSession {
        val objectBuilder = supportedClassLayout.objectBuilderFactory.objectBuilder(supportedClassLayout, context, id)
        decodeProperties(context, source, objectBuilder)
        objectBuilder.build()
    }

    override fun <Child : C> decodeProperties(
        context: CodecContext,
        source: DataSource,
        objectBuilder: ObjectBuilder<Child>,
    ) {
        source.readSequence { elementCodec.decode(context, source, objectBuilder) }
    }
}

internal inline fun <E> DataSink.writeSequence(elements: Collection<E>, encode: (E) -> Unit) {
    putInt(elements.size)
    elements.forEach(encode)
}

internal inline fun DataSource.readSequence(decode: () -> Unit) {
    val length = getInt()
    require(length >= 0) { "Negative sequence size $length" }
    repeat(length) { decode() }
}
