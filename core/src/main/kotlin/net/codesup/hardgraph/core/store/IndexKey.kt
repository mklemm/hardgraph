/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

/** Immutable canonical bytes of an equality key. The index definition identifies the encoding. */
class IndexKey private constructor(private val value: ByteArray) {
    /** Returns a copy of the canonical bytes used for index equality. */
    fun toByteArray(): ByteArray = value.copyOf()
    override fun equals(other: Any?) = other is IndexKey && value.contentEquals(other.value)
    override fun hashCode() = value.contentHashCode()

    companion object {
        /** Creates a key from a defensive copy of [value]. */
        fun bytes(value: ByteArray) = IndexKey(value.copyOf())
        /** Creates an equality key from the UTF-8 encoding of [value]. */
        fun text(value: String) = IndexKey(value.encodeToByteArray(throwOnInvalidSequence = true))
    }
}
