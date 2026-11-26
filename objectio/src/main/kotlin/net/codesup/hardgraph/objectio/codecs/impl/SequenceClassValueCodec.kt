/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.ClassValueCodec
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.CodecArgument
import net.codesup.hardgraph.objectio.meta.persistent.toTypeRef
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.TypeRefLayout
import java.util.concurrent.ConcurrentHashMap
import java.lang.reflect.Array as JvmArray

internal class SequenceClassValueCodec<C : Any>(override val supportedClassLayout: ClassLayout<C>) : ClassValueCodec<C> {
    override fun encode(context: CodecContext, value: C, sink: DataSink, arguments: List<CodecArgument<*>>) {
        val elementArgument = elementArgument(context, arguments)
        if (valueClass == ConcurrentHashMap.KeySetView::class && value is ConcurrentHashMap.KeySetView<*, *>) {
            require(value.mappedValue == true) { "A concurrent key set requires true as its mapped value" }
        }
        val elementCodec = context.typeRefCodec(elementArgument)
        val elements = when (value) {
            is Array<*> -> value.asList()
            is Collection<*> -> value
            is Iterable<*> -> value.toList()
            else -> {
                require(value.javaClass.isArray) { "Unsupported sequence type ${value::class.qualifiedName}" }
                List(JvmArray.getLength(value)) { JvmArray.get(value, it) }
            }
        }
        sink.writeSequence(elements) { elementCodec.encodeChecked(context, elementArgument, it, sink) }
    }

    override fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>>): C =
        context.readCache.withScope {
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
        val elementArgument = elementArgument(context, arguments)
        if (objectBuilder is InlineSequenceObjectBuilder<*>) {
            objectBuilder.setElementClass(elementArgument.codec.valueClass)
        }
        decodeElements(context, source, objectBuilder, elementArgument)
    }

    private fun elementArgument(context: CodecContext, arguments: List<CodecArgument<*>>): CodecArgument<*> {
        if (valueClass == ConcurrentHashMap.KeySetView::class) {
            require(arguments.size == 2 && arguments[1].codec.valueClass == Boolean::class) {
                "A concurrent key set requires a key delegate and Boolean backing values"
            }
        }
        val encoding = supportedClassLayout.payloadEncoding as PayloadEncoding.Sequence
        return context.bindArgument(encoding.element.toTypeRef<Any>(), arguments)
    }

    private fun <Child : C, E : Any> decodeElements(
        context: CodecContext, source: DataSource, builder: ObjectBuilder<Child>, elementArgument: CodecArgument<E>,
    ) {
        val elementCodec = context.typeRefCodec(elementArgument)
        val elementLayout = TypeRefLayout<C, E>(elementArgument.type)
        source.readSequence { builder.elementValue(elementLayout, elementCodec.decode(context, elementArgument, source)) }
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
