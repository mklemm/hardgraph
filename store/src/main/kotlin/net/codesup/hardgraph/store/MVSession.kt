package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.meta.TypeKind
import net.codesup.hardgraph.objectio.store.ByteStoreSession
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.StoredTypeRef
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
    private val objects: TransactionMap<Any, ByteArray>,
    private val onEnd: (MVSession) -> Unit,
) : ByteStoreSession, AutoCloseable {
    override fun store(id: UUID, type: StoredType, value: ByteArray) {
        checkOpen()
        val record = ByteArrayOutputStream()
        StreamDataSink(record).use { sink ->
            sink.putByte(RECORD_VERSION)
            sink.putUuid(type.typeId)
            sink.putTypeRef(type.elementType)
            sink.putTypeRef(type.mapKeyType)
            sink.putBytes(value)
        }
        objects[id] = record.toByteArray()
    }

    override fun load(id: UUID): StoredObject {
        checkOpen()
        val record = objects[id] ?: throw NoSuchElementException("No stored object for ID $id")
        val input = ByteArrayInputStream(record)
        return StreamDataSource(input).use { source ->
            val version = source.getByte()
            check(version == RECORD_VERSION) { "Unsupported record version $version for object $id" }
            val type = StoredType(source.getUuid(), source.getTypeRef(), source.getTypeRef())
            StoredObject(type, input.readAllBytes())
        }
    }

    override fun delete(id: UUID):ByteArray? {
        checkOpen()
        return objects.remove(id)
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

    private fun DataSink.putTypeRef(type: StoredTypeRef?) {
        nullable(type) {
            putUuid(it.typeId)
            putBoolean(it.isNullable)
            putString(it.kind.name)
        }
    }

    private fun DataSource.getTypeRef(): StoredTypeRef? =
        nullable { StoredTypeRef(getUuid(), getBoolean(), TypeKind.valueOf(getString())) }

    private companion object {
        const val RECORD_VERSION: Byte = 1
    }
}
