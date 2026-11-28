/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.DataSink
import net.codesup.hardgraph.core.DataSource
import kotlin.reflect.KClass

/** Inline objects have no stored object ID. */
val inlineObjectId = VersionId.bootstrap(java.util.UUID(0, 0))

/**
 * Reads and writes the payload of a value of [valueClass]. The context supplies storage access
 * for nested references, and the arguments supply codecs for generic slots.
 */
interface Codec<T : Any> {
    /** Runtime class accepted by the encoder and produced by the decoder. */
    val valueClass: KClass<T>

    /** Writes one [value] to [sink] using the supplied generic [arguments]. Nested graph writes use [context]. */
    fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>> = emptyList())
    /**
     * Reads one value from [source] with the supplied generic [arguments]. For a stored record, [id]
     * identifies its exact revision.
     */
    fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>> = emptyList()): T
}
