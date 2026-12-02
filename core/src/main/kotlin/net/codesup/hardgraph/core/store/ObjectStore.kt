/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.store

import io.github.oshai.kotlinlogging.KotlinLogging
import net.codesup.hardgraph.core.SessionAccess
import net.codesup.hardgraph.core.meta.persistent.RegistryMetadata
import net.codesup.hardgraph.core.codecs.CodecContext
import net.codesup.hardgraph.core.codecs.CodecRegistry
import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.meta.ClassLayout
import net.codesup.hardgraph.core.meta.ClassRegistry
import java.util.concurrent.ConcurrentHashMap

private val logger = KotlinLogging.logger("net.codesup.hardgraph.store")

/**
 * Opens typed sessions over a byte store and can explicitly publish the registered model before
 * any domain objects are written.
 *
 * @property byteStore Underlying storage backend owned and closed by this object store.
 * @property classRegistry Bound runtime model used by typed sessions.
 * @property codecRegistry Layout-specific codecs used to encode and decode objects in this store.
 */
class ObjectStore internal constructor(
    val byteStore: ByteStore,
    val classRegistry: ClassRegistry,
    val codecRegistry: CodecRegistry,
    private val modelLayouts: List<ClassLayout<*>> = classRegistry.classes,
    publicationMode: SchemaPublicationMode = SchemaPublicationMode.Automatic,
) : AutoCloseable {
    /** Closes the underlying [byteStore], including any other typed views sharing it. */
    override fun close() {
        byteStore.close()
        logger.info { "Closed object store ${System.identityHashCode(byteStore)}" }
    }

    private val publishedSchema = if (publicationMode == SchemaPublicationMode.Explicit) PublishedSchema(classRegistry, byteStore) else null

    init {
        logger.info { "Opened object store ${System.identityHashCode(byteStore)} with ${classRegistry.classes.size} layouts" }
    }

    // An exact revision is immutable once this store has committed it. A history head can still advance.
    private val committedLayouts = ConcurrentHashMap.newKeySet<VersionId>()

    internal fun publishPendingLayouts(context: CodecContext, session: ByteStoreSession): List<VersionId> = buildList {
        expectHeads(session, context.schemaChanges.requiredHeads)
        for (version in context.schemaChanges.revisions) {
            if (version.id in committedLayouts) {
                session.expectSchemaHead(version.id, version.layout.className)
            } else {
                context.writeLayout(version)
                logger.debug { "Wrote metadata layout ${version.layout.className} at ${version.id}" }
                add(version.id)
            }
        }
    }

    private fun expectHeads(session: ByteStoreSession, ids: Collection<VersionId>) {
        for (id in ids) {
            val layout = checkNotNull(classRegistry.layoutById(id))
            session.expectSchemaHead(id, layout.kClass.java.name)
        }
    }

    internal fun rememberCommittedLayouts(revisions: List<VersionId>) {
        committedLayouts.addAll(revisions)
    }

    /** Backfills a new named index. Call outside open sessions, as for garbage collection. */
    fun createIndex(name: String, provider: ProviderId) = buildIndex(name, provider, false)

    /** Atomically rebuilds a named index using its current or an explicitly selected provider. */
    fun rebuildIndex(name: String, provider: ProviderId? = null) = buildIndex(name, provider, true)

    /** Removes the named secondary index. Call outside any open session. */
    fun dropIndex(name: String) = byteStore.dropIndex(name)

    private fun buildIndex(name: String, requested: ProviderId?, replace: Boolean) {
        var published = emptyList<VersionId>()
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
            val reader = CodecContext(classRegistry, codecRegistry, session, publishedSchema = publishedSchema)
            reader.storeClassLayout(classRegistry.layoutFor(provider.target))
            published = publishPendingLayouts(reader, session)
        }, extractor = { definition, session ->
            val provider = checkNotNull(classRegistry.indexProvider(definition.extractor))
            val reader = CodecContext(classRegistry, codecRegistry, session)
            val keys = { revision: VersionId, row: StoredObject ->
                provider.extract(classRegistry, revision, row) { reader.load(revision, provider.target) }
            }
            keys
        })
        byteStore.buildIndex(build, replace)
        rememberCommittedLayouts(published)
    }

    /** Collects revisions unreachable through hard references from pinned objects. Call outside any open session. */
    fun collectGarbage(): Long = byteStore.collectGarbage()

    /** Commits the explicitly registered write layouts and their dependencies in one transaction. */
    fun publishSchema() {
        byteStore.session().use { tx ->
            val context = CodecContext(classRegistry, codecRegistry, tx, includeSealedSubtypes = true)
            modelLayouts.forEach(context::storeClassLayout)
            val written = publishPendingLayouts(context, tx)
            if (publishedSchema != null) expectHeads(tx, context.schemaChanges.layoutIds)
            tx.commit()
            rememberCommittedLayouts(written)
            publishedSchema?.remember(context.schemaChanges.layoutIds)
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
            publishedSchema = publishedSchema,
            storeIdentity = byteStore,
        )
        logger.debug { "Started session ${System.identityHashCode(storeSession)} for $partition" }
        return ServerSession(this, codecContext, storeSession)
    }

    /** Selects the codec context used to read and write typed values in this partition. */
    fun <T: Any> session(partition: StorePartition = StorePartition.Objects, block: SessionAccess.()->T): T {
        return session(partition).block()
    }
}


