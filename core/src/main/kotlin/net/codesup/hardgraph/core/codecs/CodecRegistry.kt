/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.meta.ClassLayout

/**
 * Looks up codecs by exact layout revision and obtains codecs for deferred historical bindings
 * when a reader needs them.
 */
class CodecRegistry internal constructor(
    private val entries: Map<VersionId, ClassValueCodec<*>>,
    private val builder: CodecRegistryBuilder,
) {
    /**
     * Returns the codec for this exact [layout], creating a deferred historical codec on demand, or null if
     * unavailable.
     */
    fun <T : Any> find(layout: ClassLayout<T>): ClassValueCodec<T>? = entries.findCodec(layout)
        ?: if (builder.classRegistry.isDeferredLayout(layout)) builder.getOrCreateCodec(layout) else null

    internal fun <T : Any> requireCodec(layout: ClassLayout<T>): ClassValueCodec<T> =
        checkNotNull(find(layout)) { "No prebuilt codec for layout ${layout.id} (${layout.kClass.qualifiedName})" }
}

internal fun <T : Any> Map<VersionId, ClassValueCodec<*>>.findCodec(layout: ClassLayout<T>): ClassValueCodec<T>? {
    val codec = this[layout.id] ?: return null
    require(codec.supportedClassLayout.kClass == layout.kClass) {
        "Codec for type ID ${layout.id} does not match ${layout.kClass.qualifiedName}"
    }
    @Suppress("UNCHECKED_CAST")
    return codec as ClassValueCodec<T>
}
