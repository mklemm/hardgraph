/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.storedObjectClass
import net.codesup.hardgraph.objectio.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.objectio.store.*
import net.codesup.hardgraph.objectio.stream.StreamDataSink
import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import kotlin.reflect.full.cast

internal class ObjectRecordWriter(
    private val classRegistry: ClassRegistry,
    private val resolver: CodecArgumentResolver,
    private val storeSession: ByteStoreSession,
    private val partition: StorePartition,
    private val schemaChanges: PendingSchemaChanges,
) {
    private val writtenObjectIds = IdentityHashMap<Any, VersionId>()

    fun store(context: CodecContext, value: Any, id: VersionId? = null): VersionId {
        val codec = resolver.codecFor(value.storedObjectClass())
        return storeChecked(context, value, resolver.bindClassCodec(codec, emptyList()), id)
    }

    private fun <T : Any> storeChecked(context: CodecContext, value: Any, binding: CodecArgument<T>, id: VersionId? = null): VersionId =
        storeBound(context, binding.codec.valueClass.cast(value), binding, id)

    fun <T : Any> storeBound(context: CodecContext, value: T, binding: CodecArgument<T>, id: VersionId? = null): VersionId {
        val layout = binding.classLayout()
        classRegistry.requireWritableLayout(layout.id)
        val type = binding.storedType()
        val objectId = id ?: layout.identityManager.obtainId(value)
        val bytes = ByteArrayOutputStream()
        StreamDataSink(bytes).use { sink -> binding.codec.encode(context, value, sink, binding.arguments) }
        val payload = bytes.toByteArray()
        if (!storeSession.insert(objectId, type, payload, partition)) {
            val existing = storeSession.load(objectId, partition)
            check(existing.type == type && existing.bytes.contentEquals(payload)) {
                "Object version $objectId already contains different data"
            }
        }
        if (id != null) layout.identityManager.assignId(value, id)
        writtenObjectIds[value] = objectId
        if (partition == StorePartition.Objects) {
            schemaChanges.collect(layout)
            binding.type.arguments.forEach(schemaChanges::collectType)
        }
        return objectId
    }

    internal fun <T : Any> storeOrReferenceChecked(context: CodecContext, value: Any, binding: CodecArgument<T>): VersionId {
        // Layout versions are immutable and their record IDs are known across sessions.
        val id = if (partition == StorePartition.Meta && value is StoredClassLayout) {
            value.id
        } else {
            writtenObjectIds[value] ?: binding.classLayout().identityManager.obtainId(binding.codec.valueClass.cast(value))
        }
        val type = try {
            storeSession.load(id, partition).type
        } catch (_: NoSuchElementException) {
            return storeChecked(context, value, binding)
        }
        require(type.matchesReference(resolver.forRuntimeId(binding, type.typeId).storedType())) { "Object $id is already stored with incompatible type metadata" }
        return id
    }
}
