/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.meta.ClassLayout
import net.codesup.hardgraph.core.meta.ClassRegistry

/**
 * Prebuilds configured codecs and materializes additional read codecs on demand.
 *
 * @property classRegistry Runtime bindings from which this builder constructs layout-specific codecs.
 */
class CodecRegistryBuilder internal constructor(val classRegistry: ClassRegistry) {
    private val entries = mutableMapOf<VersionId, ClassValueCodec<*>>()
    private val constructing = mutableSetOf<VersionId>()
    private var initialized = false

    /**
     * Returns the cached codec for [layout] or constructs it through the layout's factory. Recursive
     * construction of the same codec fails.
     */
    @Synchronized
    fun <T : Any> getOrCreateCodec(layout: ClassLayout<T>): ClassValueCodec<T> {
        entries.findCodec(layout)?.let { return it }
        check(!initialized || classRegistry.isDeferredLayout(layout)) { "No registered layout for ${layout.id}" }
        check(constructing.add(layout.id)) { "Recursive codec construction for ${layout.id}" }
        try {
            val codec = layout.createCodec(this)
            require(codec.supportedClassLayout.id == layout.id && codec.valueClass == layout.kClass) {
                "Codec factory returned a codec for a different layout than ${layout.id}"
            }
            entries[layout.id] = codec
            return codec
        } finally {
            constructing.remove(layout.id)
        }
    }

    internal fun build(): CodecRegistry {
        classRegistry.layoutsForCodecs().forEach { getOrCreateCodec(it) }
        initialized = true
        return CodecRegistry(entries.toMap(), this)
    }
}
