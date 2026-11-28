/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.mvstore

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.HexFormat
import net.codesup.hardgraph.core.buffer.ByteBufferDataSource
import net.codesup.hardgraph.core.meta.ProviderId
import net.codesup.hardgraph.core.store.*
import net.codesup.hardgraph.core.stream.StreamDataSink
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
    private val generations: TransactionMap<String, String> =
        transaction.openMap("hardgraph.index-generations", StringDataType.INSTANCE, StringDataType.INSTANCE)
    private val pending: TransactionMap<String, String> =
        transaction.openMap(PENDING, StringDataType.INSTANCE, StringDataType.INSTANCE)
    private val building by lazy { pending.entries.singleOrNull()?.key?.let { definitions.getValue(it) } }

    private fun active(name: String) = generations[name] ?: ("hardgraph.index.v1." +
        HexFormat.of().formatHex(name.encodeToByteArray(throwOnInvalidSequence = true)))

    private fun postings(physical: String) = maps.getOrPut(physical) {
        transaction.openMap(physical, ByteArrayDataType.INSTANCE, ByteArrayDataType.INSTANCE)
    }

    val journal get() = postings(JOURNAL)

    private fun changed(id: VersionId) {
        // Separate events let replay acknowledge a snapshot without erasing a concurrent change to the same ID.
        val event = UUID.randomUUID()
        val key = ByteBuffer.allocate(16).putLong(event.mostSignificantBits).putLong(event.leastSignificantBits).array()
        journal[key] = VersionKeyType.encode(id)
    }

    fun begin(name: String, generation: String) {
        check(pending.isEmpty() && name in definitions)
        pending[name] = generation
    }

    fun activate(definition: IndexDefinition, generation: String) {
        check(pending.remove(definition.name) == generation)
        publish(definition)
        generations[definition.name] = generation
    }

    fun isRebuilding() = !pending.isEmpty()

    fun discardPending() {
        pending.keys.toList().forEach(pending::remove)
    }

    fun reclaim(names: Set<String>) {
        val live = definitions.keys.map(::active).toSet()
        for (physical in names) {
            if ((physical.startsWith(GENERATION_PREFIX) || physical.startsWith("hardgraph.index.v1.") ||
                    physical == JOURNAL) && physical !in live) transaction.removeMap(postings(physical))
        }
    }

    fun activeMaps() = definitions.keys.associateWith { postings(active(it)) }

    fun keyCounts() = activeMaps().mapValues { (_, map) ->
        var count = 0L
        for (entry in distinctForwardEntries(map)) count++
        count
    }

    fun keys(name: String): List<IndexKey> {
        require(name in definitions) { "Unknown index $name" }
        return distinctForwardEntries(postings(active(name))).map { entry ->
            IndexKey.bytes(entry.copyOfRange(1 + Int.SIZE_BYTES, entry.size - VersionKeyType.KEY_SIZE))
        }.toList()
    }

    private fun distinctForwardEntries(map: TransactionMap<ByteArray, ByteArray>) = sequence {
        var previous: ByteArray? = null
        for (entry in matching(map, byteArrayOf(0))) {
            val last = previous
            val end = entry.size - VersionKeyType.KEY_SIZE
            if (last == null || !java.util.Arrays.equals(last, 0, last.size - VersionKeyType.KEY_SIZE, entry, 0, end)) {
                yield(entry)
                previous = entry
            }
        }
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
        return matching(postings(active(name)), prefix).map {
            VersionKeyType.decode(it.copyOfRange(prefix.size, it.size))
        }.toList()
    }

    fun insert(id: VersionId, type: StoredType, keys: Map<IndexDefinition, Set<IndexKey>>) {
        val required = byHistory[type.typeId.objectId].orEmpty()
        require(required.size == keys.size && required.all { it in keys }) {
            "Insert of $id requires keys for indexes ${required.map { it.name }}"
        }
        if (building?.targetHistory == type.typeId.objectId) changed(id)
        for ((definition, values) in keys) add(active(definition.name), id, values)
    }

    fun add(physical: String, id: VersionId, keys: Set<IndexKey>) {
        val map = postings(physical)
        val revision = VersionKeyType.encode(id)
        val reversePrefix = byteArrayOf(1) + revision
        for (key in keys) {
            val bytes = key.toByteArray()
            map[forwardPrefix(bytes) + revision] = EMPTY
            map[reversePrefix + bytes] = EMPTY
        }
    }

    fun remove(id: VersionId) {
        if (building != null) changed(id)
        for (name in definitions.keys) removeFrom(active(name), id)
    }

    fun removeFrom(physical: String, id: VersionId) {
        val revision = VersionKeyType.encode(id)
        val prefix = byteArrayOf(1) + revision
        val map = postings(physical)
        for (entry in matching(map, prefix).toList()) {
            map.remove(forwardPrefix(entry.copyOfRange(prefix.size, entry.size)) + revision)
            map.remove(entry)
        }
    }

    fun create(definition: IndexDefinition, generation: String) {
        check(definition.name !in definitions) { "Index ${definition.name} already exists" }
        generations[definition.name] = generation
        publish(definition)
    }

    private fun publish(definition: IndexDefinition) {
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
        generations.remove(name)
        catalog.remove(name)
    }

    companion object {
        const val GENERATION_PREFIX = "hardgraph.index-generation."
        private const val JOURNAL = "hardgraph.index-journal"
        const val PENDING = "hardgraph.index-pending"
        private val EMPTY = byteArrayOf()
    }
}
