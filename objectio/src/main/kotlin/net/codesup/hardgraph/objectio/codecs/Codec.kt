/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import kotlin.reflect.KClass

/** Inline objects have no stored object ID. */
val inlineObjectId = VersionId.bootstrap(java.util.UUID(0, 0))

/**
 * Reads and writes the payload of a value of [valueClass]. The context supplies storage access
 * for nested references, and the arguments supply codecs for generic slots.
 */
interface Codec<T : Any> {
    val valueClass: KClass<T>

    fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>> = emptyList())
    fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>> = emptyList()): T
}
