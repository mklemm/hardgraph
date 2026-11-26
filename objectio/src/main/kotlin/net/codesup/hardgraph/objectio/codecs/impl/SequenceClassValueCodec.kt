/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.CodecArgument
import net.codesup.hardgraph.objectio.meta.persistent.Content
import net.codesup.hardgraph.objectio.meta.ClassLayout
import java.util.concurrent.ConcurrentHashMap
import java.lang.reflect.Array as JvmArray

internal class SequenceClassValueCodec<C : Any>(layout: ClassLayout<C>) : ContentClassValueCodec<C>(layout) {
    override fun encodeContent(context: CodecContext, value: C, sink: DataSink, content: Content<CodecArgument<*>>) {
        val elementArgument = ((content as Content.Repeat).item as Content.Slot).type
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

    override fun validateArguments(arguments: List<CodecArgument<*>>) {
        if (valueClass == ConcurrentHashMap.KeySetView::class) {
            require(arguments.size == 2 && arguments[1].codec.valueClass == Boolean::class) {
                "A concurrent key set requires a key delegate and Boolean backing values"
            }
        }
    }
}
