/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import java.util.UUID
import net.codesup.hardgraph.core.store.VersionId
import org.h2.mvstore.DataUtils
import org.h2.mvstore.MVStoreException
import org.h2.mvstore.tx.Transaction
import org.h2.mvstore.tx.TransactionMap
import org.h2.mvstore.type.ByteArrayDataType
import org.h2.mvstore.type.StringDataType

/** Transactional history heads and unique class-name claims in the record writer's MVStore transaction. */
internal class MVSchemaHeads(transaction: Transaction) {
    private val names: TransactionMap<String, String> =
        transaction.openMap("hardgraph.schema-names", StringDataType.INSTANCE, StringDataType.INSTANCE)
    private val heads: TransactionMap<String, ByteArray> =
        transaction.openMap(MAP_NAME, StringDataType.INSTANCE, ByteArrayDataType.INSTANCE)

    // The fixed-width revision key is followed by the class name, used to verify ownership of the history.
    private fun entry(id: VersionId, name: String) = VersionKeyType.encode(id) + name.encodeToByteArray()
    private fun name(entry: ByteArray) = entry.decodeToString(VersionKeyType.KEY_SIZE, entry.size)

    fun head(history: UUID): VersionId? = heads[history.toString()]?.let(VersionKeyType::decode)
    fun reserve(expected: VersionId, className: String) {
        val entry = heads.lock(expected.objectId.toString())
        check(entry != null && VersionKeyType.decode(entry) == expected) {
            "Layout ID for $className changed since the registry was opened"
        }
    }

    fun head(className: String): VersionId? {
        val history = names[className] ?: return null
        val entry = heads[history] ?: return null
        return VersionKeyType.decode(entry).takeIf { name(entry) == className }
    }

    fun advance(className: String, expected: VersionId?, revision: VersionId) {
        require(expected == null || expected.objectId == revision.objectId && expected < revision)
        val history = revision.objectId.toString()
        try {
            names.putIfAbsent(className, history)
            val claim = names.lock(className)
            check(claim == history) { "Layout ID for $className already belongs to history $claim" }
            val next = entry(revision, className)
            if (expected == null) heads.putIfAbsent(history, next)
            val previous = heads.lock(history)
            val current = previous?.let(VersionKeyType::decode)
            check(previous == null || name(previous) == className) { "Layout history $history already has a different name" }
            check(current == revision || expected != null && current == expected) {
                "Layout ID for $className changed since the registry was opened (expected $expected, found $current)"
            }
            if (current != revision) heads[history] = next
        } catch (conflict: MVStoreException) {
            if (conflict.errorCode != DataUtils.ERROR_TRANSACTION_LOCKED &&
                conflict.errorCode != DataUtils.ERROR_TRANSACTIONS_DEADLOCK) throw conflict
            throw IllegalStateException("Layout ID for $className is being published by another transaction", conflict)
        }
    }

    companion object {
        const val MAP_NAME = "hardgraph.schema-heads"
    }
}
