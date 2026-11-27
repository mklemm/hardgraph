/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.store

import net.codesup.hardgraph.objectio.meta.persistent.RegistryMetadata
import net.codesup.hardgraph.objectio.codecs.CodecContext
import net.codesup.hardgraph.objectio.codecs.CodecRegistry
import net.codesup.hardgraph.objectio.meta.ProviderId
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
    /** Backfills a new named index. Call outside open sessions, as for garbage collection. */
    fun createIndex(name: String, provider: ProviderId) = buildIndex(name, provider, false)

    /** Atomically rebuilds a named index using its current or an explicitly selected provider. */
    fun rebuildIndex(name: String, provider: ProviderId? = null) = buildIndex(name, provider, true)

    fun dropIndex(name: String) = byteStore.dropIndex(name)

    private fun buildIndex(name: String, requested: ProviderId?, replace: Boolean) {
        val build = IndexBuild(name, definition = { current ->
            val id = requested ?: requireNotNull(current) { "Unknown index $name" }.extractor
            val provider = requireNotNull(classRegistry.indexProvider(id)) { "Missing index provider $id" }
            val layout = classRegistry.layoutFor(provider.target)
            val definition = IndexDefinition(name, layout.id.objectId, id, provider.keyFormat)
            require(current == null || current.targetHistory == definition.targetHistory) { "Different target history for index $name" }
            require(current?.extractor != id || current.keyFormat == definition.keyFormat) { "Changed key format for provider $id" }
            definition
        }, publishSchema = { definition, session ->
            val provider = checkNotNull(classRegistry.indexProvider(definition.extractor))
            val reader = CodecContext(classRegistry, codecRegistry, session)
            reader.storeClassLayout(classRegistry.layoutFor(provider.target))
            reader.schemaChanges.revisions.forEach(reader::writeLayout)
        }, extractor = { definition, session ->
            val provider = checkNotNull(classRegistry.indexProvider(definition.extractor))
            val reader = CodecContext(classRegistry, codecRegistry, session)
            val keys = { revision: VersionId, row: StoredObject ->
                provider.extract(classRegistry, revision, row) { reader.load(revision, provider.target) }
            }
            keys
        })
        byteStore.buildIndex(build, replace)
    }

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


