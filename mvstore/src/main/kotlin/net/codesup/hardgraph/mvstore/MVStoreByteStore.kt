/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import io.github.oshai.kotlinlogging.KotlinLogging
import net.codesup.hardgraph.mvstore.MVStoreOptions.Companion.DEFAULT_PAGE_SPLIT_SIZE
import net.codesup.hardgraph.core.store.IndexDefinition
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.IndexBuild
import net.codesup.hardgraph.core.store.StoreMaintenance
import net.codesup.hardgraph.core.store.PreparedBranchId
import net.codesup.hardgraph.core.store.RecoverableByteStore
import net.codesup.hardgraph.core.store.StoredObject
import org.h2.engine.IsolationLevel
import org.h2.mvstore.MVStore
import org.h2.mvstore.tx.Transaction
import org.h2.mvstore.tx.TransactionMap
import org.h2.mvstore.tx.TransactionStore
import org.h2.mvstore.type.ByteArrayDataType
import java.nio.file.Path
import java.util.*

private val logger = KotlinLogging.logger("net.codesup.hardgraph.mvstore")

/**
 * Owns the MVStore file at [path]. [pageSplitSizeBytes] is the target for splitting pages
 * written by this instance. Existing files can reopen with a different target.
 * [forceOnCommit] forces the file before acknowledging each commit by default. Disabling it
 * leaves committed writes in the operating system cache, where power loss can discard them.
 * Closing the store rolls back all open sessions.
 */
