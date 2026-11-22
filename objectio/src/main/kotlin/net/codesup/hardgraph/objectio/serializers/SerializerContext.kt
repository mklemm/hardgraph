package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.store.StoredType
import net.codesup.hardgraph.objectio.store.StoredTypeRef
import net.codesup.hardgraph.objectio.stream.StreamDataSink
import net.codesup.hardgraph.objectio.stream.StreamDataSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.*
import kotlin.reflect.KClass

class SerializerContext internal constructor(
    val classRegistry: ClassRegistry,
    private val serializers: SerializerRegistry,
    val store: ObjectStore,
) {

    private val referenceTracker = IdentityHashMap<Any, Pair<UUID, StoredType>>()
    private val serializerBuilder = SerializerContextBuilder(classRegistry, serializers)
    private var loadSession: LoadSession? = null

    private class LoadSession {
        val objects = mutableMapOf<UUID, Pair<StoredType, Any>>()
        val reading = mutableSetOf<UUID>()
    }

    fun store(value: Any): UUID =
        storeWithRuntimeSerializer(value, getSerializerByClass(value::class))

    private fun <T : Any> storeWithRuntimeSerializer(value: Any, serializer: Serializer<T>): UUID =
        store(serializer.checkedValue(value), serializer)

    fun <T : Any> store(value: T, serializer: Serializer<T>): UUID {
        val type = serializer.storedType()
        require(!serializer.supportedClassLayout.isSequence || type.elementType != null) {
            "Storing a sequence requires an element type"
        }
        val objectId = classRegistry.identityStrategy.getId(value)
        val bytes = ByteArrayOutputStream()
        StreamDataSink(bytes).use { sink ->
            serializer.serialize(this, value, sink)
        }
        store.store(objectId, type, bytes.toByteArray())
        referenceTracker[value] = objectId to type
        return objectId
    }

    fun <T : Any> storeOrReference(value: T, serializer: Serializer<T>): UUID {
        val existing = referenceTracker[value] ?: return store(value, serializer)
        require(existing.second == serializer.storedType()) {
            "Object ${existing.first} is already stored with incompatible type metadata"
        }
        return existing.first
    }

    internal fun <T : Any> storeOrReferenceChecked(value: Any, serializer: Serializer<T>): UUID =
        storeOrReference(serializer.checkedValue(value), serializer)

    fun <T : Any> getSerializerByClass(kClass: KClass<T>): Serializer<T> =
        requireNotNull(serializers.find(classRegistry.layoutFor(kClass))) {
            "No serializer registered for ${kClass.qualifiedName}"
        }

    internal fun <T : Any> getRuntimeSerializer(typeId: UUID, declaredClass: KClass<T>): Serializer<out T> =
        serializerBuilder.getOrCreateSerializer(classRegistry.runtimeLayoutFor(typeId, declaredClass))

    fun <T : Any> load(id: UUID, kClass: KClass<T>): T = loadStored(id) { type ->
        val layout = classRegistry.runtimeLayoutFor(type.typeId, kClass)
        if (type.elementType == null) {
            require(!layout.isSequence) { "Stored sequence $id has no element type metadata" }
            serializerBuilder.getOrCreateSerializer(layout)
        } else {
            val elementType = classRegistry.elementTypeFor(type.elementType.typeId, type.elementType.isNullable, type.elementType.kind)
            serializerBuilder.createSequenceSerializer(layout, elementType)
        }
    }

    fun <T : Any> load(id: UUID, serializer: Serializer<T>): T = loadStored(id) { serializer }

    internal fun <T : Any> loadReference(id: UUID, declaredSerializer: Serializer<T>): T =
        loadStored(id) { declaredSerializer.deriveRuntimeTypeSerializer(this, it.typeId) }

    private fun <T : Any> loadStored(id: UUID, serializerFor: (StoredType) -> Serializer<out T>): T = withLoadSession {
        val session = checkNotNull(loadSession)
        val cached = session.objects[id]
        if (cached != null) {
            checkedSerializer(id, cached.first, serializerFor).checkedValue(cached.second)
        } else {
            check(session.reading.add(id)) { "Cannot construct cyclic reference to object $id" }
            try {
                val record = store.get(id)
                val serializer = checkedSerializer(id, record.type, serializerFor)
                val value = StreamDataSource(ByteArrayInputStream(record.bytes)).use {
                    serializer.deserialize(this, id, it)
                }
                session.objects[id] = record.type to value
                value
            } finally {
                session.reading.remove(id)
            }
        }
    }

    private fun <T : Any> checkedSerializer(
        id: UUID,
        type: StoredType,
        serializerFor: (StoredType) -> Serializer<out T>,
    ): Serializer<out T> = serializerFor(type).also { serializer ->
        val expected = serializer.storedType()
        require(type == expected) { "Object $id has type metadata $type, expected $expected" }
    }

    private fun <T : Any> Serializer<T>.storedType(): StoredType {
        val element = supportedElementLayout?.typeRef
        return StoredType(supportedClassLayout.id, element?.storedTypeRef())
    }

    private fun <T : Any> TypeRef<T>.storedTypeRef(): StoredTypeRef {
        return StoredTypeRef(typeId, isNullable, typeKind)
    }

    internal fun <T> withLoadSession(read: () -> T): T {
        if (loadSession != null) return read()
        loadSession = LoadSession()
        try {
            return read()
        } finally {
            loadSession = null
        }
    }

    fun hasReference(value: Any): Boolean = referenceTracker.containsKey(value)

}
