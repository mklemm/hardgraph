/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta

/** Stable application contract. Bump the version when a previous implementation is no longer compatible. */
data class ProviderId(val name: String, val version: UInt = 1u) {
    init { require(name.isNotBlank()) }
}
