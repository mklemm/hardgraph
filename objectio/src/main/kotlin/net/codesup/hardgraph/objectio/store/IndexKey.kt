/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

/** Immutable canonical bytes of an equality key. The index definition identifies the encoding. */
class IndexKey private constructor(private val value: ByteArray) {
    fun toByteArray(): ByteArray = value.copyOf()
    override fun equals(other: Any?) = other is IndexKey && value.contentEquals(other.value)
    override fun hashCode() = value.contentHashCode()

    companion object {
        fun bytes(value: ByteArray) = IndexKey(value.copyOf())
        fun text(value: String) = IndexKey(value.encodeToByteArray(throwOnInvalidSequence = true))
    }
}
