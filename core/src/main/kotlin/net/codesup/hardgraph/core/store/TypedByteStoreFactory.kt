/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import java.nio.file.Path

/** A discoverable byte-store provider with a provider-defined, strongly typed configuration. */
interface TypedByteStoreFactory<O : ByteStoreOptions> : ByteStoreFactory {
    /** Runtime type used by the bootstrap to select this provider and check the options before opening. */
    val optionsType: Class<O>

    /** Opens a byte store at [path] using the provider-specific [options]. The caller owns the returned store. */
    fun open(path: Path, options: O): ByteStore
}
