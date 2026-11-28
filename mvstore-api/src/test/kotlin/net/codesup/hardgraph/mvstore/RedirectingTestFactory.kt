/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import net.codesup.hardgraph.core.store.ByteStore
import net.codesup.hardgraph.core.store.ByteStoreFactory
import net.codesup.hardgraph.core.store.ByteStoreOptions
import net.codesup.hardgraph.core.store.TypedByteStoreFactory
import java.nio.file.Path
import java.util.ServiceLoader

/** Test provider that opens a backing file at the destination supplied in its own configuration. */
class RedirectingTestFactory : TypedByteStoreFactory<RedirectingTestFactory.Options> {
    data class Options(val destination: Path) : ByteStoreOptions

    override val optionsType = Options::class.java

    override fun open(path: Path, options: Options): ByteStore = open(options.destination)

    override fun open(path: Path): ByteStore =
        ServiceLoader.load(ByteStoreFactory::class.java).first { it !is RedirectingTestFactory }.open(path)
}
