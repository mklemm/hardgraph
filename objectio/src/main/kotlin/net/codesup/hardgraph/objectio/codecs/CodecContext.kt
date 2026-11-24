package net.codesup.hardgraph.objectio.codecs

import net.codesup.hardgraph.objectio.buffer.ByteBufferDataSource
import net.codesup.hardgraph.objectio.meta.*
import net.codesup.hardgraph.objectio.store.ByteStoreSession
import net.codesup.hardgraph.objectio.store.StorePartition
import net.codesup.hardgraph.objectio.store.StoredObject
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.StoredTypeRef
import net.codesup.hardgraph.objectio.stream.StreamDataSink
import net.codesup.hardgraph.objectio.stream.StreamDataSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.*
import kotlin.reflect.KClass



class CodecContext internal constructor(
    val classRegistry: ClassRegistry,
    private val metadataTracker: MetadataTracker,
    private val runtimeCodecBuilder: CodecRegistryBuilder,
    val storeSession: ByteStoreSession,
    val partition: StorePartition = StorePartition.Objects,
) {

    internal val pendingLayoutVersions = mutableMapOf<UUID, ClassLayoutVersion>()

    private val referenceTracker = IdentityHashMap<Any, UUID>()

    private class LoadTracker {
        val objects = mutableMapOf<UUID, Pair<StoredType, Any>>()
        val reading = mutableSetOf<UUID>()
    }

    private var loadTracker: LoadTracker? = null

    fun forPartition(partition: StorePartition): CodecContext {
        return CodecContext(classRegistry, metadataTracker, runtimeCodecBuilder, storeSession, partition)
    }

    private val metaContext:CodecContext by lazy {
        forPartition(StorePartition.Meta)
    }

    fun <T : Any> getCodecByClass(kClass: KClass<T>): Codec<T> =
        runtimeCodecBuilder.getOrCreateCodec(classRegistry.layoutFor(kClass))

    internal fun <T : Any> getRuntimeCodec(typeId: UUID, declaredClass: KClass<T>): Codec<out T> =
        runtimeCodecBuilder.getOrCreateCodec(classRegistry.runtimeLayoutFor(typeId, declaredClass))

    fun store(value: Any): UUID =
        storeWithRuntimeCodec(value, getCodecByClass(value::class))

    private fun <T : Any> storeWithRuntimeCodec(value: Any, codec: Codec<T>): UUID =
        store(codec.checkedValue(value), codec)

    fun <T : Any> store(value: T, codec: Codec<T>): UUID {
        val type = codec.storedType()
        require(!codec.supportedClassLayout.isSequence || type.elementType != null) {
            "Storing a sequence requires an element type"
        }
        val objectId = codec.supportedClassLayout.identityManager.obtainId(value)
        val bytes = ByteArrayOutputStream()
        StreamDataSink(bytes).use { sink ->
            codec.encode(this, value, sink)
        }
        storeSession.store(objectId, type, bytes.toByteArray(), partition)
        referenceTracker[value] = objectId
        if (partition == StorePartition.Objects) {
            storeLayoutVersion(codec.supportedClassLayout)
        }
        return objectId
    }

    internal fun storeLayoutVersion(layout: ClassLayout<*>) {
        if (partition != StorePartition.Objects) return
        val version = layout.updatedVersion ?: return
        try {
            storeSession.load(version.id, StorePartition.Meta)
            return
        } catch (_: NoSuchElementException) {
            metaContext.store(version)
            pendingLayoutVersions[version.id] = version
        }
        for (property in layout.propertyLayouts) {
            for (ref in listOfNotNull(property.typeRef, property.elementTypeRef, property.mapKeyTypeRef)) {
                if (ref.typeKind != TypeKind.Primitive) storeLayoutVersion(classRegistry.layoutFor(ref))
            }
        }
    }

    fun <T : Any> storeOrReference(value: T, codec: Codec<T>): UUID {
        val id = referenceTracker[value] ?: return store(value, codec)
        // The store may have rolled back a previously written reference.
        val type = try {
            storeSession.load(id, partition).type
        } catch (_: NoSuchElementException) {
            return store(value, codec)
        }
        require(type == codec.storedType()) {
            "Object $id is already stored with incompatible type metadata"
        }
        return id
    }

    internal fun <T : Any> storeOrReferenceChecked(value: Any, codec: Codec<T>): UUID =
        storeOrReference(codec.checkedValue(value), codec)

    fun <T : Any> load(id: UUID, kClass: KClass<T>): T = loadStored(id) { type ->
        val layout = classRegistry.runtimeLayoutFor(type.typeId, kClass)
        if (type.mapKeyType != null) {
            val key = type.mapKeyType
            val value = requireNotNull(type.elementType) { "Stored map $id has no value type metadata" }
            runtimeCodecBuilder.createMapCodec(
                layout,
                classRegistry.elementTypeFor(key.typeId, key.isNullable, key.kind),
                classRegistry.elementTypeFor(value.typeId, value.isNullable, value.kind),
            )
        } else if (type.elementType == null) {
            require(!layout.isSequence) { "Stored sequence $id has no element type metadata" }
            runtimeCodecBuilder.getOrCreateCodec(layout)
        } else {
            val elementType = classRegistry.elementTypeFor(
                type.elementType.typeId,
                type.elementType.isNullable,
                type.elementType.kind
            )
            runtimeCodecBuilder.createSequenceCodec(layout, elementType)
        }
    }

    fun <T : Any> query(predicate: (StoredType,UUID,T) -> Boolean): List<Pair<UUID,T>> {
        val potentialResults = mutableListOf<Pair<UUID, T>>()
        val rawResults = storeSession.queryBytes(partition) { type, objectId, bytes ->
            val codec = getCodecForQueriedObject<T>(objectId, type)
            val decoded = codec.decode(this, objectId, ByteBufferDataSource(ByteBuffer.wrap(bytes)) )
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
            val decoded = codec.decode(this, id, ByteBufferDataSource(ByteBuffer.wrap(obj.bytes)) )
            Pair(id,decoded)
        }
    }

    fun <T : Any> getCodecForQueriedObject(id: UUID, type: StoredType): Codec<T> {
        val layout = requireNotNull(classRegistry.layoutById(type.typeId)) { "Unknown encoded type ID ${type.typeId}" }
        @Suppress("UNCHECKED_CAST")
        val typedLayout = layout as ClassLayout<T>
        return if (type.mapKeyType != null) {
            val key = type.mapKeyType
            val value = requireNotNull(type.elementType) { "Stored map $id has no value type metadata" }
            runtimeCodecBuilder.createMapCodec(
                typedLayout,
                classRegistry.elementTypeFor(key.typeId, key.isNullable, key.kind),
                classRegistry.elementTypeFor(value.typeId, value.isNullable, value.kind),
            )
        } else if (type.elementType == null) {
            require(!layout.isSequence) { "Stored sequence $id has no element type metadata" }
            runtimeCodecBuilder.getOrCreateCodec(typedLayout)
        } else {
            val elementType = classRegistry.elementTypeFor(
                type.elementType.typeId,
                type.elementType.isNullable,
                type.elementType.kind
            )
            runtimeCodecBuilder.createSequenceCodec(typedLayout, elementType)

        }
    }


    fun <T : Any> load(id: UUID, codec: Codec<T>): T = loadStored(id) { codec }

    internal fun <T : Any> loadReference(id: UUID, declaredCodec: Codec<T>): T =
        loadStored(id) { declaredCodec.deriveRuntimeTypeCodec(this@CodecContext, it.typeId) }

    private fun <T : Any> loadStored(id: UUID, codecFor: (StoredType) -> Codec<out T>): T = withLoadTracker {
        val session = checkNotNull(loadTracker)
        val cached = session.objects[id]
        if (cached != null) {
            checkedCodec(id, cached.first, codecFor).checkedValue(cached.second)
        } else {
            check(session.reading.add(id)) { "Cannot construct cyclic reference to object $id" }
            try {
                val record = storeSession.load(id, partition)
                val codec = checkedCodec(id, record.type, codecFor)
                val value = StreamDataSource(ByteArrayInputStream(record.bytes)).use {
                    codec.decode(this@CodecContext, id, it)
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
        codecFor: (StoredType) -> Codec<out T>,
    ): Codec<out T> = codecFor(type).also { codec ->
        val expected = codec.storedType()
        require(type == expected) { "Object $id has type metadata $type, expected $expected" }
    }

    private fun <T : Any> Codec<T>.storedType(): StoredType {
        val element = supportedElementLayout?.typeRef
        return StoredType(supportedClassLayout.id, element?.storedTypeRef(), supportedMapKeyType?.storedTypeRef())
    }

    private fun <T : Any> TypeRef<T>.storedTypeRef(): StoredTypeRef {
        return StoredTypeRef(typeId, isNullable, typeKind)
    }

    operator fun <T> invoke(block: CodecContext.() -> T): T = block()

}
