/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.DataSink
import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.meta.ClassLayout
import net.codesup.hardgraph.core.meta.Decoder
import net.codesup.hardgraph.core.meta.Encoder

/**
 * Uses a supplied encoder or decoder for a class payload and delegates each unspecified
 * direction to the underlying codec.
 *
 * @property delegateCodec Codec used for each direction without an override.
 * @property encoder Custom payload writer, or null to use the delegate.
 * @property decoder Custom payload reader, or null to use the delegate.
 * @property supportedClassLayout Layout advertised to callers, which can carry the overriding wire format.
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
