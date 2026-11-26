/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.Decoder
import net.codesup.hardgraph.objectio.meta.Encoder

/**
 * Uses a supplied encoder or decoder for a class payload and delegates each unspecified
 * direction to the underlying codec.
 */
class OverrideCodec<T : Any>(
    val delegateCodec: ClassValueCodec<T>,
    val encoder: Encoder<T>?,
    val decoder: Decoder<T>?,
    override val supportedClassLayout: ClassLayout<T> = delegateCodec.supportedClassLayout,
) : ClassValueCodec<T> by delegateCodec {
    override fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>>) {
        if (encoder == null) delegateCodec.encode(context, value, sink, arguments) else sink.encoder(context, value)
    }

    override fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>>): T =
        if (decoder == null) delegateCodec.decode(context, id, source, arguments) else source.decoder(context, id)
}
