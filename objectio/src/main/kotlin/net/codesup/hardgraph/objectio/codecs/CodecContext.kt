package net.codesup.hardgraph.objectio.codecs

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
    private val metadataTracker: MetadataTracker,
    private val codecRegistry: CodecRegistry,
    val storeSession: ByteStoreSession,
    val partition: StorePartition = StorePartition.Objects,
) {

    internal val pendingLayoutVersions = mutableMapOf<UUID, StoredClassLayout>()

    private val referenceTracker = IdentityHashMap<Any, UUID>()

    private class LoadTracker {
        val objects = mutableMapOf<UUID, Pair<StoredType, Any>>()
        val reading = mutableSetOf<UUID>()
    }

    private var loadTracker: LoadTracker? = null

    fun forPartition(partition: StorePartition): CodecContext {
        if (partition == StorePartition.Meta) return RegistryMetadata.context(storeSession)
        return CodecContext(classRegistry, metadataTracker, codecRegistry, storeSession, partition)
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
        is TypeRefTarget.Layout -> bind(type, arguments)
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
        val resolved = if (delegates.size == refs.size) type.copy(arguments = delegates.map { it.type }) else type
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
        argument: CodecArgument<T>, typeId: UUID,
    ): CodecArgument<out T> {
        val declared = argument.type
        if (typeId == declared.typeId) return argument
        val declaredClass = argument.codec.valueClass
        val layout = classRegistry.runtimeLayoutFor(typeId, declaredClass)
        val arguments = when {
            layout.kClass == declaredClass -> argument.arguments
            layout.fixedCollectionArguments.isNotEmpty() -> layout.fixedCollectionArguments.map { bind(it) }
            else -> runtimeTypeArguments(argument, layout.kClass)
        }
        val refs = if (layout.kClass == declaredClass) declared.arguments else arguments.map { it.type }
        validateArity(layout, refs.size)
        return CodecArgument(
            TypeRef(TypeRefTarget.Layout(layout.id), declared.isNullable, declared.typeKind, refs),
            codecRegistry.requireCodec(layout),
            arguments,
        )
    }

    fun store(value: Any): UUID =
        storeChecked(value, bindClassCodec(getCodecByClass(value.storedObjectClass()), emptyList()))

    fun <T : Any> store(value: T, type: TypeRef<T>): UUID = storeBound(value, bind(type))

    fun <T : Any> store(value: T, codec: ClassValueCodec<T>, arguments: List<CodecArgument<*>> = emptyList()): UUID =
        storeBound(value, bindClassCodec(codec, arguments))

    private fun <T : Any> storeChecked(value: Any, binding: CodecArgument<T>): UUID =
        storeBound(binding.codec.valueClass.cast(value), binding)

    private fun <T : Any> storeBound(value: T, binding: CodecArgument<T>): UUID {
        val layout = binding.classLayout()
        val type = binding.storedType()
        val objectId = layout.identityManager.obtainId(value)
        val bytes = ByteArrayOutputStream()
        StreamDataSink(bytes).use { sink -> binding.codec.encode(this, value, sink, binding.arguments) }
        storeSession.store(objectId, type, bytes.toByteArray(), partition)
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
            Map::class.java.isAssignableFrom(layout.kClass.java) -> 2
            layout.kClass == ConcurrentHashMap.KeySetView::class -> 2
            else -> 1
        }
        require(count == expected) { "${layout.kClass.qualifiedName} requires $expected type arguments, got $count" }
    }

    internal fun storeClassLayout(layout: ClassLayout<*>) {
        if (partition != StorePartition.Objects) return
        val version = layout.updatedVersion ?: return
        try {
            storeSession.load(version.id, StorePartition.Meta)
            return
        } catch (_: NoSuchElementException) {
            metaContext.store(version)
            pendingLayoutVersions[version.id] = version
        }
        for (property in layout.propertyLayouts) storeTypeDependencies(property.type)
    }

    private fun storeTypeDependencies(argument: TypeRef<*>) {
        if (argument.target !is TypeRefTarget.Layout) return
        if (argument.typeKind != TypeKind.Primitive) {
            storeClassLayout(classRegistry.layoutFor(argument))
        }
        argument.arguments.forEach(::storeTypeDependencies)
    }

    internal fun <T : Any> storeOrReferenceChecked(value: Any, binding: CodecArgument<T>): UUID {
        // Layout versions are immutable and their record IDs are known across sessions.
        val id = if (partition == StorePartition.Meta && value is StoredClassLayout) {
            value.id
        } else {
            referenceTracker[value] ?: return storeChecked(value, binding)
        }
        val type = try {
            storeSession.load(id, partition).type
        } catch (_: NoSuchElementException) {
            return storeChecked(value, binding)
        }
        require(type == binding.storedType()) { "Object $id is already stored with incompatible type metadata" }
        return id
    }

    fun <T : Any> load(id: UUID, kClass: KClass<T>): T = loadStored(id) { type ->
        val layout = classRegistry.runtimeLayoutFor(type.typeId, kClass)
        codecForStoredType(layout, type.arguments)
    }

    fun <T : Any> query(predicate: (StoredType,UUID,T) -> Boolean): List<Pair<UUID,T>> {
        val potentialResults = mutableListOf<Pair<UUID, T>>()
        val rawResults = storeSession.queryBytes(partition) { type, objectId, bytes ->
            val codec = getCodecForQueriedObject<T>(objectId, type)
            val decoded = codec.codec.decode(this, objectId, ByteBufferDataSource(ByteBuffer.wrap(bytes)), codec.arguments)
            potentialResults.add(Pair(objectId,decoded))
            predicate(type, objectId, decoded)
        }
        return potentialResults.filter { pr ->
            rawResults.any { pr.first == it.first }
        }    }

    fun <T : Any> findAll(kClass: KClass<T>): List<Pair<UUID,T>>  = findAll(StoredType(classRegistry.layoutFor(kClass).id))

    fun <T : Any> findAll(type: StoredType): List<Pair<UUID,T>> {
        return storeSession.loadAll(type, partition).map { (id, obj) ->
            val codec = getCodecForQueriedObject<T>(id, obj.type)
            val decoded = codec.codec.decode(this, id, ByteBufferDataSource(ByteBuffer.wrap(obj.bytes)), codec.arguments)
            Pair(id,decoded)
        }
    }

    private fun <T : Any> getCodecForQueriedObject(id: UUID, type: StoredType): CodecArgument<T> {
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

    fun <T : Any> load(id: UUID, codec: ClassValueCodec<T>, arguments: List<CodecArgument<*>> = emptyList()): T =
        loadStored(id) { bindClassCodec(codec, arguments) }

    fun <T : Any> load(id: UUID, type: TypeRef<T>): T =
        loadStored(id) { bind(type) }

    internal fun <T : Any> loadReference(id: UUID, declared: CodecArgument<T>): T =
        loadStored(id) { forRuntimeId(declared, it.typeId) }

    private fun <T : Any> loadStored(id: UUID, codecFor: (StoredType) -> CodecArgument<out T>): T = withLoadTracker {
        val session = checkNotNull(loadTracker)
        val cached = session.objects[id]
        if (cached != null) {
            checkedCodec(id, cached.first, codecFor).codec.valueClass.cast(cached.second)
        } else {
            check(session.reading.add(id)) { "Cannot construct cyclic reference to object $id" }
            try {
                val record = storeSession.load(id, partition)
                val codec = checkedCodec(id, record.type, codecFor)
                val value = StreamDataSource(ByteArrayInputStream(record.bytes)).use {
                    codec.codec.decode(this@CodecContext, id, it, codec.arguments)
                }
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
            loadTracker = null
        }
    }

    private fun <T : Any> checkedCodec(
        id: UUID,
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
