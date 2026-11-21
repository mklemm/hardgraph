package net.codesup.hardgraph.objectio.serializers

import net.codesup.hardgraph.objectio.meta.ClassLayout
import net.codesup.hardgraph.objectio.meta.ClassRegistry
import net.codesup.hardgraph.objectio.meta.TypeRef
import net.codesup.hardgraph.objectio.store.ObjectStore

class SerializerContextBuilder(val classRegistry: ClassRegistry) {
    private val serializers = SerializerRegistry()

    fun <T : Any> getOrCreateSerializer(classLayout: ClassLayout<T>): Serializer<T> =
        serializers.getOrCreate(classLayout) { classLayout.createSerializer(this) }

    fun <T : Any> getOrCreateSerializer(type: TypeRef<T>): Serializer<T> =
        getOrCreateSerializer(classRegistry.layoutFor(type))

    fun build(store: ObjectStore): SerializerContext =
        SerializerContext(classRegistry, serializers.snapshot(), store)
}
