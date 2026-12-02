/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import io.github.oshai.kotlinlogging.KotlinLogging
import net.codesup.hardgraph.core.meta.Identifiable
import net.codesup.hardgraph.core.store.RevisionMergeUnavailableException
import net.codesup.hardgraph.core.meta.ClassRegistry
import net.codesup.hardgraph.core.meta.storedObjectClass
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.store.*
import net.codesup.hardgraph.core.stream.StreamDataSink
import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import kotlin.reflect.full.cast

private val logger = KotlinLogging.logger("net.codesup.hardgraph.records")

internal class ObjectRecordWriter(
    private val classRegistry: ClassRegistry,
    private val resolver: CodecArgumentResolver,
    private val storeSession: ByteStoreSession,
    private val partition: StorePartition,
    private val schemaChanges: PendingSchemaChanges,
) {
    private val writtenObjectIds = IdentityHashMap<Any, VersionId>()

    private var inlineValues: IdentityHashMap<Any, Boolean>? = null

    internal fun <T> withInlineValue(value: Any, encode: () -> T): T {
        val path = inlineValues ?: IdentityHashMap<Any, Boolean>().also { inlineValues = it }
        check(path.put(value, true) == null) { "Inline cycle at ${value.javaClass.name} requires a reference edge" }
        try {
            return encode()
        } finally {
            path.remove(value)
        }
    }

    private data class Reservation(val id: VersionId, val type: StoredType)
    private val encoding = IdentityHashMap<Any, Reservation>()
    private val reservedIds = mutableSetOf<VersionId>()
    // Allocated only when traversal encounters a back-edge. Ordinary trees insert child-first.
    private var cyclicRecords: MutableMap<VersionId, StoredObject>? = null

    private fun activeReference(value: Any, type: StoredType): VersionId? {
        val active = encoding[value] ?: return null
        require(active.type.matchesReference(type)) { "Incompatible cyclic reference to ${active.id}" }
        return active.id
    }

    private val definitions by lazy { storeSession.indexes().groupBy { it.targetHistory } }
    private val cyclicKeys = mutableMapOf<VersionId, Map<IndexDefinition, Set<IndexKey>>>()

    private fun indexKeys(id: VersionId, row: StoredObject, value: Any): Map<IndexDefinition, Set<IndexKey>> {
        if (partition != StorePartition.Objects) return emptyMap()
        return definitions[row.type.typeId.objectId].orEmpty().associate { definition ->
            val provider = requireNotNull(classRegistry.indexProvider(definition.extractor)) {
                "Missing index provider ${definition.extractor} for ${definition.name}"
            }
            require(provider.keyFormat == definition.keyFormat && classRegistry.layoutFor(provider.target).id.objectId == definition.targetHistory) {
                "Incompatible provider for index ${definition.name}"
            }
            definition to provider.extract(classRegistry, id, row) { value }
        }
    }

    private var outgoing: MutableList<VersionId>? = null

    fun recordHardReference(id: VersionId) {
        val edges = outgoing ?: return
        edges.add(id)
        if (id in reservedIds && cyclicRecords == null) cyclicRecords = linkedMapOf()
    }

    fun publishLayout(context: CodecContext, version: StoredClassLayout) {
        val binding = resolver.bindClassCodec(resolver.codecFor(StoredClassLayout::class), emptyList())
        storeBound(context, version, binding, publishing = true)
    }

    fun store(
        context: CodecContext, value: Any, id: VersionId? = null, merge: ((StoredObject) -> StoredObject)? = null,
    ): VersionId {
        val codec = resolver.codecFor(value.storedObjectClass())
        val binding = resolver.bindClassCodec(codec, emptyList())
        return storeChecked(context, value, binding, id, merge)
    }

    private fun <T : Any> storeChecked(
        context: CodecContext, value: Any, binding: CodecArgument<T>, id: VersionId? = null,
        merge: ((StoredObject) -> StoredObject)? = null,
    ): VersionId = storeBound(context, binding.codec.valueClass.cast(value), binding, id, merge = merge)

    fun <T : Any> storeBound(
        context: CodecContext, value: T, binding: CodecArgument<T>, id: VersionId? = null,
        publishing: Boolean = false, merge: ((StoredObject) -> StoredObject)? = null,
    ): VersionId {
        val layout = binding.classLayout()
        classRegistry.requireWritableLayout(layout.id)
        val type = binding.storedType()
        return storeSession.rollbackOnly.graphWrite {
            if (partition == StorePartition.Objects) {
                schemaChanges.collect(layout)
                binding.type.arguments.forEach(schemaChanges::collectType)
            }
            activeReference(value, type)?.let { existing ->
                require(id == null || existing == id) { "Conflicting revision for in-progress object $existing" }
                return@graphWrite existing
            }
            val objectId = id ?: layout.identityManager.obtainId(value)
            require(value !is Identifiable || value.id == objectId.objectId) {
                "Declared object identity does not match revision history " + objectId.objectId
            }
            logger.trace { "Store record $objectId in $partition with layout ${type.typeId}" }
            val root = encoding.isEmpty()
            check(reservedIds.add(objectId)) { "Distinct in-progress objects claim revision $objectId" }
            encoding[value] = Reservation(objectId, type)
            try {
                val schema = (value as? StoredClassLayout)?.takeIf { partition == StorePartition.Meta }
                if (schema != null) {
                    require(schema.id == objectId) { "Layout record ID must match ${schema.id}" }
                    if (publishing) storeSession.advanceSchemaHead(schema.layout.className, schema.previousVersion?.id, schema.id)
                }
                val proposal = encodeRecord(context, value, binding, type)
                val record = if (merge == null) proposal else {
                    if (cyclicRecords != null) {
                        throw RevisionMergeUnavailableException("Cannot merge a proposal with new cyclic references")
                    }
                    merge(proposal)
                }
                val merged = !proposal.bytes.contentEquals(record.bytes) || proposal.hardReferences != record.hardReferences
                val indexedValue = if (merged) context.validateMerged(objectId, binding, record) else value
                // An explicit metadata import may include previously unstored ancestors; encode them first.
                if (schema != null && !publishing)
                    storeSession.advanceSchemaHead(schema.layout.className, schema.previousVersion?.id, schema.id)
                val keys = indexKeys(objectId, record, indexedValue)
                val batch = cyclicRecords
                if (batch != null) {
                    batch.putIfAbsent(objectId, record)?.requireSameRevision(objectId, record)
                    if (keys.isNotEmpty()) cyclicKeys[objectId] = keys
                    if (root) storeSession.insertGraph(batch, partition, cyclicKeys)
                } else if (!storeSession.insert(objectId, type, record.bytes, partition, record.hardReferences, keys)) {
                    storeSession.load(objectId, partition).requireSameRevision(objectId, record)
                }
                if (!merged) {
                    if (id != null) layout.identityManager.assignId(value, objectId)
                    writtenObjectIds[value] = objectId
                }
                objectId
            } finally {
                encoding.remove(value)
                reservedIds.remove(objectId)
                if (root) {
                    cyclicRecords = null
                    cyclicKeys.clear()
                }
            }
        }
    }

    private fun <T : Any> encodeRecord(
        context: CodecContext, value: T, binding: CodecArgument<T>, type: StoredType,
    ): StoredObject {
        val bytes = ByteArrayOutputStream()
        val parent = outgoing
        val parentInlineValues = inlineValues
        inlineValues = null
        val references = mutableListOf<VersionId>()
        outgoing = if (partition == StorePartition.Objects) references else null
        try {
            StreamDataSink(bytes).use { sink -> binding.codec.encode(context, value, sink, binding.arguments) }
        } finally {
            outgoing = parent
            inlineValues = parentInlineValues
        }
        return StoredObject(type, bytes.toByteArray(), hardReferences = references)
    }

    internal fun <T : Any> validateReference(id: VersionId, binding: CodecArgument<T>): Boolean {
        val type = cyclicRecords?.get(id)?.type ?: storeSession.probeType(id, partition) ?: return false
        require(type.matchesReference(resolver.forRuntimeId(binding, type.typeId).storedType())) {
            "Object $id is already stored with incompatible type metadata"
        }
        if (schemaChanges.explicit) {
            schemaChanges.collect(binding.classLayout())
            binding.type.arguments.forEach(schemaChanges::collectType)
        }
        return true
    }

    internal fun <T : Any> storeOrReferenceChecked(context: CodecContext, value: Any, binding: CodecArgument<T>): VersionId {
        activeReference(value, binding.storedType())?.let { return it }
        // Layout versions are immutable and their record IDs are known across sessions.
        val id = if (partition == StorePartition.Meta && value is StoredClassLayout) {
            value.id
        } else {
            writtenObjectIds[value] ?: binding.classLayout().identityManager.obtainId(binding.codec.valueClass.cast(value))
        }
        return if (validateReference(id, binding)) id else storeChecked(context, value, binding)
    }
}
