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
import net.codesup.hardgraph.objectio.stream.StreamDataSource
import org.h2.mvstore.MVStore
import org.h2.mvstore.tx.Transaction
import org.h2.mvstore.tx.TransactionMap
import net.codesup.hardgraph.objectio.store.ReferenceGraph
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.UUID

/** One transaction. Commit and rollback end the session, and closing an open session rolls it back. */
class MVSession internal constructor(
    private val database: MVStore,
    private val transaction: Transaction,
    private val objects: TransactionMap<ByteArray, ByteArray>,
    private val types: TransactionMap<ByteArray, ByteArray>,
    private val onEnd: (MVSession) -> Unit,
) : ByteStoreSession, AutoCloseable {

    private fun partition(partition: StorePartition) = when (partition) {
        StorePartition.Objects -> objects
        StorePartition.Meta -> types
    }

    override fun store(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition) {
        checkOpen()
        val records = partition(partition)
        val key = VersionKeyType.encode(id)
        val old = records.lock(key)?.let { decodeRecord(id, it) }
        require(old == null || old.hardReferences.isEmpty()) { "Cannot overwrite a source of hard references: $id" }
        records[key] = encodeRecord(StoredObject(type, value, old?.pinned ?: false, old?.incomingReferences ?: 0))
    }

    override fun insert(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition,
                        hardReferences: List<VersionId>): Boolean = atomic {
        val records = partition(partition)
        val record = StoredObject(type, value, hardReferences = hardReferences)
        val inserted = records.putIfAbsent(VersionKeyType.encode(id), encodeRecord(record)) == null
        if (inserted) graph(records).retain(hardReferences)
        inserted
    }

    private fun graph(records: TransactionMap<ByteArray, ByteArray>) = ReferenceGraph(
        lock = { id -> records.lock(VersionKeyType.encode(id))?.let { decodeRecord(id, it) } },
        update = { id, record -> records[VersionKeyType.encode(id)] = encodeRecord(record) },
        remove = { id -> records.remove(VersionKeyType.encode(id)) },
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
        val key = partition(partition).floorKey(VersionKeyType.encode(VersionId(objectId, UInt.MAX_VALUE)))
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

    override fun load(id: VersionId, partition: StorePartition): StoredObject {
        checkOpen()
        val record = partition(partition)[VersionKeyType.encode(id)] ?: throw NoSuchElementException("No stored object for ID $id")
        return decodeRecord(id, record)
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

    override fun loadAll(storedType: StoredType, partition: StorePartition): List<Pair<VersionId, StoredObject>> =
        queryBytes(partition) { type, _, _ -> type.typeId == storedType.typeId }

    private fun decodeRecord(id: VersionId, bytes: ByteArray): StoredObject {
        val input = ByteArrayInputStream(bytes)
        return StreamDataSource(input).use { source ->
            val version = source.getByte()
            check(version == RECORD_VERSION) { "Unsupported record version $version for object $id" }
            val pinned = source.getBoolean()
            val count = source.getLong()
            val outgoing = List(source.getInt()) { source.getVersionId() }
            val type = StoredType(source.getVersionId(), source.getStoredTypeRefs())
            StoredObject(type, input.readAllBytes(), pinned, count, outgoing)
        }
    }

    override fun delete(id: VersionId, partition: StorePartition): List<VersionId> =
        atomic { graph(partition(partition)).delete(id) }

    override fun commit() = finish {
        transaction.commit()
        database.commit()
        database.sync()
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
