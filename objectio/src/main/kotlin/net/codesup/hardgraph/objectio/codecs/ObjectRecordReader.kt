/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.meta.*
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.objectio.meta.persistent.toTypeRef
import net.codesup.hardgraph.objectio.store.*
import net.codesup.hardgraph.objectio.stream.StreamDataSource
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.reflect.KClass
import kotlin.reflect.full.cast

internal class ObjectRecordReader(
    private val classRegistry: ClassRegistry,
    private val resolver: CodecArgumentResolver,
    private val storeSession: ByteStoreSession,
    private val partition: StorePartition,
    private val readCache: SessionReadCache,
) {
    fun <T : Any> load(context: CodecContext, id: VersionId, kClass: KClass<T>): T = loadStored(context, id) { type ->
        val layout = classRegistry.runtimeLayoutFor(type.typeId, kClass)
        codecForStoredType(layout, type.arguments)
    }

    fun <T : Any> find(context: CodecContext, id: VersionId, kClass: KClass<T>): T? =
        try { load(context, id, kClass) } catch (_: MissingRecord) { null }

    private class MissingRecord(val id: VersionId) : NoSuchElementException("No stored object for ID $id")

    fun <T : Any> query(context: CodecContext, predicate: (StoredType, VersionId, T) -> Boolean): List<Pair<VersionId, T>> {
        val potentialResults = mutableListOf<Pair<VersionId, T>>()
        val rawResults = storeSession.queryBytes(partition) { type, objectId, bytes ->
            val decoded = loadScanned<T>(context, objectId, type, bytes)
            potentialResults.add(objectId to decoded)
            predicate(type, objectId, decoded)
        }
        val matchingIds = rawResults.mapTo(mutableSetOf()) { it.first }
        return potentialResults.filter { it.first in matchingIds }
    }

    fun <T : Any> findAll(context: CodecContext, kClass: KClass<T>): List<Pair<VersionId, T>> =
        findAllByLayout(context, classRegistry.layoutFor(kClass).id)

    fun <T : Any> findAll(context: CodecContext, type: StoredType): List<Pair<VersionId, T>> =
        decodeRecords(context, storeSession.loadAll(type, partition))

    fun <T : Any> findAllByLayout(context: CodecContext, layoutId: VersionId): List<Pair<VersionId, T>> =
        decodeRecords(context, storeSession.loadAllByLayout(layoutId, partition))

    private fun <T : Any> decodeRecords(
        context: CodecContext, records: List<Pair<VersionId, StoredObject>>,
    ): List<Pair<VersionId, T>> = records.map { (id, record) ->
        id to loadScanned<T>(context, id, record.type, record.bytes)
    }

    private fun <T : Any> loadScanned(context: CodecContext, id: VersionId, type: StoredType, bytes: ByteArray): T =
        loadStored(
            context,
            id,
            readRecord = { StoredObject(type, bytes) },
            decode = { codec, payload ->
                val buffer = ByteBuffer.wrap(payload)
                decodeStored(context, codec, id, ByteBufferDataSource(buffer), buffer::remaining)
            },
        ) { getCodecForQueriedObject<T>(id, it) }

    private fun <T : Any> getCodecForQueriedObject(id: VersionId, type: StoredType): CodecArgument<T> {
        val layout = requireNotNull(classRegistry.layoutById(type.typeId)) {
            "Unknown encoded type ID ${type.typeId} for object $id"
        }
        @Suppress("UNCHECKED_CAST")
        val typedLayout = layout as ClassLayout<T>
        return codecForStoredType(typedLayout, type.arguments)
    }

    private fun <T : Any> codecForStoredType(
        layout: ClassLayout<T>, arguments: List<StoredTypeRef>,
    ): CodecArgument<T> =
        resolver.bind(TypeRef(layout.id, false, layout.kind, arguments.map { it.toTypeRef<Any>() }))

    fun <T : Any> load(context: CodecContext, id: VersionId, codec: ClassValueCodec<T>, arguments: List<CodecArgument<*>>): T =
        loadStored(context, id) { resolver.bindClassCodec(codec, arguments) }

    fun <T : Any> load(context: CodecContext, id: VersionId, type: TypeRef<T>): T =
        loadStored(context, id) { resolver.bind(type) }

    internal fun requireLatestId(objectId: UUID): VersionId =
        storeSession.latestId(objectId, partition)
            ?: throw NoSuchElementException("No stored versions for object $objectId")

    internal fun <T : Any> loadReference(context: CodecContext, id: VersionId, declared: CodecArgument<T>): T =
        loadStored(context, id) { record ->
            val expected = resolver.forRuntimeId(declared, record.typeId)
            if (record == expected.storedType()) expected else {
                require(record.matchesReference(expected.storedType())) { "Incompatible type arguments for referenced object $id" }
                codecForStoredType(expected.classLayout(), record.arguments)
            }
        }

    private fun <T : Any> loadStored(
        context: CodecContext,
        id: VersionId,
        readRecord: () -> StoredObject = {
            try { storeSession.load(id, partition) } catch (_: NoSuchElementException) { throw MissingRecord(id) }
        },
        decode: (CodecArgument<out T>, ByteArray) -> T = { codec, bytes ->
            val input = ByteArrayInputStream(bytes)
            StreamDataSource(input).use { decodeStored(context, codec, id, it, input::available) }
        },
        codecFor: (StoredType) -> CodecArgument<out T>,
    ): T = readCache.load(id, readRecord,
        onHit = { type, instance -> checkedCodec(id, type, codecFor).codec.valueClass.cast(instance) },
        decode = { record ->
            try {
                decode(checkedCodec(id, record.type, codecFor), record.bytes)
            } catch (missing: MissingRecord) {
                throw NoSuchElementException("Dangling reference from $id to ${missing.id}", missing)
            }
        },
    )

    private inline fun <T : Any> decodeStored(
        context: CodecContext, codec: CodecArgument<T>, id: VersionId, source: DataSource, remaining: () -> Int,
    ): T {
        val decoded = codec.codec.decode(context, id, source, codec.arguments)
        val unread = remaining()
        if (unread != 0) {
            val failure = IllegalArgumentException("Trailing payload bytes in record $id (layout ${codec.type.typeId}, $unread unread)")
            storeSession.rollbackOnly.mark(failure)
            throw failure
        }
        codec.classLayout().identityManager.assignId(decoded, id)
        return decoded
    }

    private fun <T : Any> checkedCodec(
        id: VersionId,
        type: StoredType,
        codecFor: (StoredType) -> CodecArgument<out T>,
    ): CodecArgument<out T> = codecFor(type).also { codec ->
        val expected = codec.storedType()
        require(type == expected) { "Object $id has type metadata $type, expected $expected" }
    }
}
