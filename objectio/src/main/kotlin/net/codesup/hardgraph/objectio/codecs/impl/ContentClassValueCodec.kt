/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.InvalidRecordLengthException
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.ClassValueCodec
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.BuilderValue
import net.codesup.hardgraph.objectio.codecs.BuilderInput
import net.codesup.hardgraph.objectio.codecs.ObjectBuilder
import net.codesup.hardgraph.objectio.codecs.CodecArgument
import net.codesup.hardgraph.objectio.codecs.DecodedContent
import net.codesup.hardgraph.objectio.meta.persistent.Content
import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.meta.persistent.mapSlots
import net.codesup.hardgraph.objectio.meta.persistent.read
import net.codesup.hardgraph.objectio.meta.ClassLayout

/**
 * Decodes the layout's content tree, delivering each outer occurrence to the builder.
 * Subclasses write the same bound structure from their domain values.
 */
abstract class ContentClassValueCodec<C : Any>(
    final override val supportedClassLayout: ClassLayout<C>,
) : ClassValueCodec<C> {
    private val root = (supportedClassLayout.payloadEncoding as PayloadEncoding.Content).root

    protected open fun validateArguments(arguments: List<CodecArgument<*>>) {}

    private fun bind(context: CodecContext, arguments: List<CodecArgument<*>>): Content<CodecArgument<*>> {
        validateArguments(arguments)
        return root.mapSlots { context.bindArgument(it, arguments) }
    }

    final override fun encode(context: CodecContext, value: C, sink: DataSink, arguments: List<CodecArgument<*>>) =
        encodeContent(context, value, sink, bind(context, arguments))

    protected abstract fun encodeContent(context: CodecContext, value: C, sink: DataSink, content: Content<CodecArgument<*>>)

    final override fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>>): C =
        context.readCache.withScope {
            val bound = bind(context, arguments)
            val builder = supportedClassLayout.objectBuilderFactory.objectBuilder(supportedClassLayout)
            context.beginObject(id, builder, BuilderInput(arguments, bound))
            decodeContent(context, source, builder, bound)
            builder.build()
        }

    final override fun <Child : C> decodeInto(
        context: CodecContext, source: DataSource, objectBuilder: ObjectBuilder<Child>, arguments: List<CodecArgument<*>>,
    ) = decodeContent(context, source, objectBuilder, bind(context, arguments))

    private fun <Child : C> decodeContent(
        context: CodecContext, source: DataSource, builder: ObjectBuilder<Child>, bound: Content<CodecArgument<*>>,
    ) {
        val readers = bound.mapSlots { argument ->
            val codec = context.typeRefCodec(argument)
            fun readSlot(): DecodedContent = codec.decodeSlot(context, argument, source)
            ::readSlot
        }
        fun emit(item: Content<() -> DecodedContent>) {
            val decoded = item.read(source, { it() }, DecodedContent::Group, DecodedContent::Repeated)
            builder.accept(BuilderValue.Embedded(decoded))
        }
        if (readers is Content.Repeat) source.readSequence { emit(readers.item) } else emit(readers)
    }
}

internal inline fun <E> DataSink.writeSequence(elements: Collection<E>, encode: (E) -> Unit) {
    putInt(elements.size)
    elements.forEach(encode)
}

internal inline fun DataSource.readSequence(decode: () -> Unit) {
    val length = getInt()
    if (length < 0) throw InvalidRecordLengthException("Negative sequence size $length")
    repeat(length) { decode() }
}
