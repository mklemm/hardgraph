/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core

/** A session that runs a block of object operations under its transaction owner's completion rules. */
interface ScopedSession : SessionAccess {
    /**
     * Returns the result of [block] on success. An escaping exception aborts the local transaction
     * or marks the enclosing managed transaction rollback-only.
     */
    operator fun <T> invoke(block: SessionAccess.() -> T): T
}
