/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.api.meta.persistent

import java.util.UUID
import net.codesup.hardgraph.api.store.VersionId
import net.codesup.hardgraph.api.codecs.CodecContext
import net.codesup.hardgraph.api.meta.ClassRegistry
import net.codesup.hardgraph.api.meta.ClassRegistryBuilder
import net.codesup.hardgraph.api.store.ByteStoreSession
import net.codesup.hardgraph.api.store.StorePartition

/** Stable layout history ID for the metadata records that describe class layouts. */
val fixedClassRegistryMetaId = UUID.nameUUIDFromBytes("hardgraph.registry-metadata.v1".encodeToByteArray())!!
/** Bootstrap layout revision used to encode and decode class layout metadata records. */
val fixedClassRegistryVersionId = VersionId.bootstrap(fixedClassRegistryMetaId)

/** The registry record must be readable before application codecs or layout IDs are known. */
internal class RegistryMetadata(private val session: ByteStoreSession) {
    fun load(): StoredClassRegistry {
        val context = context(session)
        return context.readCache.withScope {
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
