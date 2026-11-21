package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.stream.StreamDataSink
import net.codesup.hardgraph.objectio.stream.StreamDataSource
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import java.util.UUID
import kotlin.reflect.KClass

class SerializerContext internal constructor(
    val classRegistry: ClassRegistry,
    private val serializers: SerializerRegistry,
    val store: ObjectStore,
) {

    private val referenceTracker: IdentityHashMap<Any, UUID> = IdentityHashMap()
    private var loadSession: LoadSession? = null

    private class LoadSession {
        val objects = mutableMapOf<UUID, Pair<UUID, Any>>()
        val reading = mutableSetOf<UUID>()
    }

    fun store(value: Any): UUID =
        storeWithRuntimeSerializer(value, getSerializerByClass(value::class))

    private fun <T : Any> storeWithRuntimeSerializer(value: Any, serializer: Serializer<T>): UUID =
        store(serializer.checkedValue(value), serializer)

    fun <T:Any> store(value: T, serializer: Serializer<T>):UUID {
        val objectId = classRegistry.identityStrategy.getId(value)
        val bytes = ByteArrayOutputStream()
        StreamDataSink(bytes).use { sink ->
            serializer.serialize(this, value, sink)
        }
        referenceTracker[value] = objectId
        store.store(objectId, serializer.supportedClassLayout.id, bytes.toByteArray())
        return objectId
    }

    fun <T:Any> storeOrReference(value: T, serializer: Serializer<T>):UUID {
        return referenceTracker.computeIfAbsent(value) { store(value, serializer) }
    }

    internal fun <T : Any> storeOrReferenceChecked(value: Any, serializer: Serializer<T>): UUID =
        storeOrReference(serializer.checkedValue(value), serializer)

    fun <T : Any> getSerializerByClass(kClass: KClass<T>): Serializer<T> =
        requireNotNull(serializers.find(classRegistry.layoutFor(kClass))) {
            "No serializer registered for ${kClass.qualifiedName}"
        }

    internal fun <T : Any> getRuntimeSerializer(typeId: UUID, declaredClass: KClass<T>): Serializer<out T> =
        serializers.runtimeSerializer(typeId, declaredClass)

    fun <T : Any> load(id: UUID, kClass: KClass<T>): T = load(id, getSerializerByClass(kClass))

    fun <T : Any> load(id: UUID, serializer: Serializer<T>): T = withLoadSession {
        val session = checkNotNull(loadSession)
        val typeId = serializer.supportedClassLayout.id
        val cached = session.objects[id]
        if (cached != null) {
            require(cached.first == typeId) { "Object $id was already loaded with type ID ${cached.first}, got $typeId" }
            serializer.checkedValue(cached.second)
        } else {
            check(session.reading.add(id)) { "Cannot construct cyclic reference to object $id" }
            try {
                val value = StreamDataSource(ByteArrayInputStream(store.get(id))).use {
                    serializer.deserialize(this, id, it)
                }
                session.objects[id] = typeId to value
                value
            } finally {
                session.reading.remove(id)
            }
        }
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
