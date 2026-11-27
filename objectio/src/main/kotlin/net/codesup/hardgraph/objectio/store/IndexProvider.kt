/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ProviderId
import kotlin.reflect.KClass
import kotlin.reflect.full.cast

/** Runtime binding for a deterministic index extractor and its canonical key encoding. */
internal class IndexProvider private constructor(
    val target: KClass<*>, val keyFormat: ProviderId,
    internal val extract: (ClassRegistry, VersionId, StoredObject, () -> Any) -> Set<IndexKey>,
) {
    internal companion object {
        fun <T : Any> typed(type: KClass<T>, format: ProviderId, keys: (T) -> Iterable<IndexKey>) =
            IndexProvider(type, format) { _, _, _, value -> keys(type.cast(value())).toSet() }

        fun binary(type: KClass<*>, format: ProviderId, keys: (BinaryIndexInput) -> Iterable<IndexKey>) =
            IndexProvider(type, format) { registry, id, row, _ ->
                val input = BinaryIndexInput(id, row.type, registry.descriptor(row.type.typeId),
                    java.util.List.copyOf(row.hardReferences), ByteBufferDataSource(row.bytes))
                keys(input).toSet()
            }
    }
}
