/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import java.util.HexFormat

/** Immutable storage identity for one distributed transaction branch, including its global ID and qualifier. */
class PreparedBranchId private constructor(private val name: String) {
    /** Copies the XA identifier components into a canonical, content-comparable key. */
    constructor(formatId: Int, globalId: ByteArray, branchQualifier: ByteArray) : this(
        encode(formatId, globalId, branchQualifier)
    )

    /** Format identifier supplied by the coordinator. */
    val formatId: Int get() = name.substringBefore(':').toInt()
    /** Returns a fresh copy of the global transaction identifier. */
    val globalId: ByteArray get() = HexFormat.of().parseHex(name.substringAfter(':').substringBefore(':'))
    /** Returns a fresh copy of the branch qualifier. */
    val branchQualifier: ByteArray get() = HexFormat.of().parseHex(name.substringAfterLast(':'))

    override fun equals(other: Any?): Boolean = other is PreparedBranchId && name == other.name
    override fun hashCode(): Int = name.hashCode()
    override fun toString(): String = name

    companion object {
        private fun encode(formatId: Int, globalId: ByteArray, branch: ByteArray): String {
            require(globalId.size in 1..64 && branch.size <= 64) { "Invalid XA identifier length" }
            val hex = HexFormat.of()
            return "$formatId:${hex.formatHex(globalId)}:${hex.formatHex(branch)}"
        }

        /** Restores the canonical identifier written by [toString]. */
        fun parse(value: String): PreparedBranchId {
            val parts = value.split(':')
            require(parts.size == 3)
            val hex = HexFormat.of()
            return PreparedBranchId(parts[0].toInt(), hex.parseHex(parts[1]), hex.parseHex(parts[2]))
        }
    }
}
