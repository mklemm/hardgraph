/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.store.ByteStore
import net.codesup.hardgraph.objectio.store.StorePartition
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
        check(!database.hasMap("hardgraph.objects.tx") && !database.hasMap("hardgraph.types.tx")) {
            "This file uses legacy Hardgraph UUID keys and requires migration"
        }
        check(!database.hasMap("hardgraph.objects.v3.tx") && !database.hasMap("hardgraph.types.v3.tx")) {
            "This file predates stored wire descriptors"
        }
        check(!database.hasMap("hardgraph.objects.v5.tx") && !database.hasMap("hardgraph.types.v5.tx")) {
            "This file predates stored provider bindings"
        }
        check(!database.hasMap("hardgraph.objects.v6.tx") && !database.hasMap("hardgraph.types.v6.tx")) {
            "This file predates stored type-parameter declarations"
        }
        check(!database.hasMap("hardgraph.objects.v7.tx") && !database.hasMap("hardgraph.types.v7.tx")) {
            "This file predates versioned supertype layouts"
        }
        check(!database.hasMap("hardgraph.objects.v8.tx") && !database.hasMap("hardgraph.types.v8.tx")) {
            "This file predates declared property type projections"
        }
        check(!database.hasMap("hardgraph.objects.v9.tx") && !database.hasMap("hardgraph.types.v9.tx")) {
            "This file predates stored class kinds and modality"
        }
        check(!database.hasMap("hardgraph.objects.v10.tx") && !database.hasMap("hardgraph.types.v10.tx")) {
            "This file predates stored property modifiers"
        }
        check(!database.hasMap("hardgraph.objects.v11.tx") && !database.hasMap("hardgraph.types.v11.tx")) {
            "This file predates declared Kotlin collection classifiers"
        }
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
    override fun store(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition) = synchronized(defaultSessionLock) {
        defaultSession().store(id, type, value, partition)
    }

    override fun insert(id: VersionId, type: StoredType, value: ByteArray, partition: StorePartition): Boolean =
        synchronized(defaultSessionLock) { defaultSession().insert(id, type, value, partition) }

    override fun setPinned(id: VersionId, pinned: Boolean, partition: StorePartition): Boolean =
        synchronized(defaultSessionLock) { defaultSession().setPinned(id, pinned, partition) }

    override fun isPinned(id: VersionId, partition: StorePartition): Boolean =
        synchronized(defaultSessionLock) { defaultSession().isPinned(id, partition) }

    override fun latestId(objectId: UUID, partition: StorePartition): VersionId? =
        synchronized(defaultSessionLock) { defaultSession().latestId(objectId, partition) }

    override fun load(id: VersionId, partition: StorePartition): StoredObject = synchronized(defaultSessionLock) {
        defaultSession().load(id, partition)
    }

    override fun queryBytes(
        partition: StorePartition,
        predicate: (StoredType, VersionId, ByteArray) -> Boolean
    ): List<Pair<VersionId, StoredObject>> {
        return defaultSession().queryBytes(partition, predicate)
    }

    override fun loadAll(
        storedType: StoredType,
        partition: StorePartition
    ): List<Pair<VersionId, StoredObject>> {
        return defaultSession().loadAll(storedType, partition)
    }

    override fun delete(id: VersionId, partition: StorePartition):ByteArray? {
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

    private fun Transaction.openObjectMap(): TransactionMap<ByteArray, ByteArray> =
        openMap(TRANSACTIONAL_MAP_NAME, VersionKeyType(), ByteArrayDataType.INSTANCE) as TransactionMap<ByteArray, ByteArray>

    private fun Transaction.openTypeMap(): TransactionMap<ByteArray, ByteArray> =
        openMap(TRANSACTIONAL_TYPE_MAP_NAME, VersionKeyType(), ByteArrayDataType.INSTANCE) as TransactionMap<ByteArray, ByteArray>

    private companion object {
        const val TRANSACTIONAL_MAP_NAME = "hardgraph.objects.v12.tx"
        const val TRANSACTIONAL_TYPE_MAP_NAME = "hardgraph.types.v12.tx"
    }
}
