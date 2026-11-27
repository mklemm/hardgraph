/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.meta.persistent.RegistryMetadata
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.CodecRegistry
import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry

/**
 * Opens typed sessions over a byte store and can explicitly publish the registered model before
 * any domain objects are written.
 */
class ObjectStore internal constructor(
    val byteStore: ByteStore,
    val classRegistry: ClassRegistry,
    val codecRegistry: CodecRegistry,
    private val modelLayouts: List<ClassLayout<*>> = classRegistry.classes,
) {
    /** Collects revisions unreachable through hard references from pinned objects. Call outside any open session. */
    fun collectGarbage(): Long = byteStore.collectGarbage()

    /** Commits the explicitly registered write layouts and their dependencies in one transaction. */
    fun publishSchema() {
        session().use { session ->
            modelLayouts.forEach(session.codecContext::storeClassLayout)
            session.commit()
        }
    }

    /** Selects the codec context used to read and write typed values in this partition. */
    fun session(partition: StorePartition = StorePartition.Objects): ServerSession {
        val storeSession = byteStore.session()
        val codecContext = if (partition == StorePartition.Meta) RegistryMetadata.context(storeSession, cacheSessionReads = true) else CodecContext(
            classRegistry,
            codecRegistry,
            storeSession,
            partition,
            cacheSessionReads = true,
        )
        return ServerSession(this, codecContext, storeSession)
    }
}


