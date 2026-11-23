package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import org.h2.mvstore.MVMap
import org.h2.mvstore.MVStore
import org.h2.mvstore.tx.Transaction
import org.h2.mvstore.tx.TransactionMap
import org.h2.mvstore.tx.TransactionStore
import org.h2.mvstore.type.ByteArrayDataType
import org.h2.mvstore.type.ObjectDataType
import org.h2.mvstore.type.StringDataType
import java.nio.file.Path
import java.util.UUID

/** Owns the MVStore file at [path]. Closing the store rolls back all open sessions. */
class MVStoreObjectStore(path: Path) : ObjectStore, AutoCloseable {
    private val database = MVStore.Builder()
        .fileName(path.toString())
        .autoCommitDisabled()
        .autoCommitBufferSize(0)
        .open()

    private val transactions = try {
        TransactionStore(database).also {
            it.init()
            it.endLeftoverTransactions()
            migrateLegacyMaps(it)
        }
    } catch (failure: Throwable) {
        database.closeImmediately()
        throw failure
    }

    private val sessions = mutableSetOf<MVSession>()
    private var closed = false
    private val defaultSessionLock = Any()
    private var defaultSession: MVSession? = null

    override fun session(): MVSession {
        check(!closed) { "Object store is closed" }
        val transaction = transactions.begin()
        return try {
            MVSession(database, transaction, transaction.openObjectMap(), ::removeSession)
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
    override fun store(id: UUID, type: StoredType, value: ByteArray) = synchronized(defaultSessionLock) {
        defaultSession().store(id, type, value)
    }

    override fun load(id: UUID): StoredObject = synchronized(defaultSessionLock) {
        defaultSession().load(id)
    }

    override fun delete(id: UUID):ByteArray? {
        return defaultSession().delete(id)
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

    private fun migrateLegacyMaps(transactions: TransactionStore) {
        val hasUuidMap = database.hasMap(LEGACY_UUID_MAP_NAME)
        val hasStringMap = database.hasMap(LEGACY_STRING_MAP_NAME)
        if (!hasUuidMap && !hasStringMap) return

        val transaction = transactions.begin()
        val destination = transaction.openObjectMap()
        if (hasUuidMap) {
            val legacy = database.openMap(
                LEGACY_UUID_MAP_NAME,
                MVMap.Builder<UUID, ByteArray>()
                    .keyType(ObjectDataType())
                    .valueType(ByteArrayDataType.INSTANCE),
            )
            for ((id, record) in legacy) {
                destination.putIfAbsent(id, record)
            }
        }
        if (hasStringMap) {
            val legacy = database.openMap(
                LEGACY_STRING_MAP_NAME,
                MVMap.Builder<String, ByteArray>()
                    .keyType(StringDataType.INSTANCE)
                    .valueType(ByteArrayDataType.INSTANCE),
            )
            for ((id, record) in legacy) {
                destination.putIfAbsent(UUID.fromString(id), record)
            }
        }
        // Persist the migrated records before removing their original maps.
        transaction.commit()
        database.commit()
        database.sync()
        if (hasUuidMap) database.removeMap(LEGACY_UUID_MAP_NAME)
        if (hasStringMap) database.removeMap(LEGACY_STRING_MAP_NAME)
        database.commit()
        database.sync()
    }

    private fun Transaction.openObjectMap(): TransactionMap<Any, ByteArray> =
        openMap(TRANSACTIONAL_MAP_NAME, ObjectDataType(), ByteArrayDataType.INSTANCE)

    private companion object {
        const val LEGACY_STRING_MAP_NAME = "hardgraph.objects"
        const val LEGACY_UUID_MAP_NAME = "hardgraph.objects.uuid"
        const val TRANSACTIONAL_MAP_NAME = "hardgraph.objects.tx"
    }
}
