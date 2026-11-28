/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api.codecs.impl

import net.codesup.hardgraph.api.store.VersionId
import net.codesup.hardgraph.api.DataSink
import net.codesup.hardgraph.api.DataSource
import net.codesup.hardgraph.api.codecs.CodecContext
import net.codesup.hardgraph.api.codecs.CodecArgument
import net.codesup.hardgraph.api.codecs.ValueCodec
import kotlin.reflect.KClass

/**
 * Pairs a scalar type’s fixed ID with its binary read and write operations, including the
 * nullable representation.
 *
 * @property typeId Fixed layout revision identifying this built-in wire type.
 * @property type Kotlin class corresponding to the primitive wire type.
 * @property writer Writes a present primitive value to a sink.
 * @property nullableWriter Writes the presence marker and the primitive value when present.
 * @property reader Reads a present primitive value from a source.
 * @property nullableReader Reads the presence marker and returns null for an absent value.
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
