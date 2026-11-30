/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.DataSink
import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.codecs.DecodedValue
import net.codesup.hardgraph.core.meta.isReferenceKind
import kotlin.reflect.full.cast
import net.codesup.hardgraph.core.codecs.CodecContext
import net.codesup.hardgraph.core.codecs.CodecArgument
import net.codesup.hardgraph.core.meta.persistent.Content
import net.codesup.hardgraph.core.meta.ClassLayout
import java.util.concurrent.ConcurrentHashMap
import java.lang.reflect.Array as JvmArray

internal class SequenceClassValueCodec<C : Any>(layout: ClassLayout<C>) : ContentClassValueCodec<C>(layout) {
    fun <T : Any> decodeLazyElements(
        context: CodecContext,
        declared: CodecArgument<T>,
        runtime: CodecArgument<*>,
        source: DataSource,
    ): DecodedValue<T>? {
        val set = declared.codec.valueClass == Set::class
        if (!set && declared.codec.valueClass != List::class) return null
        val element = ((bind(context, runtime.arguments) as? Content.Repeat)?.item as? Content.Slot)?.type
            ?: return null
        if (!element.type.typeKind.isReferenceKind()) return null
        val codec = context.typeRefCodec(element)
        val slots = buildList { source.readSequence { add(codec.decodeDeferred(context, element, source)) } }
        val list = LazyReferenceList(slots, declared.type, runtime.type)
        return DecodedValue(declared, declared.codec.valueClass.cast(if (set) LazyReferenceSet(list) else list))
    }

    override fun encodeContent(context: CodecContext, value: C, sink: DataSink, content: Content<CodecArgument<*>>) =
        encodeSequence(context, value, sink, content)

    fun encodeLazyCollection(context: CodecContext, value: LazyReferenceCollection, sink: DataSink,
                             arguments: List<CodecArgument<*>>) =
        encodeSequence(context, value, sink, bind(context, arguments))

    private fun encodeSequence(context: CodecContext, value: Any, sink: DataSink, content: Content<CodecArgument<*>>) {
        val elementArgument = ((content as Content.Repeat).item as Content.Slot).type
        if (valueClass == ConcurrentHashMap.KeySetView::class && value is ConcurrentHashMap.KeySetView<*, *>) {
            require(value.mappedValue == true) { "A concurrent key set requires true as its mapped value" }
        }
        val elementCodec = context.typeRefCodec(elementArgument)
        val slots = when (value) {
            is LazyReferenceList -> value.slots
            is LazyReferenceSet -> value.unresolvedSlots()
            else -> null
        }
        if (slots != null) {
            sink.writeSequence(slots) { slot ->
                if (slot == null || !elementCodec.writeDeferred(context, elementArgument, slot, sink)) {
                    elementCodec.encodeChecked(context, elementArgument, slot?.get(), sink)
                }
            }
            return
        }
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
