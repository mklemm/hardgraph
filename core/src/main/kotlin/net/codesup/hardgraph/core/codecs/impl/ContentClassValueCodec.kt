/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.DataSink
import net.codesup.hardgraph.core.InvalidRecordLengthException
import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.codecs.ClassValueCodec
import net.codesup.hardgraph.core.codecs.CodecContext
import net.codesup.hardgraph.core.codecs.BuilderValue
import net.codesup.hardgraph.core.codecs.BuilderInput
import net.codesup.hardgraph.core.codecs.ObjectBuilder
import net.codesup.hardgraph.core.codecs.CodecArgument
import net.codesup.hardgraph.core.codecs.DecodedContent
import net.codesup.hardgraph.core.meta.persistent.Content
import net.codesup.hardgraph.core.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.core.meta.persistent.mapSlots
import net.codesup.hardgraph.core.meta.persistent.read
import net.codesup.hardgraph.core.meta.ClassLayout

/**
 * Decodes the layout's content tree, delivering each outer occurrence to the builder.
 * Subclasses write the same bound structure from their domain values.
 *
 * @property supportedClassLayout Layout whose content descriptor supplies the slot bindings and nesting.
 */
abstract class ContentClassValueCodec<C : Any>(
    final override val supportedClassLayout: ClassLayout<C>,
) : ClassValueCodec<C> {
    private val root = (supportedClassLayout.payloadEncoding as PayloadEncoding.Content).root

    /** Checks the enclosing class's generic [arguments] before binding content slots for either encoding or decoding. */
    protected open fun validateArguments(arguments: List<CodecArgument<*>>) {}

    internal fun bind(context: CodecContext, arguments: List<CodecArgument<*>>): Content<CodecArgument<*>> {
        validateArguments(arguments)
        return root.mapSlots { context.bindArgument(it, arguments) }
    }

    final override fun encode(context: CodecContext, value: C, sink: DataSink, arguments: List<CodecArgument<*>>) =
        encodeContent(context, value, sink, bind(context, arguments))

    /** Writes [value] using the bound [content] tree. Emit its groups in order and prefix each repeat with its count. */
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
