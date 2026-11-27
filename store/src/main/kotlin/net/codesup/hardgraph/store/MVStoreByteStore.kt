/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.store.IndexBuild
import net.codesup.hardgraph.objectio.store.StoreMaintenance
import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import org.h2.mvstore.MVStore
import org.h2.mvstore.tx.Transaction
import org.h2.mvstore.tx.TransactionMap
import org.h2.mvstore.tx.TransactionStore
import org.h2.mvstore.type.ByteArrayDataType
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
        database.closeImmediately()
        throw failure
    }

    private val lifecycleLock = Any()
    private val sessions = mutableSetOf<MVSession>()
    private var closed = false

    private val maintenance = StoreMaintenance()

    override fun session(): MVSession = maintenance.openSession { end ->
        synchronized(lifecycleLock) {
            openSession { session ->
                removeSession(session)
                end()
            }
        }
    }

    override fun buildIndex(build: IndexBuild, replace: Boolean) = maintain { it.buildIndex(build, replace) }

    override fun dropIndex(name: String) = maintain { it.dropIndex(name) }

    override fun collectGarbage(): Long = maintain { it.collectUnreachable() }

    private fun <T> maintain(action: (MVSession) -> T): T = maintenance.exclusive {
        synchronized(lifecycleLock) {
            openSession(::removeSession).use { session ->
                action(session).also { session.commit() }
            }
        }
    }

    private fun openSession(onEnd: (MVSession) -> Unit): MVSession {
        check(!closed) { "Object store is closed" }
        val transaction = transactions.begin()
        return try {
            MVSession(database, transaction, transaction.openObjectMap(), transaction.openTypeMap(),
                MVSchemaHeads(transaction), onEnd)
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
            transactions.close()
            database.close()
        } catch (failure: Throwable) {
            transactions.closeImmediately()
            database.closeImmediately()
            throw failure
        }
    }

    private fun Transaction.openObjectMap(): TransactionMap<ByteArray, ByteArray> =
        openMap(TRANSACTIONAL_MAP_NAME, VersionKeyType(), ByteArrayDataType.INSTANCE) as TransactionMap<ByteArray, ByteArray>

    private fun Transaction.openTypeMap(): TransactionMap<ByteArray, ByteArray> =
        openMap(TRANSACTIONAL_TYPE_MAP_NAME, VersionKeyType(), ByteArrayDataType.INSTANCE) as TransactionMap<ByteArray, ByteArray>

    private companion object {
        const val TRANSACTIONAL_MAP_NAME = "hardgraph.objects.v14.tx"
        const val TRANSACTIONAL_TYPE_MAP_NAME = "hardgraph.types.v14.tx"
    }
}
