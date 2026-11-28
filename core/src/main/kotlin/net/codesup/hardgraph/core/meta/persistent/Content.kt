/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta.persistent

import net.codesup.hardgraph.core.DataSource
import net.codesup.hardgraph.core.codecs.impl.readSequence

/** Ordered payload structure. Each Repeat has its own count prefix, including when nested. */
sealed interface Content<out S : Any> {
    /**
     * @property type Type descriptor or resolved binding for this leaf.
     */
    data class Slot<S : Any>(val type: S) : Content<S>
    /**
     * @property members Child descriptors in wire order. A group preserves their boundary within the enclosing payload.
     */
    data class Group<S : Any>(val members: List<Content<S>>) : Content<S>
    /**
     * @property item Descriptor applied once to each occurrence following the repeat count.
     */
    data class Repeat<S : Any>(val item: Content<S>) : Content<S>
}

internal fun <S : Any, T : Any> Content<S>.mapSlots(transform: (S) -> T): Content<T> = when (this) {
    is Content.Slot -> Content.Slot(transform(type))
    is Content.Group -> Content.Group(java.util.List.copyOf(members.map { it.mapSlots(transform) }))
    is Content.Repeat -> Content.Repeat(item.mapSlots(transform))
}

internal fun <S : Any> Content<S>.slots(): List<S> = when (this) {
    is Content.Slot -> listOf(type)
    is Content.Group -> members.flatMap { it.slots() }
    is Content.Repeat -> item.slots()
}

internal fun <S : Any, V> Content<S>.read(
    source: DataSource, slot: (S) -> V, group: (List<V>) -> V, repeated: (List<V>) -> V,
): V = when (this) {
    is Content.Slot -> slot(type)
    is Content.Group -> group(members.map { it.read(source, slot, group, repeated) })
    is Content.Repeat -> repeated(buildList { source.readSequence { add(item.read(source, slot, group, repeated)) } })
}
