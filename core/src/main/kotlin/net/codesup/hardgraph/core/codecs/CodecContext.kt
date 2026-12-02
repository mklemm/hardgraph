/*
 * Copyright (c) 2026 Mirko Klemm
 * SPDX-License-Identifier: MIT
 */

package net.codesup.hardgraph.core.codecs

import net.codesup.hardgraph.core.DataSink
import net.codesup.hardgraph.core.meta.*
import net.codesup.hardgraph.core.meta.persistent.RegistryMetadata
import net.codesup.hardgraph.core.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.core.meta.persistent.toTypeRef
import net.codesup.hardgraph.core.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.core.store.*
import java.util.UUID
import kotlin.reflect.KClass

/**
 * Provides the current partition and codec bindings during encoding and decoding. Nested reads
 * and writes participate in the calling session, which owns commit, rollback and close.
 *
 * @property classRegistry Runtime model used to resolve layouts while processing this graph.
 * @property partition Partition used for nested object reads and writes in this context.
 */
class CodecContext internal constructor(
    val classRegistry: ClassRegistry,
    private val codecRegistry: CodecRegistry,
    private val storeSession: ByteStoreSession,
    val partition: StorePartition = StorePartition.Objects,
    cacheSessionReads: Boolean = false,
    publishedSchema: PublishedSchema? = null,
    includeSealedSubtypes: Boolean = false,
    internal val storeIdentity: Any = storeSession,
) {

    internal fun <T> withInlineValue(value: Any, encode: () -> T): T = writer.withInlineValue(value, encode)

    internal val schemaChanges = PendingSchemaChanges(classRegistry, partition, publishedSchema, includeSealedSubtypes)

    internal var closed = false
        private set

    internal fun closeReads() {
        closed = true
        readCache.clear()
    }

    internal fun <T : Any> validateReference(id: VersionId, argument: CodecArgument<T>): Boolean =
        writer.validateReference(id, argument)

    // Internal read contexts such as index backfill can decode eagerly without retaining all scanned objects.
    internal val supportsDeferredReferences = cacheSessionReads && partition == StorePartition.Objects
    internal val readCache = SessionReadCache(cacheSessionReads)
    private val resolver = CodecArgumentResolver(classRegistry, codecRegistry) { readCache.hasScope }
    private val reader = ObjectRecordReader(classRegistry, resolver, storeSession, partition, readCache)
    private val writer = ObjectRecordWriter(classRegistry, resolver, storeSession, partition, schemaChanges)

    @JvmSynthetic
    internal fun forPartition(partition: StorePartition): CodecContext {
        if (partition == StorePartition.Meta) return RegistryMetadata.context(storeSession)
        return CodecContext(classRegistry, codecRegistry, storeSession, partition)
    }

    private val metaContext: CodecContext by lazy {
        forPartition(StorePartition.Meta)
    }

    /** Initializes a decoder's builder and makes its early instance available to recursive references. */
    fun <T : Any> beginObject(id: VersionId, builder: ObjectBuilder<T>, input: BuilderInput) {
        builder.beginObject(input)
        builder.instanceUnderConstruction?.let { readCache.publish(id, it) }
    }

    /** Resolves the class codec registered for [kClass] in this context. */
    fun <T : Any> getCodecByClass(kClass: KClass<T>): ClassValueCodec<T> =
        resolver.codecFor(kClass)

    /** Resolve a concrete type tree into a value delegate for use by a generic codec. */
    fun <T : Any> argumentFor(type: TypeRef<T>): CodecArgument<T> = resolver.bind(type)

    /** Apply a type reference's nullability and storage rules to its argument codec. */
    fun typeRefCodec(argument: CodecArgument<*>): TypeRefCodec = TypeRefCodec.forArgument(argument)

    /** Resolves a layout slot, including nested parameter references, against the enclosing codec arguments. */
    fun <T : Any> bindArgument(
        type: TypeRef<T>, arguments: List<CodecArgument<*>>, expectedClass: KClass<*> = Any::class,
    ): CodecArgument<T> = resolver.bindArgument(type, arguments, expectedClass)

    /** Binds a slot directly from a stored payload descriptor. */
    fun bindArgument(slot: StoredTypeRef, arguments: List<CodecArgument<*>>): CodecArgument<*> =
        bindArgument(slot.toTypeRef<Any>(), arguments)

    internal fun <T : Any> forRuntimeValue(argument: CodecArgument<T>, value: T) =
        resolver.forRuntimeValue(argument, value)

    internal fun <T : Any> forRuntimeId(argument: CodecArgument<T>, typeId: VersionId) =
        resolver.forRuntimeId(argument, typeId)

    /** Stores a nested object using its runtime class and identity manager and returns its revision ID. */
    fun store(value: Any): VersionId =
        writer.store(this, value)

    /** Stores the nested [value] under the explicit revision [id] in this transaction. */
    fun store(id: VersionId, value: Any): VersionId =
        writer.store(this, value, id)

    internal fun storeMerged(id: VersionId, value: Any, merge: (StoredObject) -> StoredObject): VersionId =
        writer.store(this, value, id, merge)

    internal fun <T : Any> validateMerged(id: VersionId, binding: CodecArgument<T>, record: StoredObject): T =
        reader.decodeStored(this, binding, id, record.bytes)

    /** Stores [value] using the declared layout and generic arguments in [type]. */
    fun <T : Any> store(value: T, type: TypeRef<T>): VersionId = writer.storeBound(this, value, resolver.bind(type))

    /** Stores [value] using [codec] and its bound [arguments], returning the nested object's revision ID. */
    fun <T : Any> store(value: T, codec: ClassValueCodec<T>, arguments: List<CodecArgument<*>> = emptyList()): VersionId =
        writer.storeBound(this, value, resolver.bindClassCodec(codec, arguments))

    /** Writes one exact-revision edge in a codec payload and registers it for collection. */
    fun writeHardReference(sink: DataSink, id: VersionId) {
        sink.putVersionId(id)
        writer.recordHardReference(id)
    }

    internal fun writeLayout(version: StoredClassLayout) { metaContext.writer.publishLayout(metaContext, version) }

    internal fun storeClassLayout(layout: ClassLayout<*>) = schemaChanges.collect(layout)

    internal fun storeTypeDependencies(argument: TypeRef<*>) = schemaChanges.collectType(argument)

    internal fun <T : Any> storeOrReferenceChecked(value: Any, binding: CodecArgument<T>): VersionId =
        writer.storeOrReferenceChecked(this, value, binding)

    internal fun <T : Any> find(id: VersionId, kClass: KClass<T>): T? = reader.find(this, id, kClass)

    /** Loads [id] using its stored layout, checking that its runtime class is compatible with [kClass]. */
    fun <T : Any> load(id: VersionId, kClass: KClass<T>): T = reader.load(this, id, kClass)

    /** Loads [id] against the supplied [codec] and concrete [arguments]. */
    fun <T : Any> load(id: VersionId, codec: ClassValueCodec<T>, arguments: List<CodecArgument<*>> = emptyList()): T =
        reader.load(this, id, codec, arguments)

    /** Loads [id] against the declared binding in [type], including its type arguments. */
    fun <T : Any> load(id: VersionId, type: TypeRef<T>): T = reader.load(this, id, type)

    internal fun <T : Any> loadReference(id: VersionId, declared: CodecArgument<T>): T =
        reader.loadReference(this, id, declared)

    internal fun markReadFailure(failure: Throwable) {
        storeSession.rollbackOnly.mark(failure)
    }

    internal fun requireLatestId(objectId: UUID): VersionId = reader.requireLatestId(objectId)

    /** Decodes records in this partition and returns each revision and value accepted by [predicate]. */
    fun <T : Any> query(predicate: (StoredType, VersionId, T) -> Boolean): List<Pair<VersionId, T>> =
        reader.query(this, predicate)

    /** Reads all revisions of the registered layout for [kClass], across generic instantiations. */
    fun <T : Any> findAll(kClass: KClass<T>): List<Pair<VersionId, T>> = reader.findAll(this, kClass)

    /** Reads revisions matching both the layout ID and the complete argument tree in [type]. */
    fun <T : Any> findAll(type: StoredType): List<Pair<VersionId, T>> = reader.findAll(this, type)

    /** Reads revisions of [layoutId] across all stored type argument bindings. */
    fun <T : Any> findAllByLayout(layoutId: VersionId): List<Pair<VersionId, T>> = reader.findAllByLayout(this, layoutId)

    /** Runs [block] with this codec context as its receiver in the current transaction. */
    operator fun <T> invoke(block: CodecContext.() -> T): T = block()
}