class MVStoreByteStore @JvmOverloads constructor(
    path: Path, pageSplitSizeBytes: Int = DEFAULT_PAGE_SPLIT_SIZE, private val forceOnCommit: Boolean,
) : RecoverableByteStore, AutoCloseable, MVStoreRecordHeaders {
    override fun recordHeader(record: StoredObject): ByteArray = record.mvRecordHeader()

    /** Opens a store with a synchronous file force on every commit. */
    @JvmOverloads constructor(path: Path, pageSplitSizeBytes: Int = DEFAULT_PAGE_SPLIT_SIZE) :
        this(path, pageSplitSizeBytes, forceOnCommit = true)

    init {
        require(pageSplitSizeBytes > 0) { "Page-split target must be positive" }
    }

    private val database = try {
        MVStore.Builder().autoCommitDisabled().autoCommitBufferSize(0).openWithChunkBufferReuse(path, pageSplitSizeBytes)
    } catch (failure: Throwable) {
        logger.error(failure) { "Could not open MVStore at $path" }
        throw failure
    }

    private val transactions = try {
        TransactionStore(database).also {
            it.init()
            it.endLeftoverTransactions()
            if (database.hasMap(TRANSACTIONAL_TYPE_MAP_NAME) && !database.hasMap(MVSchemaHeads.MAP_NAME)) {
                val tx = it.begin()
                try {
                    check(tx.openTypeMap().isEmpty()) {
                        "This development store has metadata without a transactional schema head index. Use a fresh store."
                    }
                } finally {
                    tx.rollback()
                }
            }
        }
    } catch (failure: Throwable) {
        logger.error(failure) { "Could not initialize MVStore at $path" }
        database.closeImmediately()
        throw failure
    }

    private val prepared = MVPreparedTransactions(database, transactions)
    private val lifecycleLock = Any()
    private val sessions = mutableSetOf<MVSession>()
    private var closed = false

    private val maintenance = StoreMaintenance()

    // Serializes catalog changes and keeps worker transactions alive until close can reclaim the file.
    private val indexLock = Any()

    init {
        if (database.hasMap(MVSecondaryIndexes.PENDING) && !prepared.hasBranches()) {
            try {
                maintain { it.indexes.discardPending() }
                reclaimIndexMaps()
            } catch (failure: Throwable) {
                logger.error(failure) { "Could not initialize MVStore indexes at $path" }
                database.closeImmediately()
                throw failure
            }
        }
    }

    private val storePath = path

    init {
        logger.info { "Opened MVStore at $storePath" }
    }

    override fun preparedBranches() = recovery { prepared.identifiers() }
    override fun commitPrepared(id: PreparedBranchId) = recovery {
        prepared.resolve(id, commit = true).also { committed ->
            if (committed) logger.debug { "Committed prepared MVStore branch $id at $storePath" }
        }
    }
    override fun rollbackPrepared(id: PreparedBranchId) = recovery { prepared.resolve(id, commit = false) }

    private fun <T> recovery(action: () -> T): T = synchronized(lifecycleLock) {
        check(!closed) { "Object store is closed" }
        synchronized(database, action)
    }

    override fun session(): MVSession = maintenance.openSession { end ->
        synchronized(lifecycleLock) {
            openSession { session ->
                removeSession(session)
                end()
            }.also { session -> logger.debug { "Started MVStore session ${System.identityHashCode(session)} at $storePath" } }
        }
    }

    override fun buildIndex(build: IndexBuild, replace: Boolean) = synchronized(indexLock) {
        val generation = MVSecondaryIndexes.GENERATION_PREFIX + UUID.randomUUID()
        if (replace) rebuild(build, generation)
        else maintain { session ->
            val definition = build.definition(session.indexes.definition(build.name))
            session.indexes.create(definition, generation)
            build.publishSchema(definition, session)
            val keys = build.extractor(definition, session)
            for ((id, row) in session.indexRows(definition)) session.indexes.add(generation, id, keys(id, row))
        }
    }

    private fun rebuild(build: IndexBuild, generation: String) {
        val definition = maintain { session ->
            val current = requireNotNull(session.indexes.definition(build.name)) { "Unknown index ${build.name}" }
            build.definition(current).also {
                session.indexes.begin(build.name, generation)
            }
        }
        try {
            // Capture is already armed. Events preceding this snapshot can safely be replayed twice.
            withSnapshot { reader ->
                val keys = build.extractor(definition, reader)
                for (batch in reader.indexRows(definition).chunked(BATCH_SIZE)) {
                    writeBatch { writer ->
                        for ((id, row) in batch) writer.indexes.add(generation, id, keys(id, row))
                    }
                }
            }
            withSnapshot { reader ->
                val keys = build.extractor(definition, reader)
                for (batch in reader.indexes.journal.entries.asSequence().chunked(BATCH_SIZE)) {
                    writeBatch { writer -> reconcile(reader, writer, definition, generation, keys, batch) }
                }
            }
            maintain { session ->
                val keys = build.extractor(definition, session)
                val remaining = session.indexes.journal.entries.asSequence()
                for (batch in remaining.chunked(BATCH_SIZE)) reconcile(session, session, definition, generation, keys, batch)
                build.publishSchema(definition, session)
                session.indexes.activate(definition, generation)
            }
        } catch (failure: Throwable) {
            try {
                maintain { it.indexes.discardPending() }
                reclaimIndexMaps()
            } catch (cleanup: Throwable) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
        reclaimIndexMaps()
    }

    private fun reconcile(reader: MVSession, writer: MVSession, definition: IndexDefinition, generation: String,
                          keys: (VersionId, StoredObject) -> Set<IndexKey>, events: List<Map.Entry<ByteArray, ByteArray>>) {
        for (id in events.map { VersionKeyType.decode(it.value) }.distinct()) {
            writer.indexes.removeFrom(generation, id)
            val row = reader.indexRow(id)
            if (row?.type?.typeId?.objectId == definition.targetHistory) writer.indexes.add(generation, id, keys(id, row))
        }
        for (event in events) writer.indexes.journal.remove(event.key)
    }

    override fun statistics() = synchronized(indexLock) {
        synchronized(lifecycleLock) { check(!closed) { "Object store is closed" } }
        withSnapshot(includeActiveIndexes = true) { it.statistics() }
    }

    private fun <T> withSnapshot(includeActiveIndexes: Boolean = false, action: (MVSession) -> T): T {
        val tx = transactions.begin({ _, _, _, _ -> }, 0, 0, IsolationLevel.SNAPSHOT)
        return newSession(tx) {}.use {
            it.pinIndexSnapshot(includeActiveIndexes)
            action(it)
        }
    }

    private fun writeBatch(action: (MVSession) -> Unit) {
        newSession(transactions.begin()) {}.use {
            action(it)
            it.commit()
        }
    }

    private fun reclaimIndexMaps() = writeBatch { it.indexes.reclaim(database.mapNames) }

    override fun dropIndex(name: String) = synchronized(indexLock) {
        maintain { it.indexes.drop(name) }
        reclaimIndexMaps()
    }

    override fun collectGarbage(): Long = maintain { it.collectUnreachable() }

    private fun <T> maintain(action: (MVSession) -> T): T = maintenance.exclusive {
        synchronized(lifecycleLock) {
            check(!prepared.hasBranches()) { "Resolve prepared branches before exclusive maintenance" }
            openSession(::removeSession).use { session ->
                action(session).also { session.commit() }
            }
        }
    }

    private fun openSession(onEnd: (MVSession) -> Unit): MVSession {
        check(!closed) { "Object store is closed" }
        return newSession(transactions.begin(), onEnd).also { sessions.add(it) }
    }

    private fun newSession(transaction: Transaction, onEnd: (MVSession) -> Unit): MVSession {
        return try {
            MVSession(database, transaction, transaction.openObjectMap(), transaction.openTypeMap(),
                MVSchemaHeads(transaction), prepared, forceOnCommit, ::committedObjectHead, onEnd)
        } catch (failure: Throwable) {
            try {
                transaction.rollback()
            } catch (rollbackFailure: Throwable) {
                failure.addSuppressed(rollbackFailure)
            }
            throw failure
        }
    }

    private fun removeSession(session: MVSession) {
        synchronized(lifecycleLock) { sessions.remove(session) }
    }

    override fun close() {
        val openSessions = synchronized(lifecycleLock) {
            if (closed) return
            closed = true
            sessions.toList()
        }
        try {
            openSessions.forEach(MVSession::close)
            synchronized(indexLock) {
                transactions.close()
                database.close()
            }
            logger.info { "Closed MVStore at $storePath" }
        } catch (failure: Throwable) {
            logger.error(failure) { "Could not close MVStore at $storePath" }
            transactions.closeImmediately()
            database.closeImmediately()
            throw failure
        }
    }

    private fun committedObjectHead(history: UUID): VersionId? {
        val reader = transactions.begin()
        try {
            val key = reader.openObjectMap().floorKey(VersionKeyType.upperBound(history))
            return key?.let(VersionKeyType::decode)?.takeIf { it.objectId == history }
        } finally {
            reader.rollback()
        }
    }

    private fun Transaction.openObjectMap(): TransactionMap<ByteArray, ByteArray> =
        openMap(TRANSACTIONAL_MAP_NAME, VersionKeyType(), ByteArrayDataType.INSTANCE) as TransactionMap<ByteArray, ByteArray>

    private fun Transaction.openTypeMap(): TransactionMap<ByteArray, ByteArray> =
        openMap(TRANSACTIONAL_TYPE_MAP_NAME, VersionKeyType(), ByteArrayDataType.INSTANCE) as TransactionMap<ByteArray, ByteArray>

    private companion object {
        const val BATCH_SIZE = 256
        const val TRANSACTIONAL_MAP_NAME = "hardgraph.objects.v14.tx"
        const val TRANSACTIONAL_TYPE_MAP_NAME = "hardgraph.types.v14.tx"
    }
}
