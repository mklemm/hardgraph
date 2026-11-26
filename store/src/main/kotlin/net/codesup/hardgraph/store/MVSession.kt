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
        val pinned = records.lock(key)?.let(::readPin) ?: false
        records[key] = encodeRecord(type, value, pinned)
    }

    override fun insert(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition): Boolean {
        checkOpen()
        return partition(partition).putIfAbsent(VersionKeyType.encode(id), encodeRecord(type, value)) == null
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
        val flag: Byte = if (pinned) 1 else 0
        records[key] = if (record[0] == LEGACY_RECORD_VERSION) {
            byteArrayOf(RECORD_VERSION, flag) + record.copyOfRange(1, record.size)
        } else {
            record.copyOf().also { it[1] = flag }
        }
        return true
    }

    private fun readPin(record: ByteArray): Boolean = when (record[0]) {
        LEGACY_RECORD_VERSION -> true
        RECORD_VERSION -> record[1] != 0.toByte()
        else -> error("Unsupported record version ${record[0]}")
    }

    private fun encodeRecord(type: StoredType, value: ByteArray, pinned: Boolean = false): ByteArray {
        val record = ByteArrayOutputStream()
        StreamDataSink(record).use { sink ->
            sink.putByte(RECORD_VERSION).putBoolean(pinned)
            sink.putVersionId(type.typeId)
            sink.putStoredTypeRefs(type.arguments)
            sink.putBytes(value)
        }
        return record.toByteArray()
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
            check(version == RECORD_VERSION || version == LEGACY_RECORD_VERSION) { "Unsupported record version $version for object $id" }
            val pinned = version == LEGACY_RECORD_VERSION || source.getBoolean()
            val type = StoredType(source.getVersionId(), source.getStoredTypeRefs())
            StoredObject(type, input.readAllBytes(), pinned)
        }
    }

    override fun delete(id: VersionId, partition: StorePartition):ByteArray? {
        checkOpen()
        return partition(partition).remove(VersionKeyType.encode(id))
    }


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
        const val LEGACY_RECORD_VERSION: Byte = 3
        const val RECORD_VERSION: Byte = 4
    }
}
