/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import net.codesup.hardgraph.core.store.PreparedBranchId
import org.h2.mvstore.MVStore
import org.h2.mvstore.tx.Transaction
import org.h2.mvstore.tx.TransactionStore

/** Named H2 transactions retain their undo logs and locks across reopen. Access under the database monitor. */
internal class MVPreparedTransactions(private val database: MVStore, private val transactions: TransactionStore) {
    private val prefix = "hardgraph.xa:"

    private fun branches() = transactions.openTransactions.filter { it.status == Transaction.STATUS_PREPARED }

    fun hasBranches() = branches().isNotEmpty()
    fun identifiers() = branches().mapTo(mutableSetOf()) { tx ->
        check(tx.name.startsWith(prefix)) { "Unrecognized prepared transaction" }
        PreparedBranchId.parse(tx.name.removePrefix(prefix))
    }

    fun prepare(tx: Transaction, id: PreparedBranchId): Boolean {
        val name = prefix + id
        require(branches().none { it.name == name }) { "Duplicate prepared branch $id" }
        if (!tx.hasChanges()) {
            tx.rollback()
            return false
        }
        tx.name = name
        tx.prepare()
        flush()
        return true
    }

    fun resolve(id: PreparedBranchId, commit: Boolean): Boolean {
        val tx = branches().singleOrNull { it.name == prefix + id } ?: return false
        if (commit) tx.commit() else tx.rollback()
        flush()
        return true
    }

    private fun flush() {
        database.commit()
        database.sync()
    }
}
