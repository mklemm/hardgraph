/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

/** Selects the record namespace for application objects or the metadata describing their layouts. */
enum class StorePartition {
    Meta,
    Objects
}
