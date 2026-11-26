/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs.impl

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.CodecArgument
import net.codesup.hardgraph.objectio.codecs.ValueCodec
import kotlin.reflect.KClass

/**
 * Pairs a scalar type’s fixed ID with its binary read and write operations, including the
 * nullable representation.
 */
class PrimitiveCodec<T : Any> internal constructor(
    val typeId: VersionId,
    val type: KClass<T>,
    val writer: DataSink.(T) -> DataSink,
    val nullableWriter: DataSink.(T?) -> DataSink,
    val reader: DataSource.() -> T,
    val nullableReader: DataSource.() -> T?,
) : ValueCodec<T> {
    override val valueClass: KClass<T> get() = type
    override fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>>) {
        sink.writer(value)
    }
    override fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>>): T =
        source.reader()
}
