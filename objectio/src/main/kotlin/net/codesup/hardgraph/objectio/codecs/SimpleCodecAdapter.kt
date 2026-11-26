/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.ClassLayout

/** Exposes a registered scalar reader and writer as a codec bound to a class layout. */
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
