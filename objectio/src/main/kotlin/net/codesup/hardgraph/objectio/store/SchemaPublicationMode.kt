/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

/** Controls whether a data transaction may publish layouts first encountered during encoding. */
enum class SchemaPublicationMode {
    Automatic,
    Explicit,
}
