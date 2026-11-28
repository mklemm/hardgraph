/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import java.nio.file.Path

/** Service provider for opening file-backed byte stores. Register implementations with [java.util.ServiceLoader]. */
interface ByteStoreFactory {
    /** Opens or creates the store at [path]. The caller owns the returned store. */
    fun open(path: Path): ByteStore

    /** Opens with provider-defined options. Providers that only implement the path overload accept an empty map. */
    fun open(path: Path, options: Map<String, String>): ByteStore {
        require(options.isEmpty()) { "Unsupported byte-store options: ${options.keys}" }
        return open(path)
    }
}
