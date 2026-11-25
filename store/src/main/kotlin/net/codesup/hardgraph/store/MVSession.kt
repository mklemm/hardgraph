package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.store.ByteStoreSession
import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.getStoredTypeRefs
import net.codesup.hardgraph.objectio.store.putStoredTypeRefs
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
    private val objects: TransactionMap<UUID, ByteArray>,
    private val types: TransactionMap<UUID, ByteArray>,
    private val onEnd: (MVSession) -> Unit,
) : ByteStoreSession, AutoCloseable {

    private fun partition(partition: StorePartition) = when (partition) {
        StorePartition.Objects -> objects
        StorePartition.Meta -> types
        else -> throw IllegalArgumentException("Unknown partition ${partition.name}")
    }

    override fun store(id: UUID, type: StoredType, value: ByteArray, partition: StorePartition) {
        checkOpen()
        val record = ByteArrayOutputStream()
        StreamDataSink(record).use { sink ->
            sink.putByte(RECORD_VERSION)
            sink.putUuid(type.typeId)
            sink.putStoredTypeRefs(type.arguments)
            sink.putBytes(value)
        }
        partition(partition)[id] = record.toByteArray()
    }


    override fun load(id: UUID, partition: StorePartition): StoredObject {
        checkOpen()
        val record = partition(partition)[id] ?: throw NoSuchElementException("No stored object for ID $id")
        return decodeRecord(id, record)
    }

    override fun queryBytes(
        partition: StorePartition,
        predicate: (StoredType, UUID, ByteArray) -> Boolean,
    ): List<Pair<UUID, StoredObject>> {
        checkOpen()
        return partition(partition).entries.mapNotNull { (id, bytes) ->
            val record = decodeRecord(id, bytes)
            if (predicate(record.type, id, record.bytes)) id to record else null
        }
    }

    override fun loadAll(storedType: StoredType, partition: StorePartition): List<Pair<UUID, StoredObject>> =
        queryBytes(partition) { type, _, _ -> type.typeId == storedType.typeId }

    private fun decodeRecord(id: UUID, bytes: ByteArray): StoredObject {
        val input = ByteArrayInputStream(bytes)
        return StreamDataSource(input).use { source ->
            val version = source.getByte()
            check(version == RECORD_VERSION) { "Unsupported record version $version for object $id" }
            val type = StoredType(source.getUuid(), source.getStoredTypeRefs())
            StoredObject(type, input.readAllBytes())
        }
    }

    override fun delete(id: UUID, partition: StorePartition):ByteArray? {
        checkOpen()
        return partition(partition).remove(id)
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
        const val RECORD_VERSION: Byte = 2
    }
}
