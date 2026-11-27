/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.store.ByteStoreSession
import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.getVersionId
import net.codesup.hardgraph.objectio.store.putVersionId
import net.codesup.hardgraph.objectio.meta.persistent.getStoredTypeRefs
import net.codesup.hardgraph.objectio.meta.persistent.putStoredTypeRefs
import net.codesup.hardgraph.objectio.stream.StreamDataSink
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import org.h2.engine.IsolationLevel
import org.h2.mvstore.MVMap
import org.h2.value.VersionedValue
import org.h2.mvstore.MVStore
import org.h2.mvstore.tx.Transaction
import org.h2.mvstore.tx.TransactionMap
import net.codesup.hardgraph.objectio.store.RollbackOnly
import net.codesup.hardgraph.objectio.store.requireSameRevision
import net.codesup.hardgraph.objectio.store.ReferenceGraph
import net.codesup.hardgraph.objectio.InvalidRecordLengthException
import java.io.ByteArrayOutputStream
import net.codesup.hardgraph.objectio.store.IndexBuild
import net.codesup.hardgraph.objectio.store.IndexDefinition
import net.codesup.hardgraph.objectio.store.IndexKey
import java.util.UUID

/** One transaction. Commit and rollback end the session, and closing an open session rolls it back. */
class MVSession internal constructor(
    private val database: MVStore,
    private val transaction: Transaction,
    private val objects: TransactionMap<ByteArray, ByteArray>,
    private val types: TransactionMap<ByteArray, ByteArray>,
    private val schema: MVSchemaHeads,
    private val forceOnCommit: Boolean,
    private val onEnd: (MVSession) -> Unit,
) : ByteStoreSession, AutoCloseable {

    internal val indexes by lazy { MVSecondaryIndexes(transaction) }

    override fun indexes(): List<IndexDefinition> {
        checkOpen()
        return indexes.all()
    }

    override fun lookupIndex(name: String, key: IndexKey): List<VersionId> {
        checkOpen()
        return indexes.lookup(name, key)
    }

    /** Pin the record and journal roots together, including all reads made by typed extractors. */
    @Suppress("UNCHECKED_CAST")
    internal fun pinIndexSnapshot() {
        val roots = hashSetOf(objects.map, types.map, indexes.journal.map)
        transaction.markStatementStart(roots as HashSet<MVMap<Any, VersionedValue<Any>>>)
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
        val records = partition(partition)
        val record = StoredObject(type, value, hardReferences = hardReferences)
        val inserted = records.putIfAbsent(VersionKeyType.encode(id), encodeRecord(record)) == null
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
            require(!record.pinned && record.incomingReferences == 0L)
            val previous = rows.putIfAbsent(VersionKeyType.encode(id), encodeRecord(record))
            if (previous == null) {
                if (partition == StorePartition.Objects) indexes.insert(id, record.type, indexKeys[id].orEmpty())
                retain.addAll(record.hardReferences)
            } else decodeRecord(id, previous).requireSameRevision(id, record)
        }
        graph(rows).retain(retain)
    }

    private fun graph(records: TransactionMap<ByteArray, ByteArray>) = ReferenceGraph(
        lock = { id -> records.lock(VersionKeyType.encode(id))?.let { decodeRecord(id, it) } },
        update = { id, record -> records[VersionKeyType.encode(id)] = encodeRecord(record) },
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

    override fun latestId(objectId: UUID, partition: StorePartition): VersionId? {
        checkOpen()
        val key = partition(partition).floorKey(VersionKeyType.upperBound(objectId))
        return key?.let(VersionKeyType::decode)?.takeIf { it.objectId == objectId }
    }

    override fun isPinned(id: VersionId, partition: StorePartition): Boolean {
        checkOpen()
        val record = partition(partition)[VersionKeyType.encode(id)]
            ?: throw NoSuchElementException("No stored object for ID $id")
        return readPin(record)
    }

    override fun setPinned(id: VersionId, pinned: Boolean, partition: StorePartition): Boolean {
        checkOpen()
        val records = partition(partition)
        val key = VersionKeyType.encode(id)
        val record = records.lock(key) ?: throw NoSuchElementException("No stored object for ID $id")
        if (readPin(record) == pinned) return false
        records[key] = record.copyOf().also { it[1] = if (pinned) 1 else 0 }
        return true
    }

    private fun readPin(record: ByteArray): Boolean {
        check(record[0] == RECORD_VERSION) { "Unsupported record version ${record[0]}" }
        return record[1] != 0.toByte()
    }

    private fun encodeRecord(record: StoredObject): ByteArray {
        val bytes = ByteArrayOutputStream()
        StreamDataSink(bytes).use { sink ->
            sink.putByte(RECORD_VERSION).putBoolean(record.pinned)
            sink.putLong(record.incomingReferences).putInt(record.hardReferences.size)
            record.hardReferences.forEach { sink.putVersionId(it) }
            sink.putVersionId(record.type.typeId)
            sink.putStoredTypeRefs(record.type.arguments)
            sink.putBytes(record.bytes)
        }
        return bytes.toByteArray()
    }

    private fun visibleBytes(id: VersionId, partition: StorePartition): ByteArray? {
        checkOpen()
        val map = partition(partition)
        val key = VersionKeyType.encode(id)
        return if (transaction.isolationLevel == IsolationLevel.SNAPSHOT) map.getFromSnapshot(key) else map[key]
    }

    override fun load(id: VersionId, partition: StorePartition): StoredObject {
        val bytes = visibleBytes(id, partition) ?: throw NoSuchElementException("No stored object for ID $id")
        return decodeRecord(id, bytes)
    }

    override fun probeType(id: VersionId, partition: StorePartition): StoredType? {
        val bytes = visibleBytes(id, partition) ?: return null
        return rollbackOnly.readRecord {
            val source = ByteBufferDataSource(bytes)
            readVersionAndPin(source, id)
            source.getLong() // Incoming reference count.
            repeat(readEdgeCount(source, id)) { source.getVersionId() }
            readType(source)
        }
    }

    override fun queryBytes(
        partition: StorePartition,
        predicate: (StoredType, VersionId, ByteArray) -> Boolean,
    ): List<Pair<VersionId, StoredObject>> {
        checkOpen()
        return partition(partition).entries.mapNotNull { (key, bytes) ->
            val id = VersionKeyType.decode(key)
            val record = decodeRecord(id, bytes)
            if (predicate(record.type, id, record.bytes)) id to record else null
        }
    }

    private fun decodeRecord(id: VersionId, bytes: ByteArray): StoredObject = rollbackOnly.readRecord {
        val source = ByteBufferDataSource(bytes)
        val pinned = readVersionAndPin(source, id)
        val count = source.getLong()
        val outgoing = readEdges(source, id)
        val type = readType(source)
        val payload = ByteArray(source.remaining).also { source.getBytes(it) }
        StoredObject(type, payload, pinned, count, outgoing)
    }

    private fun readVersionAndPin(source: ByteBufferDataSource, id: VersionId): Boolean {
        val version = source.getByte()
        check(version == RECORD_VERSION) { "Unsupported record version $version for object $id" }
        return source.getBoolean()
    }

    private fun readType(source: ByteBufferDataSource) = StoredType(source.getVersionId(), source.getStoredTypeRefs())

    private fun readEdges(source: ByteBufferDataSource, id: VersionId): List<VersionId> =
        List(readEdgeCount(source, id)) { source.getVersionId() }

    private fun readEdgeCount(source: ByteBufferDataSource, id: VersionId): Int {
        val edgeCount = source.getInt()
        if (edgeCount < 0 || edgeCount > source.remaining / VersionKeyType.KEY_SIZE)
            throw InvalidRecordLengthException("Invalid hard-reference count $edgeCount for object $id")
        return edgeCount
    }

    @JvmSynthetic
    internal fun collectUnreachable(): Long = graph(objects).collectGarbage(
        objects.entries.asSequence().map { (key, record) -> VersionKeyType.decode(key) to readPin(record) },
    ) { id ->
        val source = ByteBufferDataSource(objects.getValue(VersionKeyType.encode(id)))
        source.getByte() // Version and pin were checked during the initial scan.
        source.getBoolean()
        source.getLong()
        readEdges(source, id)
    }

    override fun delete(id: VersionId, partition: StorePartition): List<VersionId> =
        atomic { graph(partition(partition)).delete(id, partition) }

    override val rollbackOnly = RollbackOnly()

    override fun commit() {
        rollbackOnly.checkCommit(::rollback)
        finish {
            // Schema publishers commit under this same database monitor.
            for ((expected, name) in expectedHeads) {
                if (schema.head(expected.objectId) != expected) {
                    transaction.rollback()
                    error("Layout ID for $name changed since the registry was opened")
                }
            }
            transaction.commit()
            database.commit()
            if (forceOnCommit) database.sync()
        }
    }

    override fun rollback() = finish { transaction.rollback() }

    override fun close() {
        if (transaction.status == Transaction.STATUS_OPEN) rollback()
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

    private companion object {
        const val RECORD_VERSION: Byte = 5
    }
}
