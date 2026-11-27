/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.timebill.model

/** Immutable binary column with content equality, including digests and signed documents. */
class BinaryValue(bytes: ByteArray) {
    private val content = bytes.copyOf()
    fun bytes() = content.copyOf()
    override fun equals(other: Any?) = other is BinaryValue && content.contentEquals(other.content)
    override fun hashCode() = content.contentHashCode()
}
