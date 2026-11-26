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

internal class MapClassValueCodec<C : Any>(layout: ClassLayout<C>) : ContentClassValueCodec<C>(layout) {
    override fun encodeContent(context: CodecContext, value: C, sink: DataSink, content: Content<CodecArgument<*>>) {
        require(value is Map<*, *>) { "Expected a map, got ${value::class.qualifiedName}" }
        val group = (content as Content.Repeat).item as Content.Group
        require(group.members.size == 2) { "Expected key and value slots" }
        val keyArgument = (group.members[0] as Content.Slot).type
        val valueArgument = (group.members[1] as Content.Slot).type
        val keyCodec = context.typeRefCodec(keyArgument)
        val valueCodec = context.typeRefCodec(valueArgument)
        sink.writeSequence(value.entries) { entry ->
            keyCodec.encodeChecked(context, keyArgument, entry.key, sink)
            valueCodec.encodeChecked(context, valueArgument, entry.value, sink)
        }
    }
}
