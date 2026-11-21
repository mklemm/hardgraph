package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.store.ObjectStore
import java.util.UUID

/**
 * @author Mirko Klemm 2026-11-21
 *
 */
class SerializerContextBuilder(val classRegistry: ClassRegistry) {
    private val serializers: MutableMap<UUID, Serializer<*>> = mutableMapOf()

    fun <T : Any> getOrCreateSerializer(classLayout: ClassLayout<T>): Serializer<T> =
        serializers.getOrPut(classLayout.id) {
            classLayout.createSerializer(this)
        }.forClass(classLayout.kClass)

    fun getOrCreateSerializer(typeId: UUID): Serializer<*> =
        getOrCreateSerializer(requireNotNull(classRegistry.classesById[typeId]) { "Unknown type ID $typeId" })

    fun build(store: ObjectStore):SerializerContext = SerializerContext(classRegistry, serializers.toMap(), store)
}
