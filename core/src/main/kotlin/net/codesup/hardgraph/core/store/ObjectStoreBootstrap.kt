/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import net.codesup.hardgraph.core.meta.ClassRegistryBuilder
import java.nio.file.Path
import java.util.ServiceLoader

/** Opens typed object stores using byte-store providers on the application classpath. */
object ObjectStoreBootstrap {
    /**
     * Opens [path] with the first [ByteStoreFactory] visible to the thread context class loader.
     * Binds the stored schema and application registrations. Close the returned store to release the file.
     */
    @JvmStatic
    @JvmOverloads
    fun open(
        path: Path,
        publicationMode: SchemaPublicationMode = SchemaPublicationMode.Automatic,
        configure: ClassRegistryBuilder.() -> Unit = {},
    ): ObjectStore = open(path, emptyMap(), publicationMode, configure)

    /** Passes [options] to the discovered byte-store factory before applying the model registration DSL. */
    @JvmStatic
    @JvmOverloads
    fun open(
        path: Path,
        options: Map<String, String>,
        publicationMode: SchemaPublicationMode = SchemaPublicationMode.Automatic,
        configure: ClassRegistryBuilder.() -> Unit = {},
    ): ObjectStore {
        val factory = ServiceLoader.load(ByteStoreFactory::class.java).findFirst().orElseThrow {
            IllegalStateException("No ByteStoreFactory found. Add a Hardgraph byte-store provider such as the mvstore module to the runtime classpath.")
        }
        val bytes = factory.open(path, options)
        return bind(bytes, publicationMode, configure)
    }

    /** Opens the first discovered typed provider whose options type accepts [options]. */
    @JvmStatic
    @JvmOverloads
    fun open(
        path: Path,
        options: ByteStoreOptions,
        publicationMode: SchemaPublicationMode = SchemaPublicationMode.Automatic,
        configure: ClassRegistryBuilder.() -> Unit = {},
    ): ObjectStore {
        val factory = ServiceLoader.load(ByteStoreFactory::class.java).asSequence()
            .filterIsInstance<TypedByteStoreFactory<*>>()
            .firstOrNull { it.optionsType.isInstance(options) }
            ?: error("No ByteStoreFactory accepts ${options.javaClass.name}. Check the provider runtime classpath.")
        return bind(openTyped(factory, path, options), publicationMode, configure)
    }

    private fun <O : ByteStoreOptions> openTyped(factory: TypedByteStoreFactory<O>, path: Path, options: ByteStoreOptions) =
        factory.open(path, factory.optionsType.cast(options))

    private fun bind(bytes: ByteStore, publicationMode: SchemaPublicationMode, configure: ClassRegistryBuilder.() -> Unit): ObjectStore {
        try {
            return bytes.objectStore(publicationMode, configure)
        } catch (failure: Throwable) {
            try {
                bytes.close()
            } catch (cleanup: Throwable) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }
}
