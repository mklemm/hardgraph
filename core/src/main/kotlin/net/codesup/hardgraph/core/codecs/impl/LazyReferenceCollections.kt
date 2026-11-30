/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs.impl

import net.codesup.hardgraph.core.meta.TypeRef

internal interface LazyReferenceCollection {
    val declaredType: TypeRef<*>
    val runtimeType: TypeRef<*>
}

/** The stored length and position are available independently of target materialization. */
internal class LazyReferenceList(
    val slots: List<DeferredReference<*>?>,
    override val declaredType: TypeRef<*>,
    override val runtimeType: TypeRef<*>,
) : AbstractList<Any?>(), RandomAccess, LazyReferenceCollection {
    override val size: Int get() = slots.size
    override fun get(index: Int): Any? = slots[index]?.get()
}

/** Preserve set equality and duplicate elimination, which can require reading the targets. */
internal class LazyReferenceSet(private val elements: LazyReferenceList) :
    AbstractSet<Any?>(), LazyReferenceCollection by elements {
    private var resolved: Set<Any?>? = null
    private fun values(): Set<Any?> = resolved ?: elements.toSet().also { resolved = it }
    override val size: Int get() = values().size
    override fun iterator(): Iterator<Any?> = values().iterator()
    fun unresolvedSlots(): List<DeferredReference<*>?>? = elements.slots.takeIf { resolved == null }
}
