/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.store

import java.io.ByteArrayOutputStream
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.InvalidRecordLengthException
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.meta.persistent.getStoredTypeRefs
import net.codesup.hardgraph.objectio.meta.persistent.putStoredTypeRefs
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.VersionId
import net.codesup.hardgraph.objectio.store.getVersionId
import net.codesup.hardgraph.objectio.store.putVersionId
import net.codesup.hardgraph.objectio.stream.StreamDataSink

/** Binary layout shared by the MVStore object and metadata partitions. */
internal object MVRecordFormat {
    private const val RECORD_VERSION: Byte = 5
    private const val VERSION_OFFSET = 0
    private const val PIN_OFFSET = 1

    fun readPin(record: ByteArray): Boolean {
        check(record[VERSION_OFFSET] == RECORD_VERSION) { "Unsupported record version ${record[VERSION_OFFSET]}" }
        return record[PIN_OFFSET] != 0.toByte()
    }

    fun copyWithPin(record: ByteArray, pinned: Boolean): ByteArray =
        record.copyOf().also { it[PIN_OFFSET] = if (pinned) 1 else 0 }

    fun encode(record: StoredObject): ByteArray {
        val bytes = ByteArrayOutputStream()
        StreamDataSink(bytes).use { sink ->
            writeHeader(sink, record)
            sink.putBytes(record.bytes)
        }
        return bytes.toByteArray()
    }

    fun writeHeader(sink: DataSink, record: StoredObject) {
        sink.putByte(RECORD_VERSION).putBoolean(record.pinned)
        sink.putLong(record.incomingReferences).putInt(record.hardReferences.size)
        record.hardReferences.forEach { sink.putVersionId(it) }
        sink.putVersionId(record.type.typeId)
        sink.putStoredTypeRefs(record.type.arguments)
    }

    fun probeType(id: VersionId, bytes: ByteArray): StoredType {
        val source = ByteBufferDataSource(bytes)
        readVersionAndPin(source, id)
        source.getLong() // Incoming reference count.
        repeat(readEdgeCount(source, id)) { source.getVersionId() }
        return readType(source)
    }

    fun decode(id: VersionId, bytes: ByteArray): StoredObject {
        val source = ByteBufferDataSource(bytes)
        val pinned = readVersionAndPin(source, id)
        val count = source.getLong()
        val outgoing = readEdges(source, id)
        val type = readType(source)
        val payload = ByteArray(source.remaining).also { source.getBytes(it) }
        return StoredObject(type, payload, pinned, count, outgoing)
    }

    private fun readVersionAndPin(source: ByteBufferDataSource, id: VersionId): Boolean {
        val version = source.getByte()
        check(version == RECORD_VERSION) { "Unsupported record version $version for object $id" }
        return source.getBoolean()
    }

    private fun readType(source: ByteBufferDataSource) = StoredType(source.getVersionId(), source.getStoredTypeRefs())

    private fun readEdges(source: ByteBufferDataSource, id: VersionId): List<VersionId> =
        List(readEdgeCount(source, id)) { source.getVersionId() }

    private fun readEdgeCount(source: ByteBufferDataSource, id: VersionId): Int {
        val edgeCount = source.getInt()
        if (edgeCount < 0 || edgeCount > source.remaining / VersionKeyType.KEY_SIZE)
            throw InvalidRecordLengthException("Invalid hard-reference count $edgeCount for object $id")
        return edgeCount
    }

    fun edgesAfterPinScan(id: VersionId, bytes: ByteArray): List<VersionId> {
        val source = ByteBufferDataSource(bytes)
        source.getByte() // Version and pin were checked during the initial scan.
        source.getBoolean()
        source.getLong()
        return readEdges(source, id)
    }
}

/** Encodes the MVStore map value prefix up to the first object payload byte. */
fun StoredObject.mvRecordHeader(): ByteArray {
    val bytes = ByteArrayOutputStream()
    StreamDataSink(bytes).use { MVRecordFormat.writeHeader(it, this) }
    return bytes.toByteArray()
}
