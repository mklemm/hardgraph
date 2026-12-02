/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import io.github.oshai.kotlinlogging.KotlinLogging
import net.codesup.hardgraph.core.store.VersionId
import net.codesup.hardgraph.core.store.RevisionConflictException
import net.codesup.hardgraph.core.store.PreparableByteStoreSession
import net.codesup.hardgraph.core.store.PreparedBranchId
import net.codesup.hardgraph.core.store.StorePartition
import net.codesup.hardgraph.core.store.StoredObject
import net.codesup.hardgraph.core.store.StoredType
import org.h2.engine.IsolationLevel
import org.h2.mvstore.MVMap
import org.h2.value.VersionedValue
import org.h2.mvstore.MVStore
import org.h2.mvstore.tx.Transaction
import org.h2.mvstore.tx.TransactionMap
import net.codesup.hardgraph.core.store.RollbackOnly
import net.codesup.hardgraph.core.store.requireSameRevision
import net.codesup.hardgraph.core.store.ReferenceGraph
import net.codesup.hardgraph.core.store.IndexDefinition
import net.codesup.hardgraph.core.store.IndexKey
import net.codesup.hardgraph.core.store.StoreStatistics
import net.codesup.hardgraph.core.store.isPublishedLayout
import java.util.UUID

private val logger = KotlinLogging.logger("net.codesup.hardgraph.mvstore.records")

