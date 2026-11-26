/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.meta.persistent

import java.util.UUID
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.ClassRegistryBuilder
import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.ByteStoreSession
import net.codesup.hardgraph.objectio.store.StorePartition

val fixedClassRegistryMetaId = UUID.nameUUIDFromBytes("hardgraph.registry-metadata.v1".encodeToByteArray())!!


/** The registry record must be readable before application codecs or layout IDs are known. */
internal class RegistryMetadata(val byteStore: ByteStore) {
    fun load(): StoredClassRegistry =
        byteStore.session(StorePartition.Meta).use { session ->
            val context = context(session)
            context.readCache.withScope {
                StoredClassRegistry(context.findAll(StoredClassLayout::class).map { it.second })
            }
        }

    companion object {
        private val bootstrapRegistry = ClassRegistry.build(ClassRegistryBuilder::metaConfig)
        private val bootstrapCodecs = bootstrapRegistry.createCodecs()

        fun context(session: ByteStoreSession, cacheSessionReads: Boolean = false): CodecContext =
            CodecContext(bootstrapRegistry, bootstrapCodecs, session, StorePartition.Meta, cacheSessionReads)
    }
}
