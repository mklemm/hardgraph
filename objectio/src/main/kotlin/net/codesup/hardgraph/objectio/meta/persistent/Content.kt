/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta.persistent

import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.codecs.impl.readSequence

/** Ordered payload structure. Each Repeat has its own count prefix, including when nested. */
sealed interface Content<out S : Any> {
    data class Slot<S : Any>(val type: S) : Content<S>
    data class Group<S : Any>(val members: List<Content<S>>) : Content<S>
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