/** One transaction. Commit and rollback end the session, and closing an open session rolls it back. */
class MVSession internal constructor(
    private val database: MVStore,
    private val transaction: Transaction,
    private val objects: TransactionMap<ByteArray, ByteArray>,
    private val types: TransactionMap<ByteArray, ByteArray>,
    private val schema: MVSchemaHeads,
    private val prepared: MVPreparedTransactions,
    private val forceOnCommit: Boolean,
    private val committedObjectHead: (UUID) -> VersionId?,
    private val onEnd: (MVSession) -> Unit,
) : PreparableByteStoreSession, AutoCloseable {

    internal val indexes by lazy { MVSecondaryIndexes(transaction) }

    override fun indexes(): List<IndexDefinition> {
        checkOpen()
        return indexes.all()
    }

    override fun indexKeys(name: String): List<IndexKey> {
        checkOpen()
        return indexes.keys(name)
    }

    override fun lookupIndex(name: String, key: IndexKey): List<VersionId> {
        checkOpen()
        return indexes.lookup(name, key)
    }

    /** Pin the record and journal roots together, including all reads made by typed extractors. */
    @Suppress("UNCHECKED_CAST")
    internal fun pinIndexSnapshot(includeActiveIndexes: Boolean) {
        val roots = hashSetOf(objects.map, types.map)
        if (includeActiveIndexes) indexes.activeMaps().values.mapTo(roots) { it.map }
        else roots.add(indexes.journal.map)
        transaction.markStatementStart(roots as HashSet<MVMap<Any, VersionedValue<Any>>>)
    }

    internal fun statistics(): StoreStatistics {
        val objectHistories = HistoryCounts()
        var pinned = 0L
        for ((key, bytes) in objects.entries) {
            objectHistories.add(VersionKeyType.decode(key).objectId)
            if (MVRecordFormat.readPin(bytes)) pinned++
        }
        val layouts = HistoryCounts()
        for ((key, bytes) in types.entries) {
            val id = VersionKeyType.decode(key)
            if (MVRecordFormat.probeType(id, bytes).isPublishedLayout(StorePartition.Meta)) layouts.add(id.objectId)
        }
        return StoreStatistics(layouts.histories, layouts.revisions, pinned, objectHistories.revisions - pinned,
            objectHistories.maximum, layouts.maximum, indexes.keyCounts())
    }

    /** Version keys place every revision of a history next to its predecessor. */
    private class HistoryCounts {
        var histories = 0L
        var revisions = 0L
        var maximum = 0L
        private var current: UUID? = null
        private var length = 0L

        fun add(history: UUID) {
            if (history != current) {
                current = history
                histories++
                length = 0L
            }
            revisions++
            length++
            maximum = maxOf(maximum, length)
        }
    }

    internal fun indexRows(definition: IndexDefinition) = objects.entries.asSequence().mapNotNull { (key, bytes) ->
        val id = VersionKeyType.decode(key)
        val record = decodeRecord(id, bytes)
        if (record.type.typeId.objectId == definition.targetHistory) id to record else null
    }

    internal fun indexRow(id: VersionId): StoredObject? =
        objects.getFromSnapshot(VersionKeyType.encode(id))?.let { decodeRecord(id, it) }

    private fun partition(partition: StorePartition) = when (partition) {
        StorePartition.Objects -> objects
        StorePartition.Meta -> types
    }

    override fun schemaHead(className: String): VersionId? {
        checkOpen()
        return schema.head(className)
    }

    override fun schemaHead(history: UUID): VersionId? {
        checkOpen()
        return schema.head(history)
    }

    private val expectedHeads = mutableMapOf<VersionId, String>()

    override fun expectSchemaHead(revision: VersionId, className: String) {
        checkOpen()
        expectedHeads[revision] = className
    }

    override fun advanceSchemaHead(className: String, expected: VersionId?, revision: VersionId) =
        atomic { schema.advance(className, expected, revision) }

    override fun insert(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition,
                        hardReferences: List<VersionId>): Boolean =
        insert(id, type, value, partition, hardReferences, emptyMap())

    override fun insertGraph(records: Map<VersionId, StoredObject>, partition: StorePartition) =
        insertGraph(records, partition, emptyMap())

    override fun insert(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition,
                        hardReferences: List<VersionId>, indexKeys: Map<IndexDefinition, Set<IndexKey>>): Boolean = atomic {
        logger.trace { "Insert raw record $id in $partition with layout ${type.typeId}" }
        val records = partition(partition)
        val record = StoredObject(type, value, hardReferences = hardReferences)
        val inserted = records.putIfAbsent(VersionKeyType.encode(id), MVRecordFormat.encode(record)) == null
        if (inserted) {
            if (partition == StorePartition.Objects) indexes.insert(id, type, indexKeys)
            graph(records).retain(hardReferences)
        }
        inserted
    }

    override fun insertGraph(records: Map<VersionId, StoredObject>, partition: StorePartition,
                             indexKeys: Map<VersionId, Map<IndexDefinition, Set<IndexKey>>>) = atomic {
        val rows = partition(partition)
        val retain = mutableListOf<VersionId>()
        for ((id, record) in records) {
            logger.trace { "Insert raw graph record $id in $partition with layout ${record.type.typeId}" }
            require(!record.pinned && record.incomingReferences == 0L)
            val previous = rows.putIfAbsent(VersionKeyType.encode(id), MVRecordFormat.encode(record))
            if (previous == null) {
                if (partition == StorePartition.Objects) indexes.insert(id, record.type, indexKeys[id].orEmpty())
                retain.addAll(record.hardReferences)
            } else decodeRecord(id, previous).requireSameRevision(id, record)
        }
        graph(rows).retain(retain)
    }

    private fun graph(records: TransactionMap<ByteArray, ByteArray>) = ReferenceGraph(
        lock = { id -> records.lock(VersionKeyType.encode(id))?.let { decodeRecord(id, it) } },
        update = { id, record -> records[VersionKeyType.encode(id)] = MVRecordFormat.encode(record) },
        remove = { id ->
            if (records === objects) indexes.remove(id)
            records.remove(VersionKeyType.encode(id))
        },
    )

    private inline fun <T> atomic(action: () -> T): T {
        checkOpen()
        val savepoint = transaction.setSavepoint()
        try {
            return action()
        } catch (failure: Throwable) {
            transaction.rollbackToSavepoint(savepoint)
            throw failure
        }
    }

    private val expectedObjectHeads = mutableMapOf<UUID, VersionId>()

    override fun expectObjectHead(expected: VersionId, partition: StorePartition) {
        require(partition == StorePartition.Objects) { "Checked writes apply to the objects partition" }
        val visible = latestId(expected.objectId, partition)
        if (visible != expected) throw RevisionConflictException(expected, visible)
        expectedObjectHeads.putIfAbsent(expected.objectId, expected)
    }

    override fun latestId(objectId: UUID, partition: StorePartition): VersionId? {
        checkOpen()
        val key = partition(partition).floorKey(VersionKeyType.upperBound(objectId))
        return key?.let(VersionKeyType::decode)?.takeIf { it.objectId == objectId }
    }

    override fun isPinned(id: VersionId, partition: StorePartition): Boolean {
        checkOpen()
        val record = partition(partition)[VersionKeyType.encode(id)]
            ?: throw NoSuchElementException("No stored object for ID $id")
        return MVRecordFormat.readPin(record)
    }

    override fun setPinned(id: VersionId, pinned: Boolean, partition: StorePartition): Boolean {
        checkOpen()
        val records = partition(partition)
        val key = VersionKeyType.encode(id)
        val record = records.lock(key) ?: throw NoSuchElementException("No stored object for ID $id")
        if (MVRecordFormat.readPin(record) == pinned) return false
        records[key] = MVRecordFormat.copyWithPin(record, pinned)
        return true
    }

    private fun visibleBytes(id: VersionId, partition: StorePartition): ByteArray? {
        checkOpen()
        val map = partition(partition)
        val key = VersionKeyType.encode(id)
        return if (transaction.isolationLevel == IsolationLevel.SNAPSHOT) map.getFromSnapshot(key) else map[key]
    }

    override fun load(id: VersionId, partition: StorePartition): StoredObject {
        logger.trace { "Load raw record $id from $partition" }
        val bytes = visibleBytes(id, partition) ?: throw NoSuchElementException("No stored object for ID $id")
        return decodeRecord(id, bytes)
    }

    override fun probeType(id: VersionId, partition: StorePartition): StoredType? {
        val bytes = visibleBytes(id, partition) ?: return null
        return rollbackOnly.readRecord { MVRecordFormat.probeType(id, bytes) }
    }

    override fun revisionIdsByLayout(layoutId: VersionId, partition: StorePartition): List<VersionId> {
        checkOpen()
        return rollbackOnly.readRecord {
            partition(partition).entries.mapNotNull { (key, bytes) ->
                val id = VersionKeyType.decode(key)
                id.takeIf { MVRecordFormat.probeType(id, bytes).typeId == layoutId }
            }
        }
    }

    override fun queryBytes(
        partition: StorePartition,
        predicate: (StoredType, VersionId, ByteArray) -> Boolean,
    ): List<Pair<VersionId, StoredObject>> {
        checkOpen()
        return partition(partition).entries.mapNotNull { (key, bytes) ->
            val id = VersionKeyType.decode(key)
            logger.trace { "Scan raw record $id in $partition" }
            val record = decodeRecord(id, bytes)
            if (predicate(record.type, id, record.bytes)) id to record else null
        }
    }

    private fun decodeRecord(id: VersionId, bytes: ByteArray): StoredObject =
        rollbackOnly.readRecord { MVRecordFormat.decode(id, bytes) }

    @JvmSynthetic
    internal fun collectUnreachable(): Long = graph(objects).collectGarbage(
        objects.entries.asSequence().map { (key, record) -> VersionKeyType.decode(key) to MVRecordFormat.readPin(record) },
    ) { id ->
        MVRecordFormat.edgesAfterPinScan(id, objects.getValue(VersionKeyType.encode(id)))
    }

    override fun delete(id: VersionId, partition: StorePartition): List<VersionId> =
        atomic { graph(partition(partition)).delete(id, partition) }

    override val rollbackOnly = RollbackOnly()

    @Synchronized
    override fun prepare(id: PreparedBranchId): Boolean {
        checkOpen()
        rollbackOnly.checkCommit(::rollback)
        try {
            check(expectedObjectHeads.isEmpty()) { "Checked revision writes do not support XA prepare" }
            if (transaction.hasChanges()) {
                check(!database.hasMap(MVSecondaryIndexes.PENDING) || !indexes.isRebuilding()) {
                    "Cannot prepare during an online index rebuild"
                }
                // Acquire before taking the commit monitor: a competing publisher may need it to finish.
                for ((expected, name) in expectedHeads) schema.reserve(expected, name)
            }
            return synchronized(database) {
                checkOpen()
                if (!transaction.hasChanges()) validateExpectedHeads()
                prepared.prepare(transaction, id)
            }
        } finally {
            try {
                if (transaction.status == Transaction.STATUS_OPEN) transaction.rollback()
            } finally {
                onEnd(this)
            }
        }
    }

    override fun commit() {
        rollbackOnly.checkCommit(::rollback)
        finish {
            validateExpectedHeads()
            for ((history, expected) in expectedObjectHeads) {
                val actual = committedObjectHead(history)
                if (actual != expected) {
                    val failure = RevisionConflictException(expected, actual)
                    transaction.rollback()
                    throw failure
                }
            }
            transaction.commit()
            database.commit()
            if (forceOnCommit) database.sync()
            logger.debug { "Committed MVStore session ${System.identityHashCode(this)}" }
        }
    }

    private fun validateExpectedHeads() {
        // Schema publishers commit under this same database monitor.
        for ((expected, name) in expectedHeads) {
            if (schema.head(expected.objectId) != expected) {
                transaction.rollback()
                error("Layout ID for $name changed since the registry was opened")
            }
        }
    }

    override fun rollback() = finish { transaction.rollback() }

    override fun close() {
        if (transaction.status == Transaction.STATUS_OPEN) synchronized(this) {
            if (transaction.status == Transaction.STATUS_OPEN) rollback()
        }
    }

    private fun finish(action: () -> Unit) {
        checkOpen()
        try {
            synchronized(database, action)
        } finally {
            if (transaction.status == Transaction.STATUS_CLOSED) onEnd(this)
        }
    }

    private fun checkOpen() {
        check(transaction.status == Transaction.STATUS_OPEN && !database.isClosed) { "Session is closed" }
    }
}
