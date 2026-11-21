package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.store.ObjectStore
import net.codesup.hardgraph.objectio.stream.StreamDataSink
import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import java.util.UUID
import kotlin.reflect.KClass

class SerializerContext(val classRegistry: ClassRegistry, val serializers: Map<UUID, Serializer<*>>, val store: ObjectStore) {

    private val referenceTracker: IdentityHashMap<Any, UUID> = IdentityHashMap()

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
        store.store(objectId, bytes.toByteArray())
        return objectId
    }

    fun <T:Any> storeOrReference(value: T, serializer: Serializer<T>):UUID {
        return referenceTracker.computeIfAbsent(value) { store(value, serializer) }
    }

    internal fun <T : Any> storeOrReferenceChecked(value: Any, serializer: Serializer<T>): UUID =
        storeOrReference(serializer.checkedValue(value), serializer)

    fun <T : Any> getSerializerByClass(kClass: KClass<T>): Serializer<T> {
        val serializer = requireNotNull(classRegistry.classesByClass[kClass]?.let { serializers[it.id] }) {
            "Attempting to serialize unregistered class ${kClass.qualifiedName}"
        }
        return serializer.forClass(kClass)
    }

    fun hasReference(value: Any): Boolean = referenceTracker.containsKey(value)

}
