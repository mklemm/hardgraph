/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.HexFormat
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.meta.ProviderId
import net.codesup.hardgraph.objectio.store.*
import net.codesup.hardgraph.objectio.stream.StreamDataSink
import org.h2.mvstore.tx.Transaction
import org.h2.mvstore.tx.TransactionMap
import org.h2.mvstore.type.ByteArrayDataType
import org.h2.mvstore.type.StringDataType

/** Transactional catalog and bidirectional postings. Each named index owns one sorted map. */
internal class MVSecondaryIndexes(private val transaction: Transaction) {
    private val catalog: TransactionMap<String, ByteArray> =
        transaction.openMap("hardgraph.index-catalog.v1", StringDataType.INSTANCE, ByteArrayDataType.INSTANCE)
    // Maintenance holds exclusive access, so these definitions are stable throughout a normal session.
    private val definitions by lazy {
        catalog.entries.associate { (name, bytes) ->
            val source = ByteBufferDataSource(bytes)
            fun provider() = ProviderId(source.getString(), source.getUInt())
            name to IndexDefinition(name, source.getUuid(), provider(), provider())
        }
    }
    private val byHistory by lazy { definitions.values.groupBy { it.targetHistory } }
    private val maps = mutableMapOf<String, TransactionMap<ByteArray, ByteArray>>()
    private fun postings(name: String) = maps.getOrPut(name) {
        val mapName = "hardgraph.index.v1." + HexFormat.of().formatHex(name.encodeToByteArray(throwOnInvalidSequence = true))
        transaction.openMap(mapName, ByteArrayDataType.INSTANCE, ByteArrayDataType.INSTANCE)
    }

    fun all() = definitions.values.toList()
    fun definition(name: String) = definitions[name]

    // The length distinguishes an equality key from a longer key sharing all its bytes.
    private fun forwardPrefix(key: ByteArray) = ByteBuffer.allocate(1 + Int.SIZE_BYTES + key.size)
        .put(0).putInt(key.size).put(key).array()

    private fun matching(map: TransactionMap<ByteArray, ByteArray>, prefix: ByteArray) =
        map.keyIterator(prefix).asSequence().takeWhile { entry ->
            entry.size >= prefix.size && java.util.Arrays.equals(entry, 0, prefix.size, prefix, 0, prefix.size)
        }

    fun lookup(name: String, key: IndexKey): List<VersionId> {
        require(name in definitions) { "Unknown index $name" }
        val prefix = forwardPrefix(key.toByteArray())
        return matching(postings(name), prefix).map {
            VersionKeyType.decode(it.copyOfRange(prefix.size, it.size))
        }.toList()
    }

    fun insert(id: VersionId, type: StoredType, keys: Map<IndexDefinition, Set<IndexKey>>) {
        val required = byHistory[type.typeId.objectId].orEmpty()
        require(required.size == keys.size && required.all { it in keys }) {
            "Insert of $id requires keys for indexes ${required.map { it.name }}"
        }
        for ((definition, values) in keys) add(definition.name, id, values)
    }

    fun add(name: String, id: VersionId, keys: Set<IndexKey>) {
        val map = postings(name)
        val revision = VersionKeyType.encode(id)
        val reversePrefix = byteArrayOf(1) + revision
        for (key in keys) {
            val bytes = key.toByteArray()
            map[forwardPrefix(bytes) + revision] = EMPTY
            map[reversePrefix + bytes] = EMPTY
        }
    }

    fun remove(id: VersionId) {
        if (definitions.isEmpty()) return
        val revision = VersionKeyType.encode(id)
        val prefix = byteArrayOf(1) + revision
        for (name in definitions.keys) {
            val map = postings(name)
            for (entry in matching(map, prefix).toList()) {
                map.remove(forwardPrefix(entry.copyOfRange(prefix.size, entry.size)) + revision)
                map.remove(entry)
            }
        }
    }

    fun prepare(definition: IndexDefinition, replace: Boolean) {
        check((definition.name in definitions) == replace) {
            if (replace) "Unknown index ${definition.name}" else "Index ${definition.name} already exists"
        }
        if (replace) drop(definition.name)
        val bytes = ByteArrayOutputStream()
        StreamDataSink(bytes).use {
            it.putUuid(definition.targetHistory)
            it.putString(definition.extractor.name).putUInt(definition.extractor.version)
            it.putString(definition.keyFormat.name).putUInt(definition.keyFormat.version)
        }
        catalog[definition.name] = bytes.toByteArray()
    }

    fun drop(name: String) {
        require(name in definitions) { "Unknown index $name" }
        val map = postings(name)
        // TransactionMap.clear bypasses undo logging. Individual removals can be rolled back.
        map.keyIterator(null).forEachRemaining { map.remove(it) }
        catalog.remove(name)
    }

    private companion object {
        val EMPTY = byteArrayOf()
    }
}
