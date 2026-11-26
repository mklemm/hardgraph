package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.meta.persistent.PayloadEncoding
import net.codesup.hardgraph.objectio.meta.persistent.RegistryMetadata
import net.codesup.hardgraph.objectio.meta.persistent.StoredClassLayout
import net.codesup.hardgraph.objectio.meta.persistent.StoredTypeRef
import net.codesup.hardgraph.objectio.meta.persistent.toStoredTypeRef
import net.codesup.hardgraph.objectio.meta.persistent.toTypeRef
import net.codesup.hardgraph.objectio.DataSink
import net.codesup.hardgraph.objectio.DataSource
import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.codecs.impl.PrimitiveCodecs
import net.codesup.hardgraph.objectio.codecs.impl.standardMapFactories
import net.codesup.hardgraph.objectio.codecs.impl.standardSequenceFactories
import net.codesup.hardgraph.objectio.meta.*
import net.codesup.hardgraph.objectio.store.*
import net.codesup.hardgraph.objectio.stream.StreamDataSink
import net.codesup.hardgraph.objectio.stream.StreamDataSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.reflect.KClass
import kotlin.reflect.full.cast


class CodecContext internal constructor(
    val classRegistry: ClassRegistry,
    private val codecRegistry: CodecRegistry,
    val storeSession: ByteStoreSession,
    val partition: StorePartition = StorePartition.Objects,
    private val cacheSessionReads: Boolean = false,
) {

    internal val pendingLayoutVersions = mutableMapOf<VersionId, StoredClassLayout>()

    private val referenceTracker = IdentityHashMap<Any, VersionId>()

    private class LoadTracker {
        val objects = mutableMapOf<VersionId, Pair<StoredType, Any>>()
        val reading = mutableSetOf<VersionId>()
    }

    private var loadTracker: LoadTracker? = null

    internal fun evictRead(id: VersionId) {
        loadTracker?.objects?.remove(id)
    }

    private val historyReadCodecs = mutableMapOf<VersionId, ClassValueCodec<*>>()
    private val visitedWriteLayouts = mutableSetOf<VersionId>()

    internal fun clearReads() {
        visitedWriteLayouts.clear()
        loadTracker = null
    }

    fun forPartition(partition: StorePartition): CodecContext {
        if (partition == StorePartition.Meta) return RegistryMetadata.context(storeSession)
        return CodecContext(classRegistry, codecRegistry, storeSession, partition)
    }

    private val metaContext:CodecContext by lazy {
        forPartition(StorePartition.Meta)
    }

    fun <T : Any> getCodecByClass(kClass: KClass<T>): ClassValueCodec<T> =
        codecRegistry.requireCodec(classRegistry.layoutFor(kClass))

    /** Resolve a concrete type tree into a value delegate for use by a generic codec. */
    fun <T : Any> argumentFor(type: TypeRef<T>): CodecArgument<T> = bind(type)

    /** Apply a type reference's nullability and storage rules to its argument codec. */
    fun typeRefCodec(argument: CodecArgument<*>): TypeRefCodec = TypeRefCodec.forArgument(argument)

    internal fun <T : Any> bindArgument(
        type: TypeRef<T>, arguments: List<CodecArgument<*>>, expectedClass: KClass<*> = Any::class,
    ): CodecArgument<T> = when (val target = type.target) {
        is TypeRefTarget.History, is TypeRefTarget.Layout -> bind(type, arguments)
        is TypeRefTarget.Parameter -> {
            val binding = arguments.getOrNull(target.index)
                ?: throw IllegalArgumentException("Unbound type parameter ${target.index}")
            require(expectedClass.javaObjectType.isAssignableFrom(binding.codec.valueClass.javaObjectType)) {
                "Type parameter ${target.index} requires ${expectedClass.qualifiedName}"
            }
            val kind = type.typeKind ?: binding.type.typeKind
            require((kind == TypeKind.Primitive) == (binding.type.typeKind == TypeKind.Primitive)) {
                "Incompatible type kind $kind for parameter ${target.index}"
            }
            @Suppress("UNCHECKED_CAST")
            val typed = binding as CodecArgument<T>
            typed.copy(type = typed.type.copy(isNullable = type.isNullable || typed.type.isNullable, typeKind = kind))
        }
        TypeRefTarget.Star -> throw IllegalArgumentException("Cannot bind a star projection to a value codec")
    }

    private fun <T : Any> bind(
        type: TypeRef<T>, parentArguments: List<CodecArgument<*>> = emptyList(),
    ): CodecArgument<T> {
        if (type.typeKind == TypeKind.Primitive) {
            require(type.arguments.isEmpty()) { "A primitive type cannot have arguments" }
            return CodecArgument(type, PrimitiveCodecs.codecFor(type), emptyList())
        }
        val history = type.target as? TypeRefTarget.History
        if (history != null && loadTracker != null && classRegistry.needsDeferredHistoryCodec(history)) {
            // The header selects the read codec. Binding the head here would require its provider
            // even when the referenced record was written with an older, available provider.
            val id = classRegistry.historyHead(history)
            @Suppress("UNCHECKED_CAST")
            val codec = historyReadCodecs.getOrPut(id) {
                HistoryReadCodec(classRegistry.historyClass(history) as KClass<T>) {
                    codecRegistry.requireCodec(classRegistry.layoutFor(type))
                }
            } as ClassValueCodec<T>
            val opaque = type.arguments.any { it.target == TypeRefTarget.Star } &&
                classRegistry.descriptor(id).payloadEncoding is PayloadEncoding.Codec
            val delegates = if (opaque) emptyList() else type.arguments.map { bindArgument(it, parentArguments) }
            val refs = if (opaque) type.arguments else delegates.map { it.type }
            return CodecArgument(type.copy(target = TypeRefTarget.Layout(id), arguments = refs), codec, delegates)
        }
        val codec = codecRegistry.requireCodec(classRegistry.layoutFor(type))
        val layout = codec.supportedClassLayout
        val refs = type.arguments.ifEmpty { layout.fixedCollectionArguments }
        validateArity(layout, refs.size)
        val delegates = if (codec is SimpleCodecAdapter && refs.any { it.target == TypeRefTarget.Star }) {
            // Simple codecs supply their own payload schema, as for KClass<*>.
            emptyList()
        } else {
            refs.map { bindArgument(it, parentArguments) }
        }
        val resolved = type.copy(target = TypeRefTarget.Layout(layout.id),
            arguments = if (delegates.size == refs.size) delegates.map { it.type } else refs)
        return CodecArgument(resolved, codec, delegates)
    }

    private fun <T : Any> bindClassCodec(codec: ClassValueCodec<T>, arguments: List<CodecArgument<*>>): CodecArgument<T> {
        val layout = codec.supportedClassLayout
        val delegates = if (arguments.isEmpty()) {
            layout.fixedCollectionArguments.map { bind(it) }
        } else {
            arguments
        }
        validateArity(layout, delegates.size)
        val refs = delegates.map { it.type }
        return CodecArgument(TypeRef(layout.id, false, layout.kind, refs), codec, delegates)
    }

    internal fun <T : Any> forRuntimeValue(argument: CodecArgument<T>, value: T): CodecArgument<out T> {
        val runtimeClass = value.storedObjectClass()
        val declaredClass = argument.codec.valueClass
        if (declaredClass == EnumSet::class) return argument
        // A registered factory can rebuild a declared collection from an unknown implementation.
        // KeySetView's second type parameter cannot be inferred from a Set declaration.
        if ((declaredClass in standardSequenceFactories || declaredClass in standardMapFactories) &&
            declaredClass != runtimeClass &&
            (!classRegistry.hasLayoutFor(runtimeClass) || runtimeClass == ConcurrentHashMap.KeySetView::class)
        ) return argument
        return forRuntimeId(argument, classRegistry.layoutFor(runtimeClass).id)
    }

    internal fun <T : Any> forRuntimeId(
        argument: CodecArgument<T>, typeId: VersionId,
    ): CodecArgument<out T> {
        val declared = argument.type
        if (typeId == declared.typeId) return argument
        val declaredClass = argument.codec.valueClass
        val layout = classRegistry.runtimeLayoutFor(typeId, declaredClass)
        val arguments = when {
            layout.kClass == declaredClass -> argument.arguments
            layout.fixedCollectionArguments.isNotEmpty() -> layout.fixedCollectionArguments.map { bind(it) }
            else -> classRegistry.runtimeTypeArguments(argument, layout)
        }
        val refs = if (layout.kClass == declaredClass) declared.arguments else arguments.map { it.type }
        validateArity(layout, refs.size)
        return CodecArgument(
            TypeRef(TypeRefTarget.Layout(layout.id), declared.isNullable, declared.typeKind, refs),
            codecRegistry.requireCodec(layout),
            arguments,
        )
    }

    fun store(value: Any): VersionId =
        storeChecked(value, bindClassCodec(getCodecByClass(value.storedObjectClass()), emptyList()))

    fun store(id: VersionId, value: Any): VersionId =
        storeChecked(value, bindClassCodec(getCodecByClass(value.storedObjectClass()), emptyList()), id)

    fun <T : Any> store(value: T, type: TypeRef<T>): VersionId = storeBound(value, bind(type))

    fun <T : Any> store(value: T, codec: ClassValueCodec<T>, arguments: List<CodecArgument<*>> = emptyList()): VersionId =
        storeBound(value, bindClassCodec(codec, arguments))

    private fun <T : Any> storeChecked(value: Any, binding: CodecArgument<T>, id: VersionId? = null): VersionId =
        storeBound(binding.codec.valueClass.cast(value), binding, id)

    private fun <T : Any> storeBound(value: T, binding: CodecArgument<T>, id: VersionId? = null): VersionId {
        val layout = binding.classLayout()
        classRegistry.requireWritableLayout(layout.id)
        val type = binding.storedType()
        val objectId = id ?: layout.identityManager.obtainId(value)
        val bytes = ByteArrayOutputStream()
        StreamDataSink(bytes).use { sink -> binding.codec.encode(this, value, sink, binding.arguments) }
        val payload = bytes.toByteArray()
        if (!storeSession.insert(objectId, type, payload, partition)) {
            val existing = storeSession.load(objectId, partition)
            check(existing.type == type && existing.bytes.contentEquals(payload)) {
                "Object version $objectId already contains different data"
            }
        }
        if (id != null) layout.identityManager.assignId(value, id)
        referenceTracker[value] = objectId
        if (partition == StorePartition.Objects) {
            storeClassLayout(layout)
            binding.type.arguments.forEach(::storeTypeDependencies)
        }
        return objectId
    }

    private fun validateArity(layout: ClassLayout<*>, count: Int) {
        val expected = when {
            !layout.isSequence -> layout.kClass.typeParameters.size
            layout.payloadEncoding is PayloadEncoding.MapEntries -> 2
            layout.kClass == ConcurrentHashMap.KeySetView::class -> 2
            else -> 1
        }
        require(count == expected) { "${layout.kClass.qualifiedName} requires $expected type arguments, got $count" }
    }

    internal fun writeLayout(version: StoredClassLayout) { metaContext.store(version) }

    internal fun storeClassLayout(layout: ClassLayout<*>) {
        classRegistry.requireWritableLayout(layout.id)
        if (partition != StorePartition.Objects) return
        if (!visitedWriteLayouts.add(layout.id)) return
        layout.updatedVersion?.let { pendingLayoutVersions[it.id] = it }
        when (val encoding = layout.payloadEncoding) {
            is PayloadEncoding.Sequence -> storeTypeDependencies(encoding.element.toTypeRef<Any>())
            is PayloadEncoding.MapEntries -> {
                storeTypeDependencies(encoding.key.toTypeRef<Any>())
                storeTypeDependencies(encoding.value.toTypeRef<Any>())
            }
            else -> Unit
        }
        fun storeBound(bound: TypeBound) {
            val target = bound.target
            if (target is TypeRefTarget.History) storeClassLayout(requireNotNull(classRegistry.layoutById(classRegistry.historyHead(target))))
            if (target is TypeRefTarget.Layout && PrimitiveCodecs.classFor(target.id) == null) {
                storeClassLayout(requireNotNull(classRegistry.layoutById(target.id)))
            }
            bound.arguments.forEach(::storeBound)
        }
        layout.supertypes.forEach(::storeBound)
        layout.typeParameters.forEach { it.upperBounds.forEach(::storeBound) }
        for (property in layout.propertyLayouts) {
            storeTypeDependencies(property.type)
            storeBound(property.declaredType)
        }
        layout.fixedCollectionArguments.forEach(::storeTypeDependencies)
    }

    internal fun storeTypeDependencies(argument: TypeRef<*>) {
        if (argument.target !is TypeRefTarget.Layout && argument.target !is TypeRefTarget.History) return
        if (argument.typeKind != TypeKind.Primitive) {
            storeClassLayout(classRegistry.layoutFor(argument))
        }
        argument.arguments.forEach(::storeTypeDependencies)
    }

    internal fun <T : Any> storeOrReferenceChecked(value: Any, binding: CodecArgument<T>): VersionId {
        // Layout versions are immutable and their record IDs are known across sessions.
        val id = if (partition == StorePartition.Meta && value is StoredClassLayout) {
            value.id
        } else {
            referenceTracker[value] ?: binding.classLayout().identityManager.obtainId(binding.codec.valueClass.cast(value))
        }
        val type = try {
            storeSession.load(id, partition).type
        } catch (_: NoSuchElementException) {
            return storeChecked(value, binding)
        }
        require(type.matchesReference(forRuntimeId(binding, type.typeId).storedType())) { "Object $id is already stored with incompatible type metadata" }
        return id
    }

    fun <T : Any> load(id: VersionId, kClass: KClass<T>): T = loadStored(id) { type ->
        val layout = classRegistry.runtimeLayoutFor(type.typeId, kClass)
        codecForStoredType(layout, type.arguments)
    }

    fun <T : Any> query(predicate: (StoredType,VersionId,T) -> Boolean): List<Pair<VersionId,T>> {
        val potentialResults = mutableListOf<Pair<VersionId, T>>()
        val rawResults = storeSession.queryBytes(partition) { type, objectId, bytes ->
            val decoded = loadScanned<T>(objectId, type, bytes)
            potentialResults.add(Pair(objectId,decoded))
            predicate(type, objectId, decoded)
        }
        return potentialResults.filter { pr ->
            rawResults.any { pr.first == it.first }
        }    }

    fun <T : Any> findAll(kClass: KClass<T>): List<Pair<VersionId,T>>  = findAll(StoredType(classRegistry.layoutFor(kClass).id))

    fun <T : Any> findAll(type: StoredType): List<Pair<VersionId,T>> {
        return storeSession.loadAll(type, partition).map { (id, obj) ->
            id to loadScanned<T>(id, obj.type, obj.bytes)
        }
    }

    private fun <T : Any> loadScanned(id: VersionId, type: StoredType, bytes: ByteArray): T =
        loadStored(
            id,
            readRecord = { StoredObject(type, bytes) },
            decode = { codec, payload -> decodeStored(codec, id, ByteBufferDataSource(ByteBuffer.wrap(payload))) },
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
        bind(TypeRef(layout.id, false, layout.kind, arguments.map { it.toTypeRef<Any>() }))

    fun <T : Any> load(id: VersionId, codec: ClassValueCodec<T>, arguments: List<CodecArgument<*>> = emptyList()): T =
        loadStored(id) { bindClassCodec(codec, arguments) }

    fun <T : Any> load(id: VersionId, type: TypeRef<T>): T =
        loadStored(id) { bind(type) }

    internal fun requireLatestId(objectId: UUID): VersionId =
        storeSession.latestId(objectId, partition)
            ?: throw NoSuchElementException("No stored versions for object $objectId")

    internal fun <T : Any> loadReference(id: VersionId, declared: CodecArgument<T>): T =
        loadStored(id) { record ->
            val expected = forRuntimeId(declared, record.typeId)
            if (record == expected.storedType()) expected else {
                require(record.matchesReference(expected.storedType())) { "Incompatible type arguments for referenced object $id" }
                codecForStoredType(expected.classLayout(), record.arguments)
            }
        }

    private fun <T : Any> loadStored(
        id: VersionId,
        readRecord: () -> StoredObject = { storeSession.load(id, partition) },
        decode: (CodecArgument<out T>, ByteArray) -> T = { codec, bytes ->
            StreamDataSource(ByteArrayInputStream(bytes)).use { decodeStored(codec, id, it) }
        },
        codecFor: (StoredType) -> CodecArgument<out T>,
    ): T = withLoadTracker {
        val session = checkNotNull(loadTracker)
        val cached = session.objects[id]
        if (cached != null) {
            checkedCodec(id, cached.first, codecFor).codec.valueClass.cast(cached.second)
        } else {
            check(session.reading.add(id)) { "Cannot construct cyclic reference to object $id" }
            try {
                val record = readRecord()
                val codec = checkedCodec(id, record.type, codecFor)
                val value = decode(codec, record.bytes)
                session.objects[id] = record.type to value
                value
            } finally {
                session.reading.remove(id)
            }
        }
    }


    internal fun <T> withLoadTracker(read: () -> T): T {
        if (loadTracker != null) return read()
        loadTracker = LoadTracker()
        try {
            return read()
        } finally {
            if (!cacheSessionReads) loadTracker = null
        }
    }

    private fun <T : Any> decodeStored(codec: CodecArgument<T>, id: VersionId, source: DataSource): T =
        codec.codec.decode(this, id, source, codec.arguments).also {
            codec.classLayout().identityManager.assignId(it, id)
        }

    private fun <T : Any> checkedCodec(
        id: VersionId,
        type: StoredType,
        codecFor: (StoredType) -> CodecArgument<out T>,
    ): CodecArgument<out T> = codecFor(type).also { codec ->
        val expected = codec.storedType()
        require(type == expected) { "Object $id has type metadata $type, expected $expected" }
    }

    private fun CodecArgument<*>.storedType(): StoredType =
        StoredType(type.typeId, type.arguments.map { it.toStoredTypeRef() })

    operator fun <T> invoke(block: CodecContext.() -> T): T = block()
}

// A generic record keeps the exact arguments used by its writer. A referring declaration may
// have been bound against a newer revision of the same referenced argument class.
private fun StoredType.matchesReference(expected: StoredType): Boolean {
    fun matches(actual: StoredTypeRef, declared: StoredTypeRef): Boolean =
        actual.kind == declared.kind && actual.isNullable == declared.isNullable &&
            actual.target.forProperty(actual.kind) == declared.target.forProperty(declared.kind) &&
            actual.arguments.size == declared.arguments.size &&
            actual.arguments.indices.all { matches(actual.arguments[it], declared.arguments[it]) }

    return typeId == expected.typeId && arguments.size == expected.arguments.size &&
        arguments.indices.all { matches(arguments[it], expected.arguments[it]) }
}

/** Supplies a declared class for reference checks while deferring the head's provider until its payload is used. */
private class HistoryReadCodec<T : Any>(
    override val valueClass: KClass<T>,
    resolve: () -> ClassValueCodec<T>,
) : ClassValueCodec<T> {
    private val delegate by lazy(resolve)
    override val supportedClassLayout get() = delegate.supportedClassLayout
    override fun encode(context: CodecContext, value: T, sink: DataSink, arguments: List<CodecArgument<*>>) =
        delegate.encode(context, value, sink, arguments)
    override fun decode(context: CodecContext, id: VersionId, source: DataSource, arguments: List<CodecArgument<*>>) =
        delegate.decode(context, id, source, arguments)
}
