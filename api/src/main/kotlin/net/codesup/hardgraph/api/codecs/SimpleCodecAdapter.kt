/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api.codecs

import net.codesup.hardgraph.api.store.VersionId
import net.codesup.hardgraph.api.DataSink
import net.codesup.hardgraph.api.DataSource
import net.codesup.hardgraph.api.meta.ClassLayout

/**
 * Exposes a registered scalar reader and writer as a codec bound to a class layout.
 *
 * @property simpleCodec Scalar reader and writer used for the payload.
 * @property supportedClassLayout Layout binding that exposes the scalar codec as a class codec.
 */
class SimpleCodecAdapter<T : Any>(
    val simpleCodec: SimpleCodecRegistry.SimpleCodec<T>,
    override val supportedClassLayout: ClassLayout<T>,
) : ClassValueCodec<T> {
    override fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>>) {
        simpleCodec.put(sink, value)
    }

    override fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>>): T =
        simpleCodec.get(source)
}
