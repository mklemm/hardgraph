package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import org.h2.mvstore.MVStore
import org.h2.mvstore.tx.Transaction
import org.h2.mvstore.tx.TransactionMap
import org.h2.mvstore.tx.TransactionStore
import org.h2.mvstore.type.BasicDataType
import org.h2.mvstore.type.ByteArrayDataType
import org.h2.mvstore.type.ObjectDataType
import java.nio.file.Path
import java.util.*

/** Owns the MVStore file at [path]. Closing the store rolls back all open sessions. */
class MVStoreByteStore(path: Path) : ByteStore, AutoCloseable {
    private val database = MVStore.Builder()
        .fileName(path.toString())
        .autoCommitDisabled()
        .autoCommitBufferSize(0)
        .open()

    private val transactions = try {
        TransactionStore(database).also {
            it.init()
            it.endLeftoverTransactions()
        }
    } catch (failure: Throwable) {
        database.closeImmediately()
        throw failure
    }

    private val sessions = mutableSetOf<MVSession>()
    private var closed = false
    private val defaultSessionLock = Any()
    private var defaultSession: MVSession? = null

    override fun session(partition: StorePartition): MVSession {
        check(!closed) { "Object store is closed" }
        val transaction = transactions.begin()
        return try {
            MVSession(database, transaction, transaction.openObjectMap(), transaction.openTypeMap(), ::removeSession)
                .also { sessions.add(it) }
        } catch (failure: Throwable) {
            try {
                transaction.rollback()
            } catch (rollbackFailure: Throwable) {
                failure.addSuppressed(rollbackFailure)
            }
            throw failure
        }
    }

    // ObjectStore still extends StoreSession. Route its methods through a default session.
    override fun store(id: UUID, type: StoredType, value: ByteArray, partition: StorePartition) = synchronized(defaultSessionLock) {
        defaultSession().store(id, type, value, partition)
    }

    override fun load(id: UUID, partition: StorePartition): StoredObject = synchronized(defaultSessionLock) {
        defaultSession().load(id, partition)
    }

    override fun queryBytes(
        partition: StorePartition,
        predicate: (StoredType, UUID, ByteArray) -> Boolean
    ): List<Pair<UUID, StoredObject>> {
        return defaultSession().queryBytes(partition, predicate)
    }

    override fun loadAll(
        storedType: StoredType,
        partition: StorePartition
    ): List<Pair<UUID, StoredObject>> {
        return defaultSession().loadAll(storedType, partition)
    }

    override fun delete(id: UUID, partition: StorePartition):ByteArray? {
        return defaultSession().delete(id, partition)
    }

    override fun commit() = finishDefaultSession(MVSession::commit)

    override fun rollback() = finishDefaultSession(MVSession::rollback)

    private fun defaultSession(): MVSession =
        defaultSession ?: session().also { defaultSession = it }

    private fun finishDefaultSession(finish: (MVSession) -> Unit) = synchronized(defaultSessionLock) {
        val session = defaultSession()
        try {
            finish(session)
        } finally {
            defaultSession = null
        }
    }

    @Synchronized
    private fun removeSession(session: MVSession) {
        sessions.remove(session)
    }

    override fun close() {
        val openSessions = synchronized(this) {
            if (closed) return
            closed = true
            sessions.toList()
        }
        try {
            openSessions.forEach(MVSession::close)
            transactions.close()
            database.close()
        } catch (failure: Throwable) {
            transactions.closeImmediately()
            database.closeImmediately()
            throw failure
        }
    }

    private fun Transaction.openObjectMap(): TransactionMap<UUID, ByteArray> =
        openMap(TRANSACTIONAL_MAP_NAME, ObjectDataType(), ByteArrayDataType.INSTANCE) as TransactionMap<UUID, ByteArray>

    private fun Transaction.openTypeMap(): TransactionMap<UUID, ByteArray> =
        openMap(TRANSACTIONAL_TYPE_MAP_NAME, ObjectDataType(), ByteArrayDataType.INSTANCE) as TransactionMap<UUID, ByteArray>

    private companion object {
        const val TRANSACTIONAL_MAP_NAME = "hardgraph.objects.tx"
        const val TRANSACTIONAL_TYPE_MAP_NAME = "hardgraph.types.tx"
    }
}
