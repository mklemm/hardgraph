/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.meta

/**
 * Stable application contract. Bump the version when a previous implementation is no longer compatible.
 *
 * @property name Nonblank stable provider name used in persisted metadata.
 * @property version Compatibility version of the provider contract. A breaking change requires a new version.
 */
data class ProviderId(val name: String, val version: UInt = 1u) {
    init { require(name.isNotBlank()) }
}
